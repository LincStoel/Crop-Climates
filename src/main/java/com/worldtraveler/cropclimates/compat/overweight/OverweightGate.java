package com.worldtraveler.cropclimates.compat.overweight;

import com.worldtraveler.cropclimates.CropClimatesConfig;
import com.worldtraveler.cropclimates.growth.CropGrowHandlers;
import com.worldtraveler.cropclimates.growth.GrowthGovernor;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Climate rules for Overweight Farming, called from the optional mixins in
 * {@code mixin.compat} (applied only when that mod is installed). Names no
 * Overweight Farming class, so it loads either way.
 *
 * <p>Overweight Farming rolls a giant once per growth event at a fixed stage,
 * ignoring our veto - a crop we slow down sits at that stage longer and would
 * roll more often, so harsh climates would make more giants. Giants instead
 * need a thriving crop. Its straw hat grows crops directly, firing no growth
 * event, so each hat step is put through the same odds a normal tick gets.
 *
 * <p>Any failure counts against the growth error budget and lets Overweight
 * Farming behave as it would without us.
 */
public final class OverweightGate {

    private OverweightGate() {
    }

    /** Whether the crop at {@code pos} may turn into a giant now. */
    public static boolean allowsGiant(ServerLevel level, BlockPos pos, BlockState state) {
        if (CropGrowHandlers.isDisabled()) {
            return true;
        }
        try {
            GrowthGovernor.GrowthReading reading = GrowthGovernor.read(level, pos, state);
            return reading == null || thriving(reading.total(), CropClimatesConfig.OVERWEIGHT_MIN_GROWTH.get());
        } catch (RuntimeException ex) {
            CropGrowHandlers.fail("Overweight Farming giant", ex);
            return true;
        }
    }

    /**
     * Whether one straw hat growth step at {@code pos} goes ahead: always at or
     * above vanilla speed, otherwise with probability equal to the growth
     * multiplier - what a normal tick survives in {@link CropGrowHandlers#onPre}.
     */
    public static boolean allowsHatGrowth(ServerLevel level, BlockPos pos) {
        if (CropGrowHandlers.isDisabled()) {
            return true;
        }
        try {
            GrowthGovernor.GrowthReading reading = GrowthGovernor.read(level, pos, level.getBlockState(pos));
            return reading == null || reading.total() >= 1.0 || level.getRandom().nextDouble() < reading.total();
        } catch (RuntimeException ex) {
            CropGrowHandlers.fail("Overweight Farming straw hat", ex);
            return true;
        }
    }

    static boolean thriving(double total, double min) {
        return total >= min;
    }
}
