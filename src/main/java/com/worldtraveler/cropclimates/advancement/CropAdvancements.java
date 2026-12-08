package com.worldtraveler.cropclimates.advancement;

import com.mojang.logging.LogUtils;
import com.worldtraveler.cropclimates.CropClimates;
import com.worldtraveler.cropclimates.CropClimatesConfig;
import com.worldtraveler.cropclimates.climate.ClimateBand;
import com.worldtraveler.cropclimates.climate.ClimateBands;
import com.worldtraveler.cropclimates.climate.ClimateSampler;
import com.worldtraveler.cropclimates.greenhouse.Room;
import com.worldtraveler.cropclimates.growth.CropGrowHandlers;
import com.worldtraveler.cropclimates.growth.GrowthGovernor;
import com.worldtraveler.cropclimates.report.Verdict;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.slf4j.Logger;

import javax.annotation.Nullable;

/**
 * The mod's advancements, in the Husbandry tab. Each has one
 * {@code minecraft:impossible} criterion and is granted from code where its
 * moment happens: {@link #GREENHOUSE} in the greenhouse registry,
 * {@link #NAMED} by the hygrometer,
 * {@link #SOILED_IT} and {@link #INVASIVE} by the Soil Tester,
 * {@link #THRIVING}, {@link #DESPERATE} and {@link #HOTHOUSE} here, when a
 * player plants, and {@link #CLIMATE_CONTROL} here, for a player in or reading
 * a greenhouse.
 */
public final class CropAdvancements {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** "Hygrometer? I hardly know her!" - a hygrometer a player hung sealed a new greenhouse. */
    public static final ResourceLocation GREENHOUSE = id("greenhouse");
    /** "Soiled it!" - the Soil Tester's panel showed a crop's reading. */
    public static final ResourceLocation SOILED_IT = id("soiled_it");
    /** "Thriving!" - planted where its verdict is thriving or healthy growth. */
    public static final ResourceLocation THRIVING = id("thriving");
    /** "Desperate conditions" - planted where its verdict is barely alive or effectively dead. */
    public static final ResourceLocation DESPERATE = id("desperate_conditions");
    /** "Invasive!" - the Soil Tester used on a player or mob. */
    public static final ResourceLocation INVASIVE = id("invasive");

    /** "Climate control" - a greenhouse's humidity is far from its biome's. */
    public static final ResourceLocation CLIMATE_CONTROL = id("climate_control");
    /** "Hothouse flower" - planted in a greenhouse whose humidity makes it thrive where outdoors it barely would live. */
    public static final ResourceLocation HOTHOUSE = id("hothouse_flower");

    /** "Call me by your name" - a name tag used on a hygrometer. */
    public static final ResourceLocation NAMED = id("call_me_by_your_name");

    /** How far from the biome's humidity (0-1) a greenhouse must be for {@link #CLIMATE_CONTROL}. */
    private static final double CLIMATE_CONTROL_SHIFT = 0.20;

    private CropAdvancements() {
    }

    /** Grants an advancement's remaining criteria; missing ones (a datapack removed it) are skipped. */
    public static void award(ServerPlayer player, ResourceLocation id) {
        AdvancementHolder advancement = player.server.getAdvancements().get(id);
        if (advancement == null) {
            return;
        }
        AdvancementProgress progress = player.getAdvancements().getOrStartProgress(advancement);
        if (progress.isDone()) {
            return;
        }
        for (String criterion : progress.getRemainingCriteria()) {
            player.getAdvancements().award(advancement, criterion);
        }
    }

    /**
     * Thriving and Desperate conditions: a crop or sapling a player plants is
     * judged once, as it is placed, by the verdict tier of the same growth
     * multiplier its random ticks will use, so both follow the configured tiers.
     */
    public static void onPlace(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        BlockState state = event.getPlacedBlock();
        if (ClimateBands.bandFor(state.getBlock()) == null || CropGrowHandlers.isDisabled()) {
            return;
        }
        try {
            BlockPos pos = event.getPos();
            GrowthGovernor.GrowthReading reading = ClimateSampler.unbudgeted(() -> GrowthGovernor.read(level, pos, state));
            if (reading == null) {
                return;
            }
            switch (Verdict.of(reading.total(), CropClimatesConfig.GROWTH_MAX.get())) {
                case THRIVING, BETTER -> {
                    award(player, THRIVING);
                    if (barelyLivesOutside(state, reading.conditions())) {
                        award(player, HOTHOUSE);
                    }
                }
                case BARELY_ALIVE, DEAD -> award(player, DESPERATE);
                default -> {
                }
            }
        } catch (RuntimeException ex) {
            // An advancement is never worth breaking a placement over.
            LOGGER.debug("crop_climates: planting advancement check failed", ex);
        }
    }

    /** Whether a plant in a greenhouse would be barely alive at best in the open air's humidity, all else equal. */
    private static boolean barelyLivesOutside(BlockState state, GrowthGovernor.Conditions c) {
        ClimateBand band = ClimateBands.bandFor(state.getBlock());
        if (band == null || c.room() == null) {
            return false;
        }
        GrowthGovernor.Conditions outside = new GrowthGovernor.Conditions(c.tempF(), c.biomeMoisture(), c.biomeMoisture(),
                false, GrowthGovernor.HumidityWaiver.NONE, null, c.seesSky());
        double total = GrowthGovernor.score(band, outside, ClimateBands.isSapling(state.getBlock())).total();
        Verdict verdict = Verdict.of(total, CropClimatesConfig.GROWTH_MAX.get());
        return verdict == Verdict.BARELY_ALIVE || verdict == Verdict.DEAD;
    }

    private static boolean isClimateControlled(ServerLevel level, Room room) {
        return Math.abs(room.humidity(level) - room.baseHumidity(level)) >= CLIMATE_CONTROL_SHIFT - 1.0E-6;
    }

    /** Climate control, for a player reading this greenhouse's hygrometer. */
    public static void onGreenhouseRead(ServerPlayer player, @Nullable Room room) {
        if (room != null && isClimateControlled(player.serverLevel(), room)) {
            award(player, CLIMATE_CONTROL);
        }
    }

    /** Climate control, for everyone inside a greenhouse that was just scanned. */
    public static void onGreenhouseScanned(ServerLevel level, Room room) {
        if (level.players().isEmpty() || !isClimateControlled(level, room)) {
            return;
        }
        for (ServerPlayer player : level.players()) {
            if (!player.isSpectator() && room.containsCell(GrowthGovernor.standingCell(player).asLong())) {
                award(player, CLIMATE_CONTROL);
            }
        }
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(CropClimates.MOD_ID, path);
    }
}
