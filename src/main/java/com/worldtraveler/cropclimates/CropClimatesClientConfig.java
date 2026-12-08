package com.worldtraveler.cropclimates;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Each player's own settings: {@code config/crop_climates-client.toml}. Only read on the client. */
public final class CropClimatesClientConfig {

    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.BooleanValue PANEL_ENABLED;
    public static final ModConfigSpec.IntValue PANEL_OFFSET_X;
    public static final ModConfigSpec.IntValue PANEL_OFFSET_Y;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        builder.push("panel");
        PANEL_ENABLED = builder
                .comment("Whether a reading panel shows beside the crosshair: on blocks with a Soil Tester in hand, and on Hygrometers.")
                .define("enabled", true);
        PANEL_OFFSET_X = builder
                .comment("Moves the panel right (negative: left), in GUI pixels. It always stays on screen.")
                .defineInRange("offsetX", 0, -4096, 4096);
        PANEL_OFFSET_Y = builder
                .comment("Moves the panel down (negative: up), in GUI pixels. It always stays on screen.")
                .defineInRange("offsetY", 0, -4096, 4096);
        builder.pop();
        SPEC = builder.build();
    }

    private CropClimatesClientConfig() {
    }
}
