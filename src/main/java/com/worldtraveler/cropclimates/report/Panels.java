package com.worldtraveler.cropclimates.report;

import com.worldtraveler.cropclimates.CropClimatesConfig;
import com.worldtraveler.cropclimates.climate.ClimateBand;
import com.worldtraveler.cropclimates.climate.ClimateBands;
import com.worldtraveler.cropclimates.climate.ClimateSampler;
import com.worldtraveler.cropclimates.climate.HumiditySource;
import com.worldtraveler.cropclimates.climate.TemperatureUnits;
import com.worldtraveler.cropclimates.greenhouse.GreenhouseStatus;
import com.worldtraveler.cropclimates.greenhouse.Greenhouses;
import com.worldtraveler.cropclimates.greenhouse.Room;
import com.worldtraveler.cropclimates.growth.GrowthGovernor;
import com.worldtraveler.cropclimates.growth.Regression;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;

/** Builds the Soil Tester's on-screen panels from the same readings crops grow by. Server side. */
public final class Panels {

    /** A value outside what the plant wants, on the green panel. */
    private static final int BAD = 0xFF8282;
    /** On the orange panel: humidity raised, humidity lowered (or a failed room), and a sealed one. */
    private static final int WETTING = 0x82C8FF;
    private static final int DRYING = 0xFF968C;
    private static final int SEALED = 0x8CF08C;
    private static final int DEAD_BROWN = 0xC08A50;

    /** @param crop whether it is a governed plant's reading - what "Soiled it!" asks for */
    public record Reading(Panel panel, boolean crop) {
    }

    private Panels() {
    }

    private static MutableComponent key(String path, Object... args) {
        return ClimateReport.key("panel." + path, args);
    }

    /** The panel for looking at {@code face} of the block at {@code looked}. */
    public static Reading soil(Level level, BlockPos looked, Direction face, CropClimatesConfig.Units units) {
        BlockPos pos = GrowthGovernor.growingEnd(level, GrowthGovernor.readingCell(level, looked, face));
        BlockState state = level.getBlockState(pos);
        if (state.is(Blocks.DEAD_BUSH)) {
            boolean raining = HumiditySource.outdoor(level, pos).raining();
            return new Reading(new Panel(Panel.Theme.SOIL_TESTER, state.getBlock().getName(),
                    where(Greenhouses.roomAt(level, pos) != null, raining, level, pos), List.of(
                    Panel.Row.note(key("dead_bush.you", key("dead_bush.dead").withColor(DEAD_BROWN))),
                    Panel.Row.note(key("dead_bush.me"))), Optional.empty()), false);
        }
        ClimateBand band = ClimateBands.bandFor(state.getBlock());
        GrowthGovernor.GrowthReading reading = band == null ? null : GrowthGovernor.read(level, pos, state);
        return reading == null
                ? new Reading(local(level, pos, state, band != null, units), false)
                : new Reading(crop(level, pos, state, band, reading, units), true);
    }

    /**
     * The panel for looking at a hygrometer. {@code name} is what the player
     * named its greenhouse, if anything; {@code leak} is where its room is
     * open to the sky, if known.
     */
    public static Panel hygrometer(Level level, BlockPos pos, GreenhouseStatus status, @Nullable Room room,
                                   @Nullable Component name, @Nullable BlockPos leak, CropClimatesConfig.Units units) {
        boolean greenhouse = status == GreenhouseStatus.GREENHOUSE && room != null;
        List<Panel.Row> rows = new ArrayList<>();
        OptionalDouble tempF = ClimateSampler.temperatureF(level, pos);
        rows.add(Panel.Row.of(key("temp"), tempF.isPresent()
                ? Component.literal(TemperatureUnits.format(tempF.getAsDouble(), units)) : key("unknown")));

        if (greenhouse) {
            double base = room.baseHumidity(level);
            double humidity = room.humidity(level);
            rows.add(Panel.Row.of(key("base", Reports.biomeName(level, room.anchorPos())),
                    Component.literal(Math.round(base * 100) + "%")));
            for (Reports.Contribution source : Reports.contributions(level, room)) {
                rows.add(Panel.Row.of(source.label(), Component.literal(Reports.signedPct(source.shift()))
                        .withColor(source.shift() < 0 ? DRYING : WETTING)));
            }
            return new Panel(Panel.Theme.HYGROMETER, name != null ? name : key("greenhouse"),
                    key("sealed", room.size()).withColor(SEALED), rows,
                    Optional.of(humidity(humidity, Component.literal(Reports.signedPct(humidity - base)), (float) base)));
        }

        MutableComponent title = key("not_greenhouse");
        Component subtitle = switch (status) {
            case OUTDOOR -> key("open_sky").withColor(DRYING);
            case TOO_SMALL -> key("too_small", CropClimatesConfig.GREENHOUSE_MIN_VOLUME.get()).withColor(DRYING);
            case TOO_LARGE -> key("too_large", CropClimatesConfig.greenhouseMaxVolume()).withColor(DRYING);
            case DISABLED -> key("disabled");
            case SCANNING, GREENHOUSE -> {
                title = key("hygrometer");
                yield ClimateReport.key("hygrometer.scanning");
            }
        };
        if (leak != null) {
            rows.add(Panel.Row.of(key("leak"), Component.literal(leak.getX() + " " + leak.getY() + " " + leak.getZ()).withColor(DRYING)));
        }
        if (status == GreenhouseStatus.TOO_LARGE) {
            rows.add(Panel.Row.note(key("rescan_hint")));
        }
        HumiditySource.Outdoor outdoor = HumiditySource.outdoor(level, pos);
        return new Panel(Panel.Theme.HYGROMETER, title, subtitle, rows, Optional.of(
                humidity(outdoor.humidity(), key(outdoor.raining() ? "outdoors_raining" : "outdoors"), -1.0F)));
    }

    private static Panel.Strip humidity(double humidity, Component right, float tick) {
        return new Panel.Strip(key("humidity_now", Math.round(humidity * 100) + "%"), right, WETTING, (float) humidity, tick);
    }

    private static Panel crop(Level level, BlockPos pos, BlockState state, ClimateBand band,
                              GrowthGovernor.GrowthReading reading, CropClimatesConfig.Units units) {
        GrowthGovernor.Conditions c = reading.conditions();
        boolean submerged = reading.waiver() == GrowthGovernor.HumidityWaiver.SUBMERGED;
        List<Panel.Row> rows = new ArrayList<>();

        boolean tempOk = c.tempF() >= band.tempLo() && c.tempF() <= band.tempHi();
        rows.add(new Panel.Row(key("temp"),
                tint(Component.literal(TemperatureUnits.format(c.tempF(), band.tempLo(), band.tempHi(), units)), tempOk),
                key("wants", TemperatureUnits.formatRangeBare(band.tempLo(), band.tempHi(), units)), Panel.Mark.of(tempOk)));
        daily(level, pos, c.tempF(), units, rows);

        if (submerged) {
            rows.add(new Panel.Row(key("humidity"), key("underwater"), CommonComponents.EMPTY, Panel.Mark.OK));
        } else {
            boolean moistOk = c.humidity() >= band.moistLo() && c.humidity() <= band.moistHi();
            MutableComponent value = Component.literal(
                    ClimateReport.nearEdge(c.humidity() * 100, band.moistLo() * 100, band.moistHi() * 100) + "%");
            rows.add(new Panel.Row(key("humidity"),
                    moistOk && c.raining() ? value.withColor(ClimateReport.RAIN_BLUE) : tint(value, moistOk),
                    key("wants", Math.round(band.moistLo() * 100) + "–" + Math.round(band.moistHi() * 100)),
                    Panel.Mark.of(moistOk)));
            boolean sunOk = c.seesSky() != band.nether();
            rows.add(new Panel.Row(key("sunlight"), tint(yesNo(c.seesSky()), sunOk),
                    band.nether() ? key("wants_shade") : CommonComponents.EMPTY, Panel.Mark.of(sunOk)));
        }

        Regression.Cause wilting = Regression.wilting(level, pos, state, band, reading);
        if (wilting != null) {
            rows.add(Panel.Row.note(key("wilting." + wilting.name().toLowerCase(Locale.ROOT)).withColor(BAD)));
        }

        double growthMax = CropClimatesConfig.GROWTH_MAX.get();
        Verdict verdict = Verdict.of(reading.total(), growthMax);
        float fill = growthMax > 0 ? (float) Math.min(1.0, reading.total() / growthMax) : 0.0F;
        Panel.Strip strip = new Panel.Strip(key("growth", String.format(Locale.ROOT, "%.2f", reading.total())),
                verdict.label(), verdict.color, fill, -1.0F);
        return new Panel(Panel.Theme.SOIL_TESTER, state.getBlock().getName(),
                where(c.room() != null, c.raining(), level, pos), rows, Optional.of(strip));
    }

    /** Anything without a reading: the local climate, and for an ungoverned plant, that climate does not affect it. */
    private static Panel local(Level level, BlockPos pos, BlockState state, boolean governed, CropClimatesConfig.Units units) {
        boolean plant = governed || GrowthGovernor.isPlant(state);
        List<Panel.Row> rows = new ArrayList<>();
        if (plant && !governed) {
            rows.add(Panel.Row.note(key("ungoverned")));
        }
        OptionalDouble tempF = ClimateSampler.temperatureF(level, pos);
        rows.add(Panel.Row.of(key("temp"), tempF.isPresent()
                ? Component.literal(TemperatureUnits.format(tempF.getAsDouble(), units)) : key("unknown")));
        if (tempF.isPresent()) {
            daily(level, pos, tempF.getAsDouble(), units, rows);
        }
        Room room = Greenhouses.roomAt(level, pos);
        HumiditySource.Outdoor outdoor = HumiditySource.outdoor(level, pos);
        boolean raining = room == null && outdoor.raining();
        MutableComponent humidity = Component.literal(
                Math.round((room != null ? room.humidity(level) : outdoor.humidity()) * 100) + "%");
        rows.add(Panel.Row.of(key("humidity"), raining ? humidity.withColor(ClimateReport.RAIN_BLUE) : humidity));
        rows.add(Panel.Row.of(key("sunlight"), yesNo(level.canSeeSky(pos))));
        return new Panel(Panel.Theme.SOIL_TESTER, plant ? state.getBlock().getName() : key("local"),
                where(room != null, raining, level, pos), rows, Optional.empty());
    }

    private static void daily(Level level, BlockPos pos, double tempF, CropClimatesConfig.Units units, List<Panel.Row> rows) {
        double[] range = ClimateSampler.dailyRangeF(level, pos, tempF);
        if (range != null) {
            rows.add(Panel.Row.of(key("daily"), Component.literal(TemperatureUnits.formatRange(range[0], range[1], units))));
        }
    }

    private static Component where(boolean greenhouse, boolean raining, Level level, BlockPos pos) {
        if (greenhouse) {
            return key("in_greenhouse");
        }
        return raining ? key("raining", Reports.biomeName(level, pos)) : Reports.biomeName(level, pos);
    }

    private static MutableComponent yesNo(boolean v) {
        return key(v ? "yes" : "no");
    }

    private static MutableComponent tint(MutableComponent value, boolean ok) {
        return ok ? value : value.withColor(BAD);
    }
}
