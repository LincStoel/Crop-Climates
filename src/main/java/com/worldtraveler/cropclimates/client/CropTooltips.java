package com.worldtraveler.cropclimates.client;

import com.worldtraveler.cropclimates.CropClimates;
import com.worldtraveler.cropclimates.CropClimatesTags;
import com.worldtraveler.cropclimates.climate.TemperatureUnits;
import com.worldtraveler.cropclimates.net.ClimateSyncPayload;
import com.worldtraveler.cropclimates.net.SyncedBands;
import com.worldtraveler.cropclimates.net.VerdictPayloads;
import com.worldtraveler.cropclimates.report.ClimateReport;
import com.worldtraveler.cropclimates.report.Verdict;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Alt-gated "growing conditions" tooltip, fed by {@link ClimateSyncPayload}
 * for the bands and by {@link VerdictPayloads} for the "Here right now: would
 * thrive" lines. Blocks and buckets that change a greenhouse's humidity say so too.
 * Verdicts are cached per item for {@link #VERDICT_TTL_MS} and requests
 * are capped at {@link #MAX_REQUESTS_PER_SECOND}, so hovering around an
 * inventory costs a handful of tiny packets at most.
 *
 * <p>{@code @EventBusSubscriber(value = Dist.CLIENT)} is what wires
 * {@link #onItemTooltip} up, and keeps this class off dedicated servers.
 */
@EventBusSubscriber(modid = CropClimates.MOD_ID, value = Dist.CLIENT)
public final class CropTooltips {

    private static final long VERDICT_TTL_MS = 2000;
    private static final int MAX_REQUESTS_PER_SECOND = 4;
    private static final int PROBLEM = 0xFF8282;

    private record CachedVerdict(VerdictPayloads.Response response, long at) {
    }

    private static volatile Map<Item, ClimateSyncPayload.TipBand> BANDS = Map.of();
    private static final Map<Item, CachedVerdict> VERDICTS = new ConcurrentHashMap<>();
    private static final Map<Item, Long> PENDING = new ConcurrentHashMap<>();
    private static long windowStart;
    private static int windowCount;

    private CropTooltips() {
    }

    public static void handleSync(ClimateSyncPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            Map<Item, ClimateSyncPayload.TipBand> resolved = new HashMap<>();
            for (Map.Entry<ResourceLocation, ClimateSyncPayload.TipBand> entry : payload.bands().entrySet()) {
                BuiltInRegistries.ITEM.getOptional(entry.getKey()).ifPresent(item -> resolved.put(item, entry.getValue()));
            }
            BANDS = Map.copyOf(resolved);
            Set<Block> blocks = new HashSet<>();
            for (ResourceLocation id : payload.blocks()) {
                BuiltInRegistries.BLOCK.getOptional(id).ifPresent(blocks::add);
            }
            SyncedBands.set(blocks);
            VERDICTS.clear();
        });
    }

    public static void handleVerdict(VerdictPayloads.Response response, IPayloadContext context) {
        context.enqueueWork(() -> BuiltInRegistries.ITEM.getOptional(response.item()).ifPresent(item -> {
            PENDING.remove(item);
            VERDICTS.put(item, new CachedVerdict(response, System.currentTimeMillis()));
        }));
    }

    private static MutableComponent tip(String path, Object... args) {
        return Component.translatable("tooltip." + CropClimates.MOD_ID + "." + path, args);
    }

    @SubscribeEvent
    public static void onItemTooltip(ItemTooltipEvent event) {
        Item item = event.getItemStack().getItem();
        ClimateSyncPayload.TipBand band = BANDS.get(item);
        if (band == null) {
            String effect = greenhouseEffect(item);
            if (effect != null && Screen.hasAltDown()) {
                event.getToolTip().add(tip("greenhouse." + effect).withStyle(ChatFormatting.GRAY));
            } else if (effect != null) {
                addHoldAlt(event.getToolTip(), "hold_alt_greenhouse");
            }
            return;
        }

        if (!Screen.hasAltDown()) {
            addHoldAlt(event.getToolTip(), "hold_alt");
            return;
        }

        var units = TemperatureUnits.forClient();
        event.getToolTip().add(tip("conditions").withStyle(ChatFormatting.GREEN));
        event.getToolTip().add(tip("temp", Component.literal(TemperatureUnits.formatRange(band.tempLo(), band.tempHi(), units))
                .withStyle(ChatFormatting.WHITE)).withStyle(ChatFormatting.GRAY));
        event.getToolTip().add(tip("humidity", Component.literal(
                Math.round(band.moistLo() * 100) + "–" + Math.round(band.moistHi() * 100) + "%")
                .withStyle(ChatFormatting.WHITE)).withStyle(ChatFormatting.GRAY));
        event.getToolTip().add(tip("sunlight", tip(band.nether() ? "sunlight.avoids" : "sunlight.wants")
                .withStyle(ChatFormatting.WHITE)).withStyle(ChatFormatting.GRAY));
        if (band.tree()) {
            event.getToolTip().add(tip("tree").withStyle(ChatFormatting.GRAY));
        }
        if (band.aquatic()) {
            event.getToolTip().add(tip("aquatic").withStyle(ChatFormatting.GRAY));
        }
        addHere(event.getToolTip(), item, band);
    }

    /** What an item does to a greenhouse's humidity when placed in one, or {@code null}. */
    @Nullable
    private static String greenhouseEffect(Item item) {
        if (item instanceof BucketItem bucket) {
            return bucket.content.is(FluidTags.WATER) ? "water" : bucket.content.is(FluidTags.LAVA) ? "lava" : null;
        }
        if (!(item instanceof BlockItem blockItem)) {
            return null;
        }
        BlockState state = blockItem.getBlock().defaultBlockState();
        return state.is(CropClimatesTags.HUMIDIFIER) ? "humidifier" : state.is(CropClimatesTags.DESICCANT) ? "desiccant" : null;
    }

    private static void addHoldAlt(List<Component> lines, String path) {
        lines.add(tip(path, Component.literal("Alt").withStyle(ChatFormatting.YELLOW)).withStyle(ChatFormatting.GRAY));
    }

    /** "Here right now: would struggle", what is wrong, and where the reading is from. */
    private static void addHere(List<Component> lines, Item item, ClimateSyncPayload.TipBand band) {
        long now = System.currentTimeMillis();
        CachedVerdict cached = VERDICTS.get(item);
        if (cached == null || now - cached.at() > VERDICT_TTL_MS) {
            request(item, now);
        }
        if (cached == null) {
            lines.add(tip("here_checking").withStyle(ChatFormatting.GRAY));
            return;
        }
        VerdictPayloads.Response r = cached.response();
        if (r.verdict() == VerdictPayloads.UNKNOWN) {
            lines.add(tip("here_unknown").withStyle(ChatFormatting.GRAY));
            return;
        }
        lines.add(tip("here", Verdict.styled(r.verdict(), r.label())).withStyle(ChatFormatting.GRAY));

        VerdictPayloads.Where[] places = VerdictPayloads.Where.values();
        VerdictPayloads.Where where = places[Math.floorMod(r.where(), places.length)];
        var units = TemperatureUnits.forClient();
        boolean cold = r.tempF() < band.tempLo();
        if (cold || r.tempF() > band.tempHi()) {
            lines.add(problem(cold ? "too_cold" : "too_hot", TemperatureUnits.format(r.tempF(), band.tempLo(), band.tempHi(), units)));
        }
        if (where != VerdictPayloads.Where.UNDERWATER) {
            boolean dry = r.humidity() < (float) band.moistLo();
            if (dry || r.humidity() > (float) band.moistHi()) {
                lines.add(problem(dry ? "too_dry" : "too_humid", ClimateReport.nearEdge(
                        r.humidity() * 100, band.moistLo() * 100, band.moistHi() * 100) + "%"));
            }
            if (r.sky() == band.nether()) {
                lines.add(problem(band.nether() ? "too_sunny" : "no_sun"));
            }
        }
        lines.add(tip("where." + where.name().toLowerCase(Locale.ROOT), Math.round(r.humidity() * 100) + "%")
                .withStyle(where == VerdictPayloads.Where.GREENHOUSE ? ChatFormatting.GREEN : ChatFormatting.GRAY));
    }

    private static Component problem(String path, Object... args) {
        return tip("problem." + path, args).withColor(PROBLEM);
    }

    private static void request(Item item, long now) {
        if (Minecraft.getInstance().getConnection() == null) {
            return;
        }
        Long pendingSince = PENDING.get(item);
        if (pendingSince != null && now - pendingSince < VERDICT_TTL_MS) {
            return;
        }
        if (now - windowStart >= 1000) {
            windowStart = now;
            windowCount = 0;
        }
        if (windowCount >= MAX_REQUESTS_PER_SECOND) {
            return;
        }
        windowCount++;
        PENDING.put(item, now);
        PacketDistributor.sendToServer(new VerdictPayloads.Request(BuiltInRegistries.ITEM.getKey(item)));
    }
}
