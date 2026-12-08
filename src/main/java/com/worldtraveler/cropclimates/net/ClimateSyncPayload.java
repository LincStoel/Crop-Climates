package com.worldtraveler.cropclimates.net;

import com.worldtraveler.cropclimates.CropClimates;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Server -> client band table, sent on {@code OnDatapackSyncEvent} (login and
 * {@code /reload}), so the client never reads datapacks itself. Correct on
 * dedicated servers and for packs that override the data.
 *
 * @param bands  tooltip bands by item
 * @param blocks every block with a band, so Jade only asks about those
 */
public record ClimateSyncPayload(Map<ResourceLocation, TipBand> bands, Set<ResourceLocation> blocks)
        implements CustomPacketPayload {

    /** Everything {@code CropTooltips} needs: the bands plus the tree, aquatic and nether flags. */
    public record TipBand(double tempLo, double tempHi, double moistLo, double moistHi,
                          boolean tree, boolean aquatic, boolean nether) {
        // By hand: StreamCodec.composite tops out at six fields.
        public static final StreamCodec<ByteBuf, TipBand> STREAM_CODEC = StreamCodec.of(
                (buf, band) -> {
                    buf.writeDouble(band.tempLo);
                    buf.writeDouble(band.tempHi);
                    buf.writeDouble(band.moistLo);
                    buf.writeDouble(band.moistHi);
                    buf.writeBoolean(band.tree);
                    buf.writeBoolean(band.aquatic);
                    buf.writeBoolean(band.nether);
                },
                buf -> new TipBand(buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(),
                        buf.readBoolean(), buf.readBoolean(), buf.readBoolean()));
    }

    public static final Type<ClimateSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(CropClimates.MOD_ID, "climate_sync"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ClimateSyncPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.map(HashMap::new, ResourceLocation.STREAM_CODEC, TipBand.STREAM_CODEC),
            ClimateSyncPayload::bands,
            ByteBufCodecs.collection(HashSet::new, ResourceLocation.STREAM_CODEC),
            ClimateSyncPayload::blocks,
            ClimateSyncPayload::new
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
