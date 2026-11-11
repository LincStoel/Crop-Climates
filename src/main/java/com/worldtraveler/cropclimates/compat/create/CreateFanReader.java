package com.worldtraveler.cropclimates.compat.create;

import com.simibubi.create.content.kinetics.fan.AirCurrent;
import com.simibubi.create.content.kinetics.fan.IAirCurrentSource;
import com.simibubi.create.content.kinetics.fan.processing.AllFanProcessingTypes;
import com.simibubi.create.content.kinetics.fan.processing.FanProcessingType;
import com.worldtraveler.cropclimates.CropClimatesConfig;
import com.worldtraveler.cropclimates.climate.EnclosureHumidity;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.entity.BlockEntity;

import javax.annotation.Nullable;
import java.util.function.LongPredicate;

/**
 * The only class that names Create's own types - only reached through
 * {@link CreateFans} once Create is loaded.
 *
 * <p>A fan's air current always runs out of its front face, whether it pushes
 * or pulls, and stops at the first solid block - so it can only reach a
 * room's interior from inside the room or from the room's wall. Create splits
 * it into segments by the catalyst each passes (water, lava, fire), and
 * {@link AirCurrent#getTypeAt} answers which one a given cell is in for
 * either flow direction, so the fan counts when the processed air itself
 * crosses the room.
 */
final class CreateFanReader {

    private CreateFanReader() {
    }

    static boolean isFan(@Nullable BlockEntity blockEntity) {
        return blockEntity instanceof IAirCurrentSource;
    }

    static double weight(@Nullable BlockEntity blockEntity, BlockPos pos, LongPredicate interior) {
        if (!(blockEntity instanceof IAirCurrentSource source) || source.isSourceRemoved()) {
            return 0.0;
        }
        float speed = source.getSpeed();
        AirCurrent current = source.getAirCurrent();
        if (speed == 0.0F || current == null || current.direction == null) {
            return 0.0;
        }
        FanProcessingType type = typeBlownIn(current, pos, interior);
        if (type == AllFanProcessingTypes.SPLASHING) {
            return EnclosureHumidity.fanWeight(speed, CropClimatesConfig.CREATE_SPLASHING_FAN_WEIGHT.get());
        }
        if (type == AllFanProcessingTypes.BLASTING) {
            return EnclosureHumidity.fanWeight(speed, -CropClimatesConfig.CREATE_BLASTING_FAN_WEIGHT.get());
        }
        if (type == AllFanProcessingTypes.SMOKING) {
            return EnclosureHumidity.fanWeight(speed, -CropClimatesConfig.CREATE_SMOKING_FAN_WEIGHT.get());
        }
        return 0.0;
    }

    /** The first splashing, blasting or smoking air the current carries through an interior cell, or null. */
    @Nullable
    private static FanProcessingType typeBlownIn(AirCurrent current, BlockPos pos, LongPredicate interior) {
        int reach = Mth.floor(current.maxDistance);
        BlockPos.MutableBlockPos cell = new BlockPos.MutableBlockPos();
        for (int offset = 1; offset <= reach; offset++) {
            cell.set(pos).move(current.direction, offset);
            if (!interior.test(cell.asLong())) {
                continue;
            }
            FanProcessingType type = current.getTypeAt(offset);
            if (type == AllFanProcessingTypes.SPLASHING || type == AllFanProcessingTypes.BLASTING
                    || type == AllFanProcessingTypes.SMOKING) {
                return type;
            }
        }
        return null;
    }
}
