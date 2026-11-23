package com.worldtraveler.cropclimates.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.worldtraveler.cropclimates.compat.overweight.OverweightGate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BeetrootBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Overweight Farming 2.2.0's straw hat ({@code TickEvents.onLivingUpdate})
 * grows crops around its wearer by calling these four directly, so no growth
 * event fires. Each step goes ahead only as often as the climate lets a
 * normal growth tick through ({@link OverweightGate#allowsHatGrowth}).
 * Nether wart and stems grow by {@code setBlock}, which the method calls for
 * nothing else.
 */
@Pseudo
@Mixin(targets = "net.orcinus.overweightfarming.events.TickEvents", remap = false)
public abstract class StrawHatMixin {

    @WrapOperation(method = "onLivingUpdate", remap = false, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/CropBlock;growCrops(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V"))
    private static void cropClimates$gateCrop(CropBlock crop, Level level, BlockPos pos, BlockState state,
                                              Operation<Void> original) {
        if (!(level instanceof ServerLevel server) || OverweightGate.allowsHatGrowth(server, pos)) {
            original.call(crop, level, pos, state);
        }
    }

    @WrapOperation(method = "onLivingUpdate", remap = false, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/BeetrootBlock;growCrops(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V"))
    private static void cropClimates$gateBeetroot(BeetrootBlock crop, Level level, BlockPos pos, BlockState state,
                                                  Operation<Void> original) {
        if (!(level instanceof ServerLevel server) || OverweightGate.allowsHatGrowth(server, pos)) {
            original.call(crop, level, pos, state);
        }
    }

    @WrapOperation(method = "onLivingUpdate", remap = false, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"))
    private static boolean cropClimates$gateStem(ServerLevel level, BlockPos pos, BlockState state, int flags,
                                                 Operation<Boolean> original) {
        return OverweightGate.allowsHatGrowth(level, pos) && original.call(level, pos, state, flags);
    }

    @WrapOperation(method = "onLivingUpdate", remap = false, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"))
    private static boolean cropClimates$gateWart(Level level, BlockPos pos, BlockState state, int flags,
                                                 Operation<Boolean> original) {
        if (level instanceof ServerLevel server && !OverweightGate.allowsHatGrowth(server, pos)) {
            return false;
        }
        return original.call(level, pos, state, flags);
    }
}
