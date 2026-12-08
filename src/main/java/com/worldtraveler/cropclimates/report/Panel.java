package com.worldtraveler.cropclimates.report;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

import java.util.List;
import java.util.Optional;

/**
 * What the Soil Tester's on-screen panel shows, built on the server (which has
 * the bands, greenhouses and config) and only drawn by the client.
 */
public record Panel(Theme theme, Component title, Component subtitle, List<Row> rows, Optional<Strip> strip) {

    public enum Theme {
        SOIL_TESTER, HYGROMETER;

        private static final Theme[] VALUES = values();
        static final StreamCodec<ByteBuf, Theme> STREAM_CODEC =
                ByteBufCodecs.VAR_INT.map(i -> VALUES[Math.floorMod(i, VALUES.length)], Theme::ordinal);
    }

    /** The symbol at the right end of a row. */
    public enum Mark {
        NONE, OK, BAD;

        private static final Mark[] VALUES = values();
        static final StreamCodec<ByteBuf, Mark> STREAM_CODEC =
                ByteBufCodecs.VAR_INT.map(i -> VALUES[Math.floorMod(i, VALUES.length)], Mark::ordinal);

        public static Mark of(boolean ok) {
            return ok ? OK : BAD;
        }
    }

    /** One line: a label, its value, and optionally what is wanted and whether the value meets it. */
    public record Row(Component label, Component value, Component wants, Mark mark) {
        static final StreamCodec<RegistryFriendlyByteBuf, Row> STREAM_CODEC = StreamCodec.composite(
                ComponentSerialization.TRUSTED_STREAM_CODEC, Row::label,
                ComponentSerialization.TRUSTED_STREAM_CODEC, Row::value,
                ComponentSerialization.TRUSTED_STREAM_CODEC, Row::wants,
                Mark.STREAM_CODEC, Row::mark,
                Row::new);

        public static Row of(Component label, Component value) {
            return new Row(label, value, CommonComponents.EMPTY, Mark.NONE);
        }

        /** A line with nothing but text. */
        public static Row note(Component text) {
            return of(text, CommonComponents.EMPTY);
        }
    }

    /**
     * The dark strip along the bottom: two texts over a bar.
     *
     * @param color bar colour, RGB
     * @param fill  how full the bar is, 0-1
     * @param tick  where to draw a marker on the bar, 0-1; negative for none
     */
    public record Strip(Component left, Component right, int color, float fill, float tick) {
        static final StreamCodec<RegistryFriendlyByteBuf, Strip> STREAM_CODEC = StreamCodec.composite(
                ComponentSerialization.TRUSTED_STREAM_CODEC, Strip::left,
                ComponentSerialization.TRUSTED_STREAM_CODEC, Strip::right,
                ByteBufCodecs.INT, Strip::color,
                ByteBufCodecs.FLOAT, Strip::fill,
                ByteBufCodecs.FLOAT, Strip::tick,
                Strip::new);
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, Panel> STREAM_CODEC = StreamCodec.composite(
            Theme.STREAM_CODEC, Panel::theme,
            ComponentSerialization.TRUSTED_STREAM_CODEC, Panel::title,
            ComponentSerialization.TRUSTED_STREAM_CODEC, Panel::subtitle,
            Row.STREAM_CODEC.apply(ByteBufCodecs.list()), Panel::rows,
            Strip.STREAM_CODEC.apply(ByteBufCodecs::optional), Panel::strip,
            Panel::new);
}
