package com.worldtraveler.cropclimates.net;

import com.worldtraveler.cropclimates.CropClimates;
import com.worldtraveler.cropclimates.CropClimatesConfig;
import com.worldtraveler.cropclimates.climate.ClimateBand;
import com.worldtraveler.cropclimates.climate.ClimateBands;
import com.worldtraveler.cropclimates.growth.GrowthGovernor;
import com.worldtraveler.cropclimates.report.Verdict;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.UUID;

/**
 * The Alt tooltip's "Here: would thrive" line. The client asks about one item;
 * the server scores that item's band at the player's feet through the same
 * {@link GrowthGovernor} path crops use - cached temperature, greenhouse
 * lookup - and answers with the verdict tier and its configured wording, plus where the humidity came
 * from ({@link Where}) and the readings behind it, so the player can see a greenhouse is
 * being counted. The client throttles and caches; the server additionally
 * caps each player's request rate.
 */
public final class VerdictPayloads {

    /** Verdict id meaning "no answer right now" (no band, temperature unavailable, throttled). */
    public static final int UNKNOWN = -1;

    /** Where the humidity behind a verdict came from. */
    public enum Where { OUTDOOR, RAINING, GREENHOUSE, UNDERWATER }

    private static final RateLimit RATE = new RateLimit(8);

    private VerdictPayloads() {
    }

    public record Request(ResourceLocation item) implements CustomPacketPayload {
        public static final Type<Request> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(CropClimates.MOD_ID, "verdict_request"));
        public static final StreamCodec<ByteBuf, Request> STREAM_CODEC =
                ResourceLocation.STREAM_CODEC.map(Request::new, Request::item);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * @param where    a {@link Where} ordinal (meaningless when {@code verdict} is {@link #UNKNOWN})
     * @param humidity the humidity the band was scored against, 0-1
     * @param tempF    the temperature it was scored against
     * @param sky      whether it could see the sky
     * @param label    the verdict's configured tooltip phrase ("would thrive"); empty when {@code verdict} is {@link #UNKNOWN}
     */
    public record Response(ResourceLocation item, int verdict, int where, float humidity, float tempF, boolean sky, String label)
            implements CustomPacketPayload {
        public static final Type<Response> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(CropClimates.MOD_ID, "verdict_response"));
        public static final StreamCodec<ByteBuf, Response> STREAM_CODEC = StreamCodec.of(
                (buf, r) -> {
                    ResourceLocation.STREAM_CODEC.encode(buf, r.item);
                    ByteBufCodecs.VAR_INT.encode(buf, r.verdict);
                    ByteBufCodecs.VAR_INT.encode(buf, r.where);
                    buf.writeFloat(r.humidity);
                    buf.writeFloat(r.tempF);
                    buf.writeBoolean(r.sky);
                    ByteBufCodecs.STRING_UTF8.encode(buf, r.label);
                },
                buf -> new Response(ResourceLocation.STREAM_CODEC.decode(buf), ByteBufCodecs.VAR_INT.decode(buf),
                        ByteBufCodecs.VAR_INT.decode(buf), buf.readFloat(), buf.readFloat(), buf.readBoolean(),
                        ByteBufCodecs.STRING_UTF8.decode(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void handleRequest(Request request, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player) || !RATE.allow(player)) {
                return;
            }
            PacketDistributor.sendToPlayer(player, verdictFor(player, request.item()));
        });
    }

    private static Response verdictFor(ServerPlayer player, ResourceLocation itemId) {
        Response unknown = new Response(itemId, UNKNOWN, 0, 0.0F, 0.0F, false, "");
        ClimateBand band = BuiltInRegistries.ITEM.getOptional(itemId).map(ClimateBands.itemBands()::get).orElse(null);
        if (band == null) {
            return unknown;
        }
        BlockPos pos = GrowthGovernor.standingCell(player);
        GrowthGovernor.Conditions conditions = GrowthGovernor.resolve(player.level(), pos, band);
        if (conditions == null) {
            return unknown;
        }
        boolean sapling = band.tree() && band.hook() == ClimateBand.Hook.RANDOM_TICK;
        double total = GrowthGovernor.score(band, conditions, sapling).total();
        Where where = switch (conditions.waiver()) {
            case SUBMERGED -> Where.UNDERWATER;
            case ENCLOSED -> Where.GREENHOUSE;
            case NONE -> conditions.raining() ? Where.RAINING : Where.OUTDOOR;
        };
        Verdict verdict = Verdict.of(total, CropClimatesConfig.GROWTH_MAX.get());
        return new Response(itemId, verdict.ordinal(), where.ordinal(), (float) conditions.humidity(),
                (float) conditions.tempF(), conditions.seesSky(), verdict.tooltipText());
    }

    public static void forget(UUID player) {
        RATE.forget(player);
    }
}
