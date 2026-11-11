package com.worldtraveler.cropclimates.climate;

/**
 * Pure aggregation math for enclosed humidity - no Minecraft world access, so
 * it is unit-testable without a level, exactly as {@link GrowthModel} is
 * pure. Classification of individual cells (fluid/tag lookups) is world-backed
 * and lives in {@code greenhouse.WorldCells}; this class only turns an already
 * summed weight into a humidity delta.
 */
public final class EnclosureHumidity {

    private EnclosureHumidity() {
    }

    /**
     * {@code FAN} is a Create encased fan: it weighs nothing when scanned,
     * since its weight depends on its speed and what it blows through, both
     * of which change without a block change - see {@link #fanWeight}.
     */
    public enum Effect { NONE, WATER, LAVA, DESICCANT, HUMIDIFIER, FAN }

    /** Create's top rotation speed: a fan turning this fast blows at full strength. */
    public static final float FAN_FULL_SPEED = 256.0F;

    /** Fixed ratios: water/humidifier +1, desiccant -1, lava -3 (3x water's magnitude). */
    public static int weightOf(Effect effect) {
        return switch (effect) {
            case WATER, HUMIDIFIER -> 1;
            case DESICCANT -> -1;
            case LAVA -> -3;
            case NONE, FAN -> 0;
        };
    }

    /**
     * A fan's weight: {@code fullWeight} scaled linearly by its speed (either
     * direction) up to {@link #FAN_FULL_SPEED}. Pass a negative
     * {@code fullWeight} for a drying fan.
     */
    public static double fanWeight(float speed, double fullWeight) {
        return fullWeight * Math.min(Math.abs(speed) / FAN_FULL_SPEED, 1.0F);
    }

    /**
     * {@code clamp(biomeHumidity + k * netWeight / roomSize, 0.0, 1.0)}. A
     * larger room dilutes the same net weight into a smaller shift.
     */
    public static double compute(double biomeHumidity, double netWeight, int roomSize, double k) {
        double density = roomSize > 0 ? k * netWeight / roomSize : 0.0;
        return Math.max(0.0, Math.min(1.0, biomeHumidity + density));
    }
}
