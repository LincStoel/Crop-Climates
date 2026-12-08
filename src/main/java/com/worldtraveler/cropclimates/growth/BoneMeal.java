package com.worldtraveler.cropclimates.growth;

import com.worldtraveler.cropclimates.CropClimatesConfig;
import com.worldtraveler.cropclimates.climate.ClimateBand;
import com.worldtraveler.cropclimates.climate.ClimateBands;
import com.worldtraveler.cropclimates.climate.ClimateSampler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.entity.player.BonemealEvent;

/**
 * Bone meal on a plant growing slower than vanilla works only as often as the
 * plant's growth multiplier; the rest of the time it is used up for nothing.
 * Otherwise a stack of it would grow anything anywhere. Covers everything
 * that goes through vanilla's {@code BoneMealItem.applyBonemeal}: players,
 * dispensers, farmers and most mods' machines.
 */
public final class BoneMeal {

    private BoneMeal() {
    }

    public static void onBonemeal(BonemealEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !event.isValidBonemealTarget()
                || CropGrowHandlers.isDisabled() || !CropClimatesConfig.BONEMEAL_FOLLOWS_CLIMATE.get()) {
            return;
        }
        BlockPos pos = GrowthGovernor.growingEnd(level, event.getPos());
        BlockState state = level.getBlockState(pos);
        ClimateBand band = ClimateBands.bandFor(state.getBlock());
        if (band == null) {
            return;
        }
        try {
            GrowthGovernor.GrowthReading reading = ClimateSampler.unbudgeted(() -> GrowthGovernor.read(level, pos, state));
            if (reading == null || level.getRandom().nextDouble() < reading.total()) {
                return;
            }
            event.getStack().shrink(1);
            // For a player, not "successful": that would sparkle green as if it had
            // worked. Automation takes failure to mean nothing was used and tries
            // again at once (a farmer villager every tick), so it is told it worked.
            event.setSuccessful(event.getPlayer() == null || event.getPlayer().isFakePlayer());
            Regression.Cause cause = Regression.offBand(band, reading);
            ParticleOptions particle = cause == null ? ParticleTypes.SMOKE : cause.particle();
            level.sendParticles(particle, pos.getX() + 0.5, pos.getY() + 0.6, pos.getZ() + 0.5, 8, 0.3, 0.25, 0.3, 0.0);
        } catch (RuntimeException ex) {
            CropGrowHandlers.fail("BonemealEvent", ex);
        }
    }
}
