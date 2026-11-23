package com.worldtraveler.cropclimates.mixin.compat;

import com.worldtraveler.cropclimates.compat.overweight.OverweightGate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Overweight Farming 2.2.0's single entry point for turning a crop into a
 * giant - both its growth-event roll and its straw hat call it. Giants only
 * form where {@link OverweightGate#allowsGiant} says the crop is thriving.
 */
@Pseudo
@Mixin(targets = "net.orcinus.overweightfarming.util.OverweightGrowthManager", remap = false)
public abstract class OverweightGrowthManagerMixin {

    @Inject(method = "growOverweightCrops", at = @At("HEAD"), cancellable = true, remap = false)
    private void cropClimates$gateGiant(ServerLevel level, BlockPos pos, BlockState state, RandomSource random,
                                        CallbackInfo ci) {
        if (!OverweightGate.allowsGiant(level, pos, state)) {
            ci.cancel();
        }
    }
}
