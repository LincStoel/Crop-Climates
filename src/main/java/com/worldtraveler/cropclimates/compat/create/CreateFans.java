package com.worldtraveler.cropclimates.compat.create;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

import java.util.function.LongPredicate;

/**
 * Create's encased fans as greenhouse humidity sources: a fan blowing through
 * water (splashing) humidifies, one blowing through lava (blasting) or fire
 * (smoking) dries, scaled by its speed. Safe to call without Create
 * installed - everything that names a Create class lives in
 * {@link CreateFanReader}, which is only touched once Create is known to be
 * loaded. If Create ever throws here, fans are ignored for the session,
 * logged once.
 */
public final class CreateFans {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final boolean LOADED = ModList.get().isLoaded("create");
    private static volatile boolean available = true;

    private CreateFans() {
    }

    /** Whether the block at {@code pos} is a Create air current source - an encased fan. */
    public static boolean isFan(BlockGetter level, BlockPos pos, BlockState state) {
        if (!LOADED || !available || !state.hasBlockEntity()) {
            return false;
        }
        try {
            return CreateFanReader.isFan(level.getBlockEntity(pos));
        } catch (RuntimeException | LinkageError ex) {
            fail(ex);
            return false;
        }
    }

    /** {@link #isFan(BlockGetter, BlockPos, BlockState)} that only reads the block once Create is known to be loaded. */
    public static boolean isFan(BlockGetter level, BlockPos pos) {
        return LOADED && available && isFan(level, pos, level.getBlockState(pos));
    }

    /**
     * The signed weight the fan at {@code packedPos} adds to a room right now:
     * positive when its splashing air reaches an {@code interior} cell,
     * negative for blasting or smoking air, zero when it is stopped, unloaded,
     * gone, or blowing anything else (or nothing) into the room.
     */
    public static double weight(Level level, long packedPos, LongPredicate interior) {
        if (!LOADED || !available) {
            return 0.0;
        }
        BlockPos pos = BlockPos.of(packedPos);
        // getBlockEntity would load the chunk.
        if (!level.isLoaded(pos)) {
            return 0.0;
        }
        try {
            return CreateFanReader.weight(level.getBlockEntity(pos), pos, interior);
        } catch (RuntimeException | LinkageError ex) {
            fail(ex);
            return 0.0;
        }
    }

    private static void fail(Throwable ex) {
        if (available) {
            available = false;
            LOGGER.warn("crop_climates: reading a Create fan failed, fans no longer affect greenhouse humidity "
                    + "this session", ex);
        }
    }
}
