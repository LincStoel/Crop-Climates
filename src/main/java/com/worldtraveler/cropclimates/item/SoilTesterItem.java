package com.worldtraveler.cropclimates.item;

import com.worldtraveler.cropclimates.advancement.CropAdvancements;
import com.worldtraveler.cropclimates.climate.TemperatureUnits;
import com.worldtraveler.cropclimates.report.ClimateReport;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Held in either hand, shows the reading panel for whatever the player looks
 * at - see {@code client.PanelHud} and {@code net.PanelPayloads}. Using it
 * does nothing, except take a mob's temperature.
 */
public class SoilTesterItem extends Item {

    private static final int COOLDOWN_TICKS = 20;

    public SoilTesterItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(ClimateReport.key("soil_tester.tooltip").withStyle(ChatFormatting.GRAY));
    }

    @Override
    public InteractionResult interactLivingEntity(ItemStack stack, Player player, LivingEntity target, InteractionHand hand) {
        // Unlike useOn, vanilla does not check the cooldown before calling this.
        if (player.getCooldowns().isOnCooldown(this)) {
            return InteractionResult.PASS;
        }
        if (!player.level().isClientSide()) {
            player.getCooldowns().addCooldown(this, COOLDOWN_TICKS);
            MutableComponent plain = target.getName().copy().withStyle(ChatFormatting.WHITE);
            // "The Cow", but a player or a named cow goes by its own name.
            Component name = target instanceof Player || target.hasCustomName() ? plain
                    : ClimateReport.key("entity_the", plain);
            if (target instanceof Player || target instanceof Enemy) {
                player.displayClientMessage(ClimateReport.key("entity_refused", name).withStyle(ChatFormatting.GOLD), false);
            } else {
                double tempF = 97.0 + ThreadLocalRandom.current().nextDouble() * 2.0;
                player.displayClientMessage(ClimateReport.key("entity_temperature", name,
                        ClimateReport.value(TemperatureUnits.formatPrecise(tempF, TemperatureUnits.forPlayer(player))))
                        .withStyle(ChatFormatting.GOLD), false);
            }
            if (player instanceof ServerPlayer serverPlayer && (target instanceof Player || target instanceof Mob)) {
                CropAdvancements.award(serverPlayer, CropAdvancements.INVASIVE);
            }
        }
        return InteractionResult.SUCCESS;
    }
}
