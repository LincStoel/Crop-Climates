package com.worldtraveler.cropclimates.net;

import com.worldtraveler.cropclimates.CropClimates;
import com.worldtraveler.cropclimates.advancement.CropAdvancements;
import com.worldtraveler.cropclimates.climate.ClimateSampler;
import com.worldtraveler.cropclimates.climate.TemperatureUnits;
import com.worldtraveler.cropclimates.entity.HygrometerEntity;
import com.worldtraveler.cropclimates.report.Panel;
import com.worldtraveler.cropclimates.report.Panels;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * The Soil Tester's panel: the client says what its player is looking at, the
 * server checks they hold a Soil Tester and can reach it, and answers with
 * the {@link Panel} to draw. The client refreshes about once a second.
 */
public final class PanelPayloads {

    private static final double REACH_SLACK = 1.0;
    private static final RateLimit RATE = new RateLimit(8);

    private PanelPayloads() {
    }

    /** What is being looked at: a face of a block or, with {@code entity >= 0}, an entity. */
    public record Target(BlockPos pos, Direction face, int entity) {
        static final StreamCodec<ByteBuf, Target> STREAM_CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, Target::pos,
                Direction.STREAM_CODEC, Target::face,
                ByteBufCodecs.VAR_INT, Target::entity,
                Target::new);

        public static Target block(BlockPos pos, Direction face) {
            return new Target(pos.immutable(), face, -1);
        }

        public static Target entity(int id) {
            return new Target(BlockPos.ZERO, Direction.UP, id);
        }
    }

    public record Request(Target target) implements CustomPacketPayload {
        public static final Type<Request> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(CropClimates.MOD_ID, "panel_request"));
        public static final StreamCodec<ByteBuf, Request> STREAM_CODEC = Target.STREAM_CODEC.map(Request::new, Request::target);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record Response(Target target, Panel panel) implements CustomPacketPayload {
        public static final Type<Response> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(CropClimates.MOD_ID, "panel_response"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Response> STREAM_CODEC = StreamCodec.composite(
                Target.STREAM_CODEC, Response::target,
                Panel.STREAM_CODEC, Response::panel,
                Response::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void handleRequest(Request request, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player) || !RATE.allow(player)
                    || !player.isHolding(CropClimates.SOIL_TESTER.get())) {
                return;
            }
            Target target = request.target();
            Panel panel = ClimateSampler.unbudgeted(() -> panelFor(player, target));
            if (panel != null) {
                PacketDistributor.sendToPlayer(player, new Response(target, panel));
            }
        });
    }

    @Nullable
    private static Panel panelFor(ServerPlayer player, Target target) {
        if (target.entity() >= 0) {
            return player.level().getEntity(target.entity()) instanceof HygrometerEntity hygrometer
                    && player.canInteractWithEntity(hygrometer, REACH_SLACK)
                    ? hygrometer.panel(TemperatureUnits.forPlayer(player)) : null;
        }
        if (!player.canInteractWithBlock(target.pos(), REACH_SLACK)
                || !player.level().isLoaded(target.pos())) {
            return null;
        }
        Panels.Reading reading = Panels.soil(player.level(), target.pos(), target.face(), TemperatureUnits.forPlayer(player));
        if (reading.crop()) {
            CropAdvancements.award(player, CropAdvancements.SOILED_IT);
        }
        return reading.panel();
    }

    public static void forget(UUID player) {
        RATE.forget(player);
    }
}
