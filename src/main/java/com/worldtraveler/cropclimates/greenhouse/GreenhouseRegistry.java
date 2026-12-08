package com.worldtraveler.cropclimates.greenhouse;

import com.mojang.logging.LogUtils;
import com.worldtraveler.cropclimates.CropClimates;
import com.worldtraveler.cropclimates.CropClimatesConfig;
import com.worldtraveler.cropclimates.CropClimatesTags;
import com.worldtraveler.cropclimates.advancement.CropAdvancements;
import com.worldtraveler.cropclimates.report.ClimateReport;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Every hygrometer and greenhouse in one dimension, saved with the world.
 *
 * <ul>
 *   <li><b>Lookup</b> - a cell -> room index answers "which greenhouse is this
 *       crop in" with one hash probe, so crops never scan anything.</li>
 *   <li><b>Scanning</b> - hygrometers queue for scans, and one scan at a time
 *       advances each tick within a shared {@code greenhouseCellsPerTick}
 *       budget. A room keeps its previous values until its rescan finishes.</li>
 *   <li><b>Change detection</b> - {@code LevelChunkMixin} reports every block
 *       change; a section index finds the scans whose footprint (walls
 *       included, grown by one) contains it, and those rescan after
 *       {@code greenhouseChangeDelay}. A routine rescan every
 *       {@code greenhouseRescanInterval} backs this up.</li>
 *   <li><b>Parking</b> - a hygrometer whose scan comes back too large (a
 *       cave, a Nether cavern) stops scanning altogether: no retries, no
 *       change detection, across restarts too. Only a requested scan - a
 *       player shift-right-clicking it - wakes it.</li>
 * </ul>
 *
 * <p>There is no limit on the number of greenhouses; each is capped in size by
 * {@code greenhouseMaxRadius}/{@code greenhouseMaxHeight}. Only ever touched on the server thread.
 */
public final class GreenhouseRegistry extends SavedData {

    private static final Logger LOGGER = LogUtils.getLogger();
    static final String NAME = "crop_climates_greenhouses";

    static final SavedData.Factory<GreenhouseRegistry> FACTORY =
            new SavedData.Factory<>(GreenhouseRegistry::new, GreenhouseRegistry::load);

    /** Unloaded chunks: retry after this many ticks, doubling while it keeps happening. */
    private static final int UNLOADED_RETRY = 200;
    /** Most doublings of a retry while a scan keeps coming back unloaded: 200 -> 6400 ticks. */
    private static final int MAX_BACKOFF = 4;
    private static final int PERIODIC_CHECK = 20;

    /** {@code CREATED}: it hung in a room that sealed as a new greenhouse. {@code JOINED}: it was hung in an existing one. */
    private enum News { CREATED, JOINED, RESCANNED }

    /** A hygrometer that is now part of a greenhouse, and the player to tell. */
    private record Announcement(UUID hygrometer, UUID player, News news) {
    }

    private final Map<UUID, Probe> probes = new LinkedHashMap<>();
    /** News owed to players whose hygrometer became part of a greenhouse; sent by {@link #announce}. */
    private final List<Announcement> announcements = new ArrayList<>();
    private final Map<UUID, Room> rooms = new HashMap<>();
    private final Long2ObjectOpenHashMap<Room> cellIndex = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<List<Probe>> sectionIndex = new Long2ObjectOpenHashMap<>();
    /** Block a hygrometer hangs on -> the hygrometers on it, so a block update finds them without an entity query. */
    private final Long2ObjectOpenHashMap<List<UUID>> supportIndex = new Long2ObjectOpenHashMap<>();

    private final ArrayDeque<UUID> queue = new ArrayDeque<>();
    private final Set<UUID> queued = new HashSet<>();
    @Nullable
    private Probe activeProbe;
    @Nullable
    private RoomScan activeScan;
    private boolean activeInvalidated;

    public GreenhouseRegistry() {
    }

    // ---------------------------------------------------------------- lookups

    /** The greenhouse a plant at {@code pos} is in - checked at the plant and just above it. */
    @Nullable
    public Room roomAt(BlockPos pos) {
        if (cellIndex.isEmpty()) {
            return null;
        }
        Room room = cellIndex.get(pos.asLong());
        return room != null ? room : cellIndex.get(pos.above().asLong());
    }

    @Nullable
    public Room roomOf(UUID hygrometer) {
        Probe probe = probes.get(hygrometer);
        return probe != null ? probe.room : null;
    }

    public GreenhouseStatus statusOf(UUID hygrometer) {
        Probe probe = probes.get(hygrometer);
        return probe != null ? probe.status : GreenhouseStatus.SCANNING;
    }

    /**
     * Where a hygrometer's last scan found its room open to the sky, or
     * {@code null} if it didn't - or hangs in the open itself.
     */
    @Nullable
    public BlockPos leakOf(UUID hygrometer) {
        Probe probe = probes.get(hygrometer);
        return probe == null || probe.status != GreenhouseStatus.OUTDOOR || probe.pos.equals(probe.leak) ? null : probe.leak;
    }

    public int hygrometerCount() {
        return probes.size();
    }

    public int roomCount() {
        return rooms.size();
    }

    public int indexedCells() {
        return cellIndex.size();
    }

    public int queueLength() {
        return queue.size() + (activeScan != null ? 1 : 0);
    }

    /** Hygrometers hanging on the block at {@code support}, or {@code null} - one hash probe. */
    @Nullable
    public List<UUID> hangingOn(BlockPos support) {
        return supportIndex.isEmpty() ? null : supportIndex.get(support.asLong());
    }

    // ------------------------------------------------------- hygrometer events

    /**
     * Registers a hygrometer hanging at {@code pos} on the block at
     * {@code support}. Called whenever its entity is added to the level; a
     * hygrometer that has moved (a teleport, a contraption) starts over.
     */
    public void register(UUID id, BlockPos pos, BlockPos support, long now) {
        Probe probe = probes.get(id);
        if (probe != null && probe.pos.equals(pos)) {
            setSupport(probe, support);
            if (probe.status == GreenhouseStatus.SCANNING) {
                schedule(probe, now);
            }
            return;
        }
        if (probe != null) {
            unregister(id);
        }
        probe = new Probe(id, pos);
        probes.put(id, probe);
        setSupport(probe, support);
        schedule(probe, now);
        setDirty();
    }

    /** Whether the registry has this hygrometer at {@code pos} - a moved one needs registering again. */
    public boolean isRegisteredAt(UUID id, BlockPos pos) {
        Probe probe = probes.get(id);
        return probe != null && probe.pos.equals(pos);
    }

    private void setSupport(Probe probe, @Nullable BlockPos support) {
        if (probe.support != null) {
            List<UUID> list = supportIndex.get(probe.support.asLong());
            if (list != null) {
                list.remove(probe.id);
                if (list.isEmpty()) {
                    supportIndex.remove(probe.support.asLong());
                }
            }
        }
        probe.support = support == null ? null : support.immutable();
        if (support != null) {
            supportIndex.computeIfAbsent(support.asLong(), k -> new ArrayList<>(1)).add(probe.id);
        }
    }

    public void unregister(UUID id) {
        Probe probe = probes.remove(id);
        if (probe == null) {
            return;
        }
        if (activeProbe == probe) {
            activeProbe = null;
            activeScan = null;
        }
        removeFootprint(probe);
        setSupport(probe, null);
        leaveRoom(probe, true);
        queued.remove(id);
        setDirty();
    }

    /** Re-reads a hygrometer's room now. */
    public void requestScan(UUID id, long now) {
        requestScan(id, now, null);
    }

    /**
     * Re-reads a hygrometer's room now: shift-right-clicking one asks for
     * this, and it is the only thing that wakes a hygrometer parked as too
     * large. {@code player}, if given, is told how the scan went.
     */
    public void requestScan(UUID id, long now, @Nullable UUID player) {
        request(id, now, player, false);
    }

    /**
     * A player just hung this hygrometer. They hear how its first scan goes
     * and, whenever it first becomes part of a greenhouse, that it has.
     */
    public void placedBy(UUID id, UUID player, long now) {
        Probe probe = probes.get(id);
        if (probe != null) {
            probe.placer = player;
            setDirty();
            request(id, now, player, true);
        }
    }

    private void request(UUID id, long now, @Nullable UUID player, boolean placed) {
        Probe probe = probes.get(id);
        if (probe != null) {
            Probe target = scanTarget(probe);
            target.misses = 0;
            if (player != null) {
                target.notify = player;
                target.placed = placed;
            }
            schedule(target, now);
        }
    }

    // ------------------------------------------------------- change detection

    /**
     * Called for every block that changes in this dimension, so the common
     * case is one empty-map check or one hash probe that misses.
     */
    public void onBlockChanged(BlockPos pos, BlockState oldState, BlockState newState, long now) {
        if (sectionIndex.isEmpty() && activeScan == null) {
            return;
        }
        List<Probe> watchers = sectionIndex.get(SectionPos.asLong(pos));
        boolean activeHit = activeScan != null && activeScan.reaches(pos);
        if (watchers == null && !activeHit) {
            return;
        }
        if (!matters(oldState, newState)) {
            return;
        }
        if (activeHit) {
            activeInvalidated = true;
        }
        if (watchers != null) {
            long due = now + CropClimatesConfig.GREENHOUSE_CHANGE_DELAY.get();
            for (Probe probe : watchers) {
                if (probe.footprint != null && contains(probe.footprint, pos)) {
                    probe.misses = 0;
                    if (probe.dueTick > due) {
                        probe.dueTick = due;
                    }
                }
            }
        }
    }

    /**
     * Whether a block change could change a greenhouse. Hearth air (Cold
     * Sweat's spread rule, which decides rooms) passes every block without a
     * collision shape and is stopped by every full cube, so swapping within
     * either class moves no wall: planting, harvesting, cane or kelp growing,
     * grass spreading onto dirt. A crop growing a stage or a furnace lighting
     * changes nothing either. What does count: a change of fluid, a humidity
     * source appearing, going, or going out (a campfire), a block Cold
     * Sweat's spread lists name, and any change of collision shape (a door
     * opening, a melon appearing).
     */
    private static boolean matters(BlockState oldState, BlockState newState) {
        if (!oldState.getFluidState().getType().isSame(newState.getFluidState().getType())) {
            return true;
        }
        boolean sameBlock = oldState.getBlock() == newState.getBlock();
        // A campfire going out or being lit stays the same block and shape.
        if ((!sameBlock || !oldState.getOptionalValue(BlockStateProperties.LIT)
                .equals(newState.getOptionalValue(BlockStateProperties.LIT)))
                && (isSource(oldState) || isSource(newState))) {
            return true;
        }
        VoxelShape oldShape;
        VoxelShape newShape;
        try {
            oldShape = oldState.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            newShape = newState.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        } catch (RuntimeException ex) {
            // A modded block whose shape needs a real level: assume it matters.
            return true;
        }
        if (sameBlock) {
            return oldShape != newShape && Shapes.joinIsNotEmpty(oldShape, newShape, BooleanOp.NOT_SAME);
        }
        boolean sameClass = (oldShape.isEmpty() && newShape.isEmpty())
                || (oldShape == Shapes.block() && newShape == Shapes.block());
        return !sameClass || WorldCells.isSpreadListed(oldState) || WorldCells.isSpreadListed(newState);
    }

    private static boolean isSource(BlockState state) {
        return state.is(CropClimatesTags.DESICCANT) || state.is(CropClimatesTags.HUMIDIFIER);
    }

    private static boolean contains(int[] bounds, BlockPos pos) {
        return pos.getX() >= bounds[0] - 1 && pos.getX() <= bounds[3] + 1
                && pos.getY() >= bounds[1] - 1 && pos.getY() <= bounds[4] + 1
                && pos.getZ() >= bounds[2] - 1 && pos.getZ() <= bounds[5] + 1;
    }

    // ------------------------------------------------------------- scheduling

    /**
     * The registry's per-tick work. Runs inside the level tick, so a failure
     * here - a bug, or a modded block misbehaving under a scan - must not
     * take the server down: it switches greenhouses off for the session
     * instead, logged once, and crops fall back to outdoor humidity.
     */
    public void tick(ServerLevel level) {
        try {
            tickGuarded(level);
        } catch (RuntimeException ex) {
            WorldCells.fail(ex);
            activeScan = null;
            activeProbe = null;
        }
    }

    private void tickGuarded(ServerLevel level) {
        long now = level.getGameTime();
        if (now % PERIODIC_CHECK == 0) {
            periodic(level, now);
        }
        if (!CropClimatesConfig.GREENHOUSE_ENABLED.get() || !WorldCells.isAvailable()) {
            return;
        }
        if (now % GreenhouseParticles.INTERVAL == 0) {
            for (Room room : rooms.values()) {
                GreenhouseParticles.tick(level, room);
            }
        }

        int budget = CropClimatesConfig.GREENHOUSE_CELLS_PER_TICK.get();
        while (budget > 0) {
            if (activeScan == null && !startNext(level, now)) {
                return;
            }
            if (activeScan == null) {
                continue; // joined a room without scanning
            }
            int before = activeScan.visited();
            RoomScan.Status result = activeScan.step(budget);
            budget -= Math.max(1, activeScan.visited() - before);
            if (result != RoomScan.Status.RUNNING) {
                finish(level, activeProbe, activeScan, now);
                activeProbe = null;
                activeScan = null;
            }
        }
    }

    private void periodic(ServerLevel level, long now) {
        List<UUID> orphans = new ArrayList<>();
        for (Probe probe : probes.values()) {
            long chunk = ChunkPos.asLong(probe.pos);
            if (level.areEntitiesLoaded(chunk) && level.getEntity(probe.id) == null) {
                orphans.add(probe.id);
                continue;
            }
            if (probe.dueTick <= now && !queued.contains(probe.id)) {
                queued.add(probe.id);
                queue.add(probe.id);
            }
        }
        for (UUID orphan : orphans) {
            LOGGER.debug("crop_climates: dropping hygrometer {} - its entity is gone", orphan);
            unregister(orphan);
        }
    }

    /**
     * Brings a hygrometer's next scan forward to {@code due} at the latest.
     * Queued straight away; one popped before it is due is dropped and picked
     * up again by {@link #periodic} once it is.
     */
    private void schedule(Probe probe, long due) {
        probe.dueTick = Math.min(probe.dueTick, due);
        if (queued.add(probe.id)) {
            queue.add(probe.id);
        }
    }

    /** Rooms are rescanned by their anchor; everyone else scans for themselves. */
    private Probe scanTarget(Probe probe) {
        if (probe.room != null && !probe.isAnchor()) {
            Probe anchor = probes.get(probe.room.anchor);
            if (anchor != null) {
                return anchor;
            }
        }
        return probe;
    }

    private boolean startNext(ServerLevel level, long now) {
        while (!queue.isEmpty()) {
            UUID id = queue.poll();
            queued.remove(id);
            Probe probe = probes.get(id);
            if (probe == null) {
                continue;
            }
            Probe target = scanTarget(probe);
            if (target != probe) {
                probe.dueTick = Long.MAX_VALUE; // its anchor scans for it
            }
            probe = target;
            if (probe.dueTick > now) {
                continue;
            }
            if (!level.isLoaded(probe.pos)) {
                probe.dueTick = now + UNLOADED_RETRY;
                continue;
            }
            if (probe.room == null) {
                Room existing = cellIndex.get(probe.pos.asLong());
                if (existing != null && probes.containsKey(existing.anchor)) {
                    join(probe, existing, false);
                    oweNews(existing);
                    setDirty();
                    announce(level);
                    activeScan = null;
                    return true;
                }
            }
            probe.dueTick = Long.MAX_VALUE; // until the scan finishes
            WorldCells cells = new WorldCells(level);
            activeProbe = probe;
            activeInvalidated = false;
            activeScan = new RoomScan(probe.pos, cells, cells, new RoomScan.Limits(
                    CropClimatesConfig.greenhouseMaxVolume(), CropClimatesConfig.GREENHOUSE_MIN_VOLUME.get()));
            return true;
        }
        return false;
    }

    private void finish(ServerLevel level, Probe probe, RoomScan scan, long now) {
        if (!probes.containsKey(probe.id)) {
            return;
        }
        GreenhouseStatus statusBefore = probe.status;
        Room roomBefore = probe.room;
        removeFootprint(probe);
        RoomScan.Status result = scan.status();

        if (result == RoomScan.Status.UNLOADED) {
            // Keep whatever room we had; try again once more is loaded. A room
            // left half in unloaded chunks would otherwise re-flood its loaded
            // half every 200 ticks for as long as it stays that way.
            probe.dueTick = now + ((long) UNLOADED_RETRY << Math.min(probe.misses, MAX_BACKOFF + 1));
            probe.misses++;
            if (probe.room == null) {
                probe.status = GreenhouseStatus.SCANNING;
            } else {
                addFootprint(probe, probe.room.bounds);
            }
            if (probe.status != statusBefore) {
                setDirty();
            }
            return;
        }

        UUID notify = probe.notify;
        boolean placed = probe.placed;
        probe.notify = null;
        probe.placed = false;
        probe.leak = scan.leak();
        if (result == RoomScan.Status.TOO_LARGE) {
            // A cave or a Nether cavern never seals, and every retry would flood a
            // whole max-size room's worth of cells - so stop until a player asks.
            // Hygrometers that shared the room are in the same space: they park too.
            boolean hadRoom = probe.room != null;
            if (probe.isAnchor()) {
                dissolve(probe.room, now, true);
            } else {
                leaveRoom(probe, true);
            }
            park(probe);
            tellTooLarge(level, notify);
            if (hadRoom || statusBefore != GreenhouseStatus.TOO_LARGE) {
                setDirty();
            }
            return;
        }

        addFootprint(probe, scan.bounds());
        boolean changed;
        if (result == RoomScan.Status.ENCLOSED) {
            changed = installRoom(probe, scan, now);
            oweNews(probe.room);
            if (notify != null && !notify.equals(probe.placer)) {
                announcements.add(new Announcement(probe.id, notify, News.RESCANNED));
            }
            announce(level);
            CropAdvancements.onGreenhouseScanned(level, probe.room);
            probe.misses = 0;
            probe.dueTick = now + stagger(probe, CropClimatesConfig.GREENHOUSE_RESCAN_INTERVAL.get());
        } else {
            changed = probe.room != null;
            if (probe.isAnchor()) {
                dissolve(probe.room, now, false);
            } else {
                leaveRoom(probe, true);
            }
            if (result == RoomScan.Status.TOO_SMALL) {
                probe.status = GreenhouseStatus.TOO_SMALL;
                tellTooSmall(level, notify);
            } else {
                probe.status = GreenhouseStatus.OUTDOOR;
                boolean indoors = !probe.pos.equals(probe.leak);
                // One hung out in the open on purpose is not a failed greenhouse.
                if (indoors || !placed) {
                    tellLeak(level, notify, indoors ? probe.leak : null);
                }
                if (indoors && (notify != null || roomBefore != null)) {
                    puff(level, probe.leak);
                }
            }
            // Outdoor and too-small retries stay prompt - they are cheap, and a
            // player closing a room up expects it to become a greenhouse.
            probe.misses = 0;
            probe.dueTick = now + stagger(probe, CropClimatesConfig.GREENHOUSE_UNSEALED_RETRY_INTERVAL.get());
        }
        if (activeInvalidated) {
            probe.dueTick = Math.min(probe.dueTick, now + CropClimatesConfig.GREENHOUSE_CHANGE_DELAY.get());
        }
        // A routine rescan of an unchanged room has nothing new to save, and
        // re-serialising every room's cells on each autosave is not free.
        if (changed || probe.status != statusBefore || probe.room != roomBefore) {
            setDirty();
        }
    }

    /** Too large: no footprint and no due time, so nothing but {@link #requestScan} wakes it. */
    private void park(Probe probe) {
        removeFootprint(probe);
        probe.status = GreenhouseStatus.TOO_LARGE;
        probe.dueTick = Long.MAX_VALUE;
        probe.misses = 0;
    }

    /** Tells the player who placed or rescanned a hygrometer that its space is too large for a greenhouse. */
    private static void tellTooLarge(ServerLevel level, @Nullable UUID player) {
        ServerPlayer target = player == null ? null : level.getServer().getPlayerList().getPlayer(player);
        if (target != null) {
            target.sendSystemMessage(ClimateReport.key("hygrometer.too_large_message",
                    ClimateReport.value(CropClimatesConfig.greenhouseMaxVolume())).withStyle(ChatFormatting.YELLOW));
        }
    }

    /** Tells the player who placed or rescanned a hygrometer that its space is too small for a greenhouse. */
    private static void tellTooSmall(ServerLevel level, @Nullable UUID player) {
        ServerPlayer target = player == null ? null : level.getServer().getPlayerList().getPlayer(player);
        if (target != null) {
            target.sendSystemMessage(ClimateReport.key("hygrometer.too_small_message",
                    ClimateReport.value(CropClimatesConfig.GREENHOUSE_MIN_VOLUME.get())).withStyle(ChatFormatting.YELLOW));
        }
    }

    /** Tells the player who placed or rescanned a hygrometer where its room is open, or that it hangs outdoors. */
    private static void tellLeak(ServerLevel level, @Nullable UUID player, @Nullable BlockPos leak) {
        ServerPlayer target = player == null ? null : level.getServer().getPlayerList().getPlayer(player);
        if (target != null) {
            target.sendSystemMessage((leak == null ? ClimateReport.key("hygrometer.outdoor_message")
                    : ClimateReport.key("hygrometer.leak_message", ClimateReport.value(leak.toShortString())))
                    .withStyle(ChatFormatting.YELLOW));
        }
    }

    /** A lingering puff where a room is open to the sky. */
    public static void puff(ServerLevel level, BlockPos leak) {
        level.sendParticles(CropClimates.GREENHOUSE_LEAK.get(), leak.getX() + 0.5, leak.getY() + 0.5, leak.getZ() + 0.5,
                16, 0.2, 0.15, 0.2, 0.0);
    }

    /**
     * Tells each player whose hygrometer is now part of a greenhouse, and
     * grants the greenhouse advancement when one they hung was there as it sealed.
     * A placer who is offline is told after a later rescan instead.
     */
    private void announce(ServerLevel level) {
        for (Announcement a : announcements) {
            Probe probe = probes.get(a.hygrometer());
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(a.player());
            if (probe == null || probe.room == null || player == null) {
                continue;
            }
            player.sendSystemMessage(ClimateReport.key("hygrometer.sealed_message", ClimateReport.value(probe.room.size()),
                    ClimateReport.pct(probe.room.humidity(level))).withStyle(ChatFormatting.GREEN));
            if (a.news() != News.RESCANNED) {
                probe.placer = null;
                setDirty();
            }
            if (a.news() == News.CREATED) {
                CropAdvancements.award(player, CropAdvancements.GREENHOUSE);
            }
        }
        announcements.clear();
    }

    /** Queues the news for everyone who hung a hygrometer in this greenhouse and has not heard yet. */
    private void oweNews(Room room) {
        for (UUID memberId : room.members) {
            Probe member = probes.get(memberId);
            if (member != null && member.placer != null) {
                announcements.add(new Announcement(member.id, member.placer,
                        member.founder || member.isAnchor() ? News.CREATED : News.JOINED));
            }
        }
    }

    /** Spreads routine rescans out so rooms placed together do not rescan together. */
    private static long stagger(Probe probe, int interval) {
        return interval + Math.floorMod(probe.id.hashCode(), Math.max(1, interval / 4));
    }

    /** Installs an enclosed scan as {@code anchor}'s room; returns whether anything worth saving changed. */
    private boolean installRoom(Probe anchor, RoomScan scan, long now) {
        Room room = anchor.isAnchor() ? anchor.room : null;
        boolean changed = false;
        boolean created = room == null;
        if (created) {
            leaveRoom(anchor, true);
            room = new Room(UUID.randomUUID());
            rooms.put(room.id, room);
            changed = true;
        }
        LongOpenHashSet previousCells = room.interior;
        int[] previousBounds = room.bounds;
        changed |= room.update(scan, anchor.id, now);

        // Any other greenhouse whose anchor this scan now reaches (a wall came
        // down between two rooms) merges into this one. Merely sharing cells
        // is not enough: two rooms either side of one wall can both count
        // some of its cells, and merging on that would have them absorb each
        // other in turn, forever.
        List<Room> absorbed = new ArrayList<>();
        for (Room other : rooms.values()) {
            if (other != room && room.interior.contains(other.anchorPos.asLong())) {
                absorbed.add(other);
            }
        }
        changed |= !absorbed.isEmpty();
        for (Room other : absorbed) {
            rooms.remove(other.id);
            unindex(other);
            for (UUID memberId : List.copyOf(other.members)) {
                Probe member = probes.get(memberId);
                if (member != null) {
                    member.room = null;
                    member.status = GreenhouseStatus.SCANNING;
                    schedule(member, now); // joins below if it is inside
                }
            }
            other.members.clear();
        }
        reindex(room, previousCells, previousBounds);

        // Members that are no longer inside leave; hygrometers that are inside join.
        for (UUID memberId : List.copyOf(room.members)) {
            Probe member = probes.get(memberId);
            if (member == null || !room.interior.contains(member.pos.asLong())) {
                room.members.remove(memberId);
                changed = true;
                if (member != null) {
                    member.room = null;
                    member.status = GreenhouseStatus.SCANNING;
                    schedule(member, now);
                }
            }
        }
        for (Probe probe : probes.values()) {
            // One still inside its own greenhouse stays there - it hangs in a
            // cell both rooms share, and taking it would only be taken back.
            if (probe.room != room && room.interior.contains(probe.pos.asLong())
                    && (probe.room == null || !probe.room.interior.contains(probe.pos.asLong()))) {
                if (probe.room != null) {
                    probe.room.members.remove(probe.id);
                }
                // Only one that was in no greenhouse helped found this one.
                join(probe, room, created && probe.status != GreenhouseStatus.GREENHOUSE);
                changed = true;
            }
        }
        anchor.room = room;
        anchor.status = GreenhouseStatus.GREENHOUSE;
        changed |= room.members.add(anchor.id);
        return changed;
    }

    /**
     * Brings the cell index in line with a room's new interior by difference,
     * so rescanning an unchanged room costs lookups only. A cell another
     * greenhouse already holds - one in the wall they share - stays with it,
     * so neither room's rescan moves it.
     *
     * <p>Removing every cell and putting them back in the new set's hash
     * order made fastutil's linear probing cluster - about 350 ms for one
     * rescan of a max-size room. Bulk inserts are sized first for the same
     * reason: inserting in another table's hash order into a table that
     * grows as it goes clusters just as badly.
     */
    private void reindex(Room room, LongOpenHashSet previousCells, int[] previousBounds) {
        if (previousCells != room.interior) {
            List<Room> neighbours = null;
            for (LongIterator it = previousCells.iterator(); it.hasNext(); ) {
                long cell = it.nextLong();
                if (!room.interior.contains(cell) && cellIndex.get(cell) == room) {
                    if (neighbours == null) {
                        neighbours = neighbours(room, previousBounds);
                    }
                    release(cell, neighbours);
                }
            }
        }
        int missing = 0;
        for (LongIterator it = room.interior.iterator(); it.hasNext(); ) {
            if (!cellIndex.containsKey(it.nextLong())) {
                missing++;
            }
        }
        if (missing > 0) {
            cellIndex.ensureCapacity(cellIndex.size() + missing);
            for (LongIterator it = room.interior.iterator(); it.hasNext(); ) {
                cellIndex.putIfAbsent(it.nextLong(), room);
            }
        }
    }

    /** The other greenhouses whose walls-included bounds touch {@code bounds} - the only ones that can share its cells. */
    private List<Room> neighbours(Room room, int[] bounds) {
        List<Room> found = new ArrayList<>(2);
        for (Room other : rooms.values()) {
            int[] b = other.bounds;
            if (other != room
                    && b[0] <= bounds[3] && b[3] >= bounds[0]
                    && b[1] <= bounds[4] && b[4] >= bounds[1]
                    && b[2] <= bounds[5] && b[5] >= bounds[2]) {
                found.add(other);
            }
        }
        return found;
    }

    /** Takes a cell out of the index, or hands it to a neighbour that shares it. */
    private void release(long cell, List<Room> neighbours) {
        for (Room other : neighbours) {
            if (other.interior.contains(cell)) {
                cellIndex.put(cell, other);
                return;
            }
        }
        cellIndex.remove(cell);
    }

    /** @param founder whether the room has only just become a greenhouse, with this hygrometer in it */
    private void join(Probe probe, Room room, boolean founder) {
        if (probe.footprint != null && !probe.id.equals(room.anchor)) {
            removeFootprint(probe);
        }
        probe.room = room;
        probe.status = GreenhouseStatus.GREENHOUSE;
        probe.founder = founder;
        // Whoever hung it hears through oweNews(). A room's own anchor comes
        // through here too, as the room is installed: finish() announces that one.
        if (!probe.id.equals(room.anchor) && probe.placer == null && probe.notify != null) {
            announcements.add(new Announcement(probe.id, probe.notify, News.RESCANNED));
        }
        probe.notify = null;
        probe.placed = false;
        probe.leak = null;
        room.members.add(probe.id);
        if (!probe.id.equals(room.anchor)) {
            probe.dueTick = Long.MAX_VALUE; // the anchor rescans for everyone
        }
    }

    /**
     * Takes a hygrometer out of its room. When the anchor leaves, the room
     * either passes to another member (rescanned from there) or, with
     * {@code dissolveIfLast} and nobody left, is deleted.
     */
    private void leaveRoom(Probe probe, boolean dissolveIfLast) {
        Room room = probe.room;
        if (room == null) {
            return;
        }
        probe.room = null;
        room.members.remove(probe.id);
        if (!probe.id.equals(room.anchor)) {
            return;
        }
        Probe successor = room.members.stream().map(probes::get).filter(p -> p != null).findFirst().orElse(null);
        if (successor != null) {
            room.anchor = successor.id;
            // Watch the room for changes until the successor's own scan
            // replaces this with its fresh bounds.
            if (successor.footprint == null) {
                addFootprint(successor, room.bounds);
            }
            schedule(successor, 0);
        } else if (dissolveIfLast) {
            rooms.remove(room.id);
            unindex(room);
        }
    }

    /**
     * The room is gone. If its anchor's scan leaked, every member looks again
     * for itself; if it came back too large, they are all in that same space
     * and park with the anchor instead of flooding it once each.
     */
    private void dissolve(Room room, long now, boolean parkMembers) {
        rooms.remove(room.id);
        unindex(room);
        for (UUID memberId : List.copyOf(room.members)) {
            Probe member = probes.get(memberId);
            if (member != null) {
                member.room = null;
                member.status = GreenhouseStatus.SCANNING;
                if (member.id.equals(room.anchor)) {
                    continue;
                }
                if (parkMembers) {
                    park(member);
                } else {
                    schedule(member, now);
                }
            }
        }
        room.members.clear();
    }

    /** Takes a room that is no longer in {@link #rooms} out of the index; cells it shared pass to its neighbour. */
    private void unindex(Room room) {
        List<Room> neighbours = neighbours(room, room.bounds);
        for (LongIterator it = room.interior.iterator(); it.hasNext(); ) {
            long cell = it.nextLong();
            if (cellIndex.get(cell) == room) {
                release(cell, neighbours);
            }
        }
    }

    private void addFootprint(Probe probe, int[] bounds) {
        probe.footprint = bounds;
        forEachSection(bounds, key -> sectionIndex.computeIfAbsent(key, k -> new ArrayList<>(2)).add(probe));
    }

    private void removeFootprint(Probe probe) {
        if (probe.footprint == null) {
            return;
        }
        forEachSection(probe.footprint, key -> {
            List<Probe> list = sectionIndex.get(key);
            if (list != null) {
                list.remove(probe);
                if (list.isEmpty()) {
                    sectionIndex.remove(key);
                }
            }
        });
        probe.footprint = null;
    }

    private static void forEachSection(int[] b, java.util.function.LongConsumer action) {
        int sx0 = SectionPos.blockToSectionCoord(b[0] - 1), sx1 = SectionPos.blockToSectionCoord(b[3] + 1);
        int sy0 = SectionPos.blockToSectionCoord(b[1] - 1), sy1 = SectionPos.blockToSectionCoord(b[4] + 1);
        int sz0 = SectionPos.blockToSectionCoord(b[2] - 1), sz1 = SectionPos.blockToSectionCoord(b[5] + 1);
        for (int x = sx0; x <= sx1; x++) {
            for (int y = sy0; y <= sy1; y++) {
                for (int z = sz0; z <= sz1; z++) {
                    action.accept(SectionPos.asLong(x, y, z));
                }
            }
        }
    }

    // ------------------------------------------------------------ persistence

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag roomList = new ListTag();
        for (Room room : rooms.values()) {
            roomList.add(room.save());
        }
        tag.put("Rooms", roomList);

        ListTag probeList = new ListTag();
        for (Probe probe : probes.values()) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Id", probe.id);
            entry.put("Pos", NbtUtils.writeBlockPos(probe.pos));
            if (probe.support != null) {
                entry.put("Support", NbtUtils.writeBlockPos(probe.support));
            }
            if (probe.room != null) {
                entry.putUUID("Room", probe.room.id);
            }
            entry.putString("Status", probe.status.name());
            if (probe.placer != null) {
                entry.putUUID("Placer", probe.placer);
                entry.putBoolean("Founder", probe.founder);
            }
            probeList.add(entry);
        }
        tag.put("Hygrometers", probeList);
        return tag;
    }

    /**
     * Rooms come back with their cells, so crops resolve immediately; every
     * hygrometer is due for a fresh scan on the first tick to catch anything
     * that changed while the world was off - except one parked as too large,
     * which keeps waiting for a player.
     */
    static GreenhouseRegistry load(CompoundTag tag, HolderLookup.Provider registries) {
        GreenhouseRegistry registry = new GreenhouseRegistry();
        int cells = 0;
        for (Tag entry : tag.getList("Rooms", Tag.TAG_COMPOUND)) {
            Room room = Room.load((CompoundTag) entry);
            room.members.clear();
            registry.rooms.put(room.id, room);
            cells += room.interior.size();
        }
        // Sized up front - see reindex() on why hash-order inserts must not grow the table.
        registry.cellIndex.ensureCapacity(cells);
        for (Room room : registry.rooms.values()) {
            for (LongIterator it = room.interior.iterator(); it.hasNext(); ) {
                registry.cellIndex.put(it.nextLong(), room);
            }
        }
        for (Tag raw : tag.getList("Hygrometers", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) raw;
            BlockPos pos = NbtUtils.readBlockPos(entry, "Pos").orElse(null);
            if (pos == null) {
                continue;
            }
            Probe probe = new Probe(entry.getUUID("Id"), pos);
            // Older saves lack it; the entity supplies it when it loads.
            NbtUtils.readBlockPos(entry, "Support").ifPresent(support -> registry.setSupport(probe, support));
            if (entry.hasUUID("Placer")) {
                probe.placer = entry.getUUID("Placer");
                probe.founder = entry.getBoolean("Founder");
            }
            if (entry.hasUUID("Room")) {
                Room room = registry.rooms.get(entry.getUUID("Room"));
                if (room != null) {
                    probe.room = room;
                    room.members.add(probe.id);
                }
            }
            try {
                probe.status = GreenhouseStatus.valueOf(entry.getString("Status"));
            } catch (IllegalArgumentException ex) {
                probe.status = GreenhouseStatus.SCANNING;
            }
            if (probe.room != null && probe.room.anchor.equals(probe.id)) {
                registry.addFootprint(probe, probe.room.bounds);
            }
            probe.dueTick = probe.status == GreenhouseStatus.TOO_LARGE ? Long.MAX_VALUE : 0;
            registry.probes.put(probe.id, probe);
        }
        // Rooms nobody points at any more cannot be rescanned - drop them.
        for (Room room : List.copyOf(registry.rooms.values())) {
            if (room.members.isEmpty() || !room.members.contains(room.anchor)) {
                if (!room.members.isEmpty()) {
                    room.anchor = room.members.iterator().next();
                    continue;
                }
                registry.rooms.remove(room.id);
                registry.unindex(room);
            }
        }
        for (Probe probe : registry.probes.values()) {
            if (probe.dueTick != Long.MAX_VALUE) {
                registry.queued.add(probe.id);
                registry.queue.add(probe.id);
            }
        }
        return registry;
    }
}
