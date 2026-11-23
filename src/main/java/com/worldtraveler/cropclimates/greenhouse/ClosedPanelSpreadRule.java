package com.worldtraveler.cropclimates.greenhouse;

import com.momosoftworks.coldsweat.api.spread_rule.SpreadContext;
import com.momosoftworks.coldsweat.api.spread_rule.SpreadRule;
import com.momosoftworks.coldsweat.util.world.WorldHelper;
import com.worldtraveler.cropclimates.CropClimatesTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * Cold Sweat spread rule for {@link CropClimatesTags#SEALS_WHEN_CLOSED}: a
 * closed panel stops hearth air outright, an open one gets Cold Sweat's
 * default shape test. Cold Sweat only counts a side as sealed when its shape
 * covers the whole face, and Macaw's Roofs' attic roof stops at 0.01 and 15
 * pixels, so without this a closed attic window lets air - and a greenhouse -
 * leak through. Applies to hearths as well, which keeps "holds hearth air"
 * and "is a greenhouse" the same test.
 */
final class ClosedPanelSpreadRule implements SpreadRule {

    @Override
    public boolean matches(BlockState state) {
        return state.is(CropClimatesTags.SEALS_WHEN_CLOSED);
    }

    @Override
    public boolean canSpreadTo(SpreadContext ctx) {
        BlockState state = ctx.fromState();
        if (state.getOptionalValue(BlockStateProperties.OPEN).orElse(false)) {
            return !WorldHelper.isSpreadBlocked(ctx.level(), state, ctx.fromPos(), ctx.fromDirection(), ctx.toDirection());
        }
        return false;
    }
}
