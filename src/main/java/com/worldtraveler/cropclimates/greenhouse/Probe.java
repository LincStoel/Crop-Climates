package com.worldtraveler.cropclimates.greenhouse;

import net.minecraft.core.BlockPos;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * One hygrometer as the {@link GreenhouseRegistry} tracks it - it outlives
 * the entity being loaded, so crops keep resolving their room even before
 * the hygrometer itself is back after a restart.
 */
final class Probe {

    final UUID id;
    BlockPos pos;
    /** The block it hangs on, or {@code null} until its entity has reported it. */
    BlockPos support;
    /** The room this hygrometer is in, or {@code null}. */
    Room room;
    GreenhouseStatus status = GreenhouseStatus.SCANNING;
    /**
     * Bounds (walls included) of this hygrometer's own last scan, used to
     * notice block changes that could alter it. {@code null} for a hygrometer
     * that joined a room another hygrometer scans.
     */
    int[] footprint;
    /** Game time this hygrometer should next be scanned; {@code Long.MAX_VALUE} while parked as too large. */
    long dueTick;
    /**
     * Consecutive scans that came back unloaded with nothing changed in
     * between; each doubles the wait before the next retry.
     */
    int misses;
    /**
     * The player who placed or shift-right-clicked this hygrometer, told how
     * its next scan goes. Not saved.
     */
    @Nullable
    UUID notify;
    /** Whether {@link #notify} just placed it, rather than asking for a rescan. */
    boolean placed;
    /**
     * Who hung it, until they hear it is part of a greenhouse: however long
     * the room took to seal, that is when they get the news and the
     * advancement. Saved.
     */
    @Nullable
    UUID placer;
    /**
     * Whether it was already hanging in its room when that room first sealed,
     * which earns {@link #placer} the advancement. Saved along with the placer.
     */
    boolean founder;
    /** Where the last scan saw the sky; {@link #pos} itself when it simply hangs outdoors. Not saved. */
    @Nullable
    BlockPos leak;

    Probe(UUID id, BlockPos pos) {
        this.id = id;
        this.pos = pos.immutable();
    }

    boolean isAnchor() {
        return room != null && id.equals(room.anchor);
    }
}
