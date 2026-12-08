package com.worldtraveler.cropclimates.entity;

import com.mojang.logging.LogUtils;
import com.worldtraveler.cropclimates.CropClimates;
import com.worldtraveler.cropclimates.advancement.CropAdvancements;
import com.worldtraveler.cropclimates.climate.HumiditySource;
import com.worldtraveler.cropclimates.climate.TemperatureUnits;
import com.worldtraveler.cropclimates.greenhouse.GreenhouseRegistry;
import com.worldtraveler.cropclimates.greenhouse.GreenhouseStatus;
import com.worldtraveler.cropclimates.greenhouse.Greenhouses;
import com.worldtraveler.cropclimates.greenhouse.Room;
import com.worldtraveler.cropclimates.report.ClimateReport;
import com.worldtraveler.cropclimates.report.Panel;
import com.worldtraveler.cropclimates.report.Panels;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DiodeBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.level.BlockEvent;

import javax.annotation.Nullable;
import java.util.List;
import java.util.UUID;

/**
 * A wall-hung hygrometer, like an item frame. It establishes a greenhouse:
 * the {@link GreenhouseRegistry} scans the room it hangs in, and every crop
 * inside then grows by the room's humidity. Hung anywhere not sealed, it just
 * reads the outdoor air (rain included) and keeps checking, so closing the
 * room up turns it into a greenhouse on its own. Hung in a space too large
 * for a greenhouse (a cave), it stops checking until shift-right-clicked.
 *
 * <p>Humidity and status are synced to clients for the dial and Jade; the
 * panel is built server side. Shift-right-click rescans; a name tag names the
 * hygrometer and its greenhouse, and the dropped item keeps that name.
 */
public class HygrometerEntity extends HangingEntity {

    private static final EntityDataAccessor<Float> DATA_HUMIDITY =
            SynchedEntityData.defineId(HygrometerEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> DATA_STATUS =
            SynchedEntityData.defineId(HygrometerEntity.class, EntityDataSerializers.INT);

    private static final double DEPTH = 0.0625;
    private static final double SIZE = 0.625;
    private static final int REFRESH_TICKS = 20;
    private static final int CLICK_COOLDOWN = 20;

    /** Game time of the last right-click that counted; starts far enough back that the first always does. */
    private long lastClick = -CLICK_COOLDOWN;

    public HygrometerEntity(EntityType<? extends HygrometerEntity> type, Level level) {
        super(type, level);
    }

    public HygrometerEntity(Level level, BlockPos pos, Direction direction) {
        super(CropClimates.HYGROMETER_ENTITY.get(), level, pos);
        this.setDirection(direction);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(DATA_HUMIDITY, 0.0F);
        builder.define(DATA_STATUS, GreenhouseStatus.SCANNING.ordinal());
    }

    /** Humidity (0-1) the dial shows: the greenhouse's, or the outdoor air's. */
    public float humidity() {
        return entityData.get(DATA_HUMIDITY);
    }

    public GreenhouseStatus status() {
        return GreenhouseStatus.byId(entityData.get(DATA_STATUS));
    }

    // -------------------------------------------------------------- placement

    @Override
    protected AABB calculateBoundingBox(BlockPos pos, Direction direction) {
        Vec3 center = Vec3.atCenterOf(pos).relative(direction, -0.46875);
        Direction.Axis axis = direction.getAxis();
        double dx = axis == Direction.Axis.X ? DEPTH : SIZE;
        double dz = axis == Direction.Axis.Z ? DEPTH : SIZE;
        return AABB.ofSize(center, dx, SIZE, dz);
    }

    @Override
    public boolean survives() {
        if (!level().noCollision(this)) {
            return false;
        }
        BlockState behind = level().getBlockState(pos.relative(direction.getOpposite()));
        return (behind.isSolid() || DiodeBlock.isDiode(behind))
                && level().getEntities(this, getBoundingBox(), HANGING_ENTITY).isEmpty();
    }

    /**
     * Drops hygrometers the moment the block holding them goes, like a torch,
     * instead of waiting for {@link HangingEntity}'s 100-tick survival check.
     */
    public static void onNeighborNotify(BlockEvent.NeighborNotifyEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || event.getState().isSolid()) {
            return;
        }
        try {
            // This fires for every block update in the world; the registry knows
            // which blocks hold hygrometers, so the usual case is one hash miss
            // instead of an entity query.
            List<UUID> hung = Greenhouses.get(level).hangingOn(event.getPos());
            if (hung == null) {
                return;
            }
            for (UUID id : List.copyOf(hung)) {
                if (level.getEntity(id) instanceof HygrometerEntity hygrometer
                        && !hygrometer.isRemoved() && !hygrometer.survives()) {
                    hygrometer.discard();
                    hygrometer.dropItem(null);
                }
            }
        } catch (RuntimeException ex) {
            // Vanilla's own 100-tick survival check still drops it later.
            logOnce(ex);
        }
    }

    private static volatile boolean loggedFailure;

    private static void logOnce(RuntimeException ex) {
        if (!loggedFailure) {
            loggedFailure = true;
            LogUtils.getLogger().warn("crop_climates: hygrometer update failed; further failures are not logged", ex);
        }
    }

    @Override
    public void playPlacementSound() {
        playSound(SoundEvents.ITEM_FRAME_PLACE, 1.0F, 1.0F);
    }

    @Override
    public void dropItem(@Nullable Entity breaker) {
        playSound(SoundEvents.ITEM_FRAME_BREAK, 1.0F, 1.0F);
        spawnBreakParticles();
        if (!level().getGameRules().getBoolean(GameRules.RULE_DOENTITYDROPS)) {
            return;
        }
        if (breaker instanceof Player player && player.hasInfiniteMaterials()) {
            return;
        }
        spawnAtLocation(asItem());
    }

    private void spawnBreakParticles() {
        if (level() instanceof ServerLevel serverLevel) {
            ItemParticleOption particle = new ItemParticleOption(ParticleTypes.ITEM, new ItemStack(CropClimates.HYGROMETER.get()));
            AABB box = getBoundingBox();
            serverLevel.sendParticles(particle, box.getCenter().x, box.getCenter().y, box.getCenter().z,
                    12, box.getXsize() / 4.0, box.getYsize() / 4.0, box.getZsize() / 4.0, 0.05);
        }
    }

    @Override
    public ItemStack getPickResult() {
        return asItem();
    }

    /** This hygrometer as an item, keeping its name. */
    private ItemStack asItem() {
        ItemStack stack = new ItemStack(CropClimates.HYGROMETER.get());
        stack.set(DataComponents.CUSTOM_NAME, getCustomName());
        return stack;
    }

    // -------------------------------------------------------------- lifecycle

    @Override
    public void onAddedToLevel() {
        super.onAddedToLevel();
        if (level() instanceof ServerLevel serverLevel) {
            Greenhouses.get(serverLevel).register(getUUID(), pos, support(), serverLevel.getGameTime());
            refresh(serverLevel);
        }
    }

    @Override
    public void remove(RemovalReason reason) {
        if (reason.shouldDestroy() && level() instanceof ServerLevel serverLevel) {
            Greenhouses.get(serverLevel).unregister(getUUID());
        }
        super.remove(reason);
    }

    @Override
    public void tick() {
        super.tick();
        if (level() instanceof ServerLevel serverLevel && !isRemoved() && tickCount % REFRESH_TICKS == 0) {
            try {
                refresh(serverLevel);
            } catch (RuntimeException ex) {
                logOnce(ex);
            }
        }
    }

    /** The block this hygrometer hangs on. */
    private BlockPos support() {
        return pos.relative(direction.getOpposite());
    }

    private void refresh(ServerLevel level) {
        GreenhouseRegistry registry = Greenhouses.get(level);
        if (!registry.isRegisteredAt(getUUID(), pos)) {
            // Moved without being removed (a teleport): scan from where it hangs now.
            registry.register(getUUID(), pos, support(), level.getGameTime());
        }
        GreenhouseStatus status;
        double humidity;
        Room room = null;
        if (!Greenhouses.enabled()) {
            status = GreenhouseStatus.DISABLED;
        } else {
            status = registry.statusOf(getUUID());
            room = registry.roomOf(getUUID());
        }
        if (status == GreenhouseStatus.GREENHOUSE && room != null) {
            humidity = room.humidity(level);
        } else {
            humidity = HumiditySource.outdoor(level, pos).humidity();
            if (status == GreenhouseStatus.GREENHOUSE) {
                status = GreenhouseStatus.SCANNING;
            }
        }
        GreenhouseStatus previousStatus = status();
        if (status == GreenhouseStatus.GREENHOUSE && previousStatus != GreenhouseStatus.GREENHOUSE) {
            spawnGreenhouseParticles(level);
        } else if ((status == GreenhouseStatus.TOO_SMALL || status == GreenhouseStatus.TOO_LARGE) && previousStatus != status) {
            spawnFailureParticles(level);
        }
        entityData.set(DATA_HUMIDITY, (float) humidity);
        entityData.set(DATA_STATUS, status.ordinal());
    }

    /** A puff of bonemeal-like sparkles, like a crop growing, when this hygrometer seals or joins a greenhouse. */
    private void spawnGreenhouseParticles(ServerLevel level) {
        AABB box = getBoundingBox();
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, box.getCenter().x, box.getCenter().y, box.getCenter().z,
                10, box.getXsize() / 2.0, box.getYsize() / 2.0, box.getZsize() / 2.0, 0.0);
    }

    /**
     * A puff of the greenhouse's own dry-air dust when a sealed room turns out
     * too small or too large to be one. Not shown for a hygrometer hung out in
     * the open - that is just outdoor air, not a failed attempt.
     */
    private void spawnFailureParticles(ServerLevel level) {
        AABB box = getBoundingBox();
        level.sendParticles(CropClimates.GREENHOUSE_DUST.get(), box.getCenter().x, box.getCenter().y, box.getCenter().z,
                10, box.getXsize() / 2.0, box.getYsize() / 2.0, box.getZsize() / 2.0, 0.0);
    }

    @Nullable
    private Room room(GreenhouseRegistry registry) {
        return Greenhouses.enabled() ? registry.roomOf(getUUID()) : null;
    }

    @Nullable
    private BlockPos leak(GreenhouseRegistry registry) {
        return status() == GreenhouseStatus.OUTDOOR ? registry.leakOf(getUUID()) : null;
    }

    /** What the panel shows {@code player} for this hygrometer. */
    public Panel panel(ServerPlayer player) {
        GreenhouseRegistry registry = Greenhouses.get(player.serverLevel());
        Room room = room(registry);
        CropAdvancements.onGreenhouseRead(player, room);
        return Panels.hygrometer(player.serverLevel(), pos, status(), room, greenhouseName(player.serverLevel(), room),
                leak(registry), TemperatureUnits.forPlayer(player));
    }

    /** This hygrometer's name, or else that of the first named hygrometer sharing its room. */
    @Nullable
    private Component greenhouseName(ServerLevel level, @Nullable Room room) {
        if (hasCustomName() || room == null) {
            return getCustomName();
        }
        for (UUID member : room.members()) {
            if (level.getEntity(member) instanceof HygrometerEntity other && other.hasCustomName()) {
                return other.getCustomName();
            }
        }
        return null;
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand) {
        if (!(level() instanceof ServerLevel serverLevel)) {
            return InteractionResult.SUCCESS;
        }
        ItemStack held = player.getItemInHand(hand);
        Component name = held.is(Items.NAME_TAG) ? held.get(DataComponents.CUSTOM_NAME) : null;
        if (name != null) {
            // A name tag names the hygrometer, and so its greenhouse. Using the same name again costs nothing.
            if (!name.equals(getCustomName())) {
                setCustomName(name);
                held.consume(1, player);
            }
            if (player instanceof ServerPlayer serverPlayer) {
                CropAdvancements.award(serverPlayer, CropAdvancements.NAMED);
            }
            return InteractionResult.CONSUME;
        }
        long now = serverLevel.getGameTime();
        if (now >= lastClick && now - lastClick < CLICK_COOLDOWN) {
            return InteractionResult.CONSUME;
        }
        lastClick = now;
        GreenhouseRegistry registry = Greenhouses.get(serverLevel);
        if (player.isSecondaryUseActive() && Greenhouses.enabled()) {
            // Shift-right-click: read the room again. The only thing that wakes a
            // hygrometer parked as too large. The player hears how it went.
            registry.requestScan(getUUID(), now, player.getUUID());
            player.displayClientMessage(ClimateReport.key("hygrometer.rescanning"), true);
            return InteractionResult.CONSUME;
        }
        refresh(serverLevel);
        if (player instanceof ServerPlayer serverPlayer) {
            CropAdvancements.onGreenhouseRead(serverPlayer, room(registry));
        }
        BlockPos leak = leak(registry);
        if (leak != null) {
            GreenhouseRegistry.puff(serverLevel, leak);
        }
        return InteractionResult.CONSUME;
    }

    // ------------------------------------------------------------ persistence

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putByte("Facing", (byte) direction.get2DDataValue());
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        setDirection(Direction.from2DDataValue(tag.getByte("Facing")));
    }

    @Override
    public Packet<ClientGamePacketListener> getAddEntityPacket(ServerEntity entity) {
        return new ClientboundAddEntityPacket(this, direction.get3DDataValue(), getPos());
    }

    @Override
    public void recreateFromPacket(ClientboundAddEntityPacket packet) {
        super.recreateFromPacket(packet);
        setDirection(Direction.from3DDataValue(packet.getData()));
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        double range = 16.0 * 64.0 * getViewScale();
        return distance < range * range;
    }
}
