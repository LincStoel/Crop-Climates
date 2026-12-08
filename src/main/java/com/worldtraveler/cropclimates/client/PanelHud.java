package com.worldtraveler.cropclimates.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.worldtraveler.cropclimates.CropClimates;
import com.worldtraveler.cropclimates.CropClimatesClientConfig;
import com.worldtraveler.cropclimates.entity.HygrometerEntity;
import com.worldtraveler.cropclimates.net.PanelPayloads;
import com.worldtraveler.cropclimates.report.Panel;
import net.minecraft.Util;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import javax.annotation.Nullable;

/**
 * The reading panel beside the crosshair: for a block while a Soil Tester is
 * held in either hand, and for a hygrometer whatever is held. The server
 * supplies what it says (see {@link PanelPayloads}); this asks, and draws.
 */
@EventBusSubscriber(modid = CropClimates.MOD_ID, value = Dist.CLIENT)
public final class PanelHud {

    public static final ResourceLocation LAYER = ResourceLocation.fromNamespaceAndPath(CropClimates.MOD_ID, "panel");

    private static final int REFRESH_TICKS = 20;
    /** At most five requests a second, however fast the player looks around. */
    private static final int MIN_REQUEST_TICKS = 4;
    /** How long the last target's panel stays up while the next one's is on its way. */
    private static final int KEEP_TICKS = 10;
    private static final float FADE_MS = 120.0F;

    private static final int MIN_WIDTH = 172;
    private static final int PAD = 7;
    private static final int HEADER = 27;
    private static final int ROW = 11;
    private static final int STRIP = 19;
    private static final int VALUE_COLUMN = 48;
    private static final int CROSSHAIR_GAP = 12;
    private static final int SCREEN_MARGIN = 4;

    /** Tick and cross, as x,y pixel pairs. */
    private static final int[] TICK = {0, 3, 0, 4, 1, 4, 1, 5, 2, 5, 2, 6, 3, 4, 3, 5, 4, 3, 4, 4, 5, 2, 5, 3, 6, 1, 6, 2};
    private static final int[] CROSS = {1, 1, 2, 1, 2, 2, 3, 2, 3, 3, 4, 3, 4, 4, 5, 4, 5, 5, 6, 5,
            5, 1, 6, 1, 4, 2, 5, 2, 2, 4, 3, 4, 1, 5, 2, 5};

    /** A theme's colours; {@code sub}, {@code ok} and {@code bad} are RGB, the rest ARGB. */
    private record Look(ResourceLocation icon, int fill, int border, int sub, int ok, int bad, int chip, int track,
                        boolean valuesRight) {
    }

    private static final Look SOIL = new Look(icon("soil_tester"), 0xF0123620, 0xFF00AB48, 0xBED6C6,
            0x78EB82, 0xFF8282, 0xFF0A2214, 0xFF2C4E38, false);
    private static final Look HYGROMETER = new Look(icon("hygrometer"), 0xF05C2C0C, 0xFFFF9E1B, 0xEED4BC,
            0x8CF08C, 0xFF968C, 0xFF261105, 0xFF5C3A22, true);

    @Nullable
    private static PanelPayloads.Target target;
    @Nullable
    private static Panel panel;
    /** What {@link #panel} is about; differs from {@link #target} while a new answer is on its way. */
    @Nullable
    private static PanelPayloads.Target shown;
    private static long shownSince;
    private static int sinceRequest;
    private static int sinceTargetChange;
    /** Whether the current target has been asked about yet. */
    private static boolean asked;

    private PanelHud() {
    }

    private static ResourceLocation icon(String name) {
        return ResourceLocation.fromNamespaceAndPath(CropClimates.MOD_ID, "textures/gui/panel/" + name + ".png");
    }

    // ---------------------------------------------------------------- asking

    /** Asks even with the panel turned off: the request is also what earns the Soil Tester's advancement. */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        sinceRequest++;
        sinceTargetChange++;
        PanelPayloads.Target now = lookingAt(Minecraft.getInstance());
        if (now == null) {
            target = null;
            shown = null;
            panel = null;
            return;
        }
        if (!now.equals(target)) {
            target = now;
            asked = false;
            sinceTargetChange = 0;
        }
        if (panel != null && !target.equals(shown) && sinceTargetChange > KEEP_TICKS) {
            panel = null;
            shown = null;
        }
        if (sinceRequest >= (asked ? REFRESH_TICKS : MIN_REQUEST_TICKS)) {
            sinceRequest = 0;
            asked = true;
            PacketDistributor.sendToServer(new PanelPayloads.Request(target));
        }
    }

    @Nullable
    private static PanelPayloads.Target lookingAt(Minecraft mc) {
        if (mc.player == null || mc.level == null || mc.getConnection() == null || mc.player.isSpectator()) {
            return null;
        }
        HitResult hit = mc.hitResult;
        if (hit instanceof EntityHitResult entity && entity.getEntity() instanceof HygrometerEntity) {
            return PanelPayloads.Target.entity(entity.getEntity().getId());
        }
        if (hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK
                && mc.player.isHolding(CropClimates.SOIL_TESTER.get())) {
            return PanelPayloads.Target.block(block.getBlockPos(), block.getDirection());
        }
        return null;
    }

    public static void handle(PanelPayloads.Response response, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!response.target().equals(target)) {
                return; // the player has looked elsewhere since
            }
            if (panel == null) {
                shownSince = Util.getMillis();
            }
            panel = response.panel();
            shown = target;
        });
    }

    // --------------------------------------------------------------- drawing

    public static void render(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        Panel p = panel;
        if (p == null || !CropClimatesClientConfig.PANEL_ENABLED.get() || mc.options.hideGui || mc.getDebugOverlay().showDebugScreen()
                || (mc.screen != null && !(mc.screen instanceof ChatScreen))) {
            return;
        }
        Font font = mc.font;
        Look look = p.theme() == Panel.Theme.HYGROMETER ? HYGROMETER : SOIL;
        int column = valueColumn(font, p);
        int width = width(font, p, look, column);
        int height = HEADER + ROW * p.rows().size() + (p.strip().isPresent() ? 2 + STRIP + 5 : 4);

        int left = g.guiWidth() / 2 + CROSSHAIR_GAP;
        int top = g.guiHeight() / 2 - height / 2;
        if (left + width + SCREEN_MARGIN > g.guiWidth()) {
            // No room beside the crosshair (large GUI scale): go below it instead of over it.
            top = g.guiHeight() / 2 + CROSSHAIR_GAP;
        }
        left = onScreen(left + CropClimatesClientConfig.PANEL_OFFSET_X.get(), width, g.guiWidth());
        top = onScreen(top + CropClimatesClientConfig.PANEL_OFFSET_Y.get(), height, g.guiHeight());

        float alpha = Mth.clamp((Util.getMillis() - shownSince) / FADE_MS, 0.05F, 1.0F);
        g.pose().pushPose();
        g.pose().translate(left, top, 0.0F);
        RenderSystem.enableBlend();
        draw(g, font, p, look, width, height, column, alpha);
        RenderSystem.disableBlend();
        g.pose().popPose();
    }

    private static int onScreen(int at, int size, int screen) {
        return Math.max(SCREEN_MARGIN, Math.min(at, screen - size - SCREEN_MARGIN));
    }

    private static int valueColumn(Font font, Panel p) {
        int column = VALUE_COLUMN;
        for (Panel.Row row : p.rows()) {
            if (font.width(row.value()) > 0) {
                column = Math.max(column, font.width(row.label()) + 6);
            }
        }
        return column;
    }

    /** At least the designed width; more when a long name or another language needs it. */
    private static int width(Font font, Panel p, Look look, int column) {
        int width = Math.max(MIN_WIDTH, HEADER + Math.max(font.width(p.title()), font.width(p.subtitle())) + PAD);
        for (Panel.Row row : p.rows()) {
            int value = font.width(row.value());
            int content;
            if (value == 0) {
                content = font.width(row.label());
            } else if (look.valuesRight()) {
                content = font.width(row.label()) + 8 + value;
            } else {
                int wants = font.width(row.wants());
                content = column + value + (wants > 0 ? 6 + wants : 0) + (row.mark() != Panel.Mark.NONE ? 10 : 0);
            }
            width = Math.max(width, content + 2 * PAD);
        }
        if (p.strip().isPresent()) {
            Panel.Strip strip = p.strip().get();
            width = Math.max(width, font.width(strip.left()) + 8 + font.width(strip.right()) + 2 * PAD);
        }
        return width;
    }

    private static void draw(GuiGraphics g, Font font, Panel p, Look look, int w, int h, int column, float alpha) {
        int right = w - PAD;
        int border = fade(look.border(), alpha);
        // A one-pixel border with clipped corners around the fill.
        g.fill(1, 1, w - 1, h - 1, fade(look.fill(), alpha));
        g.fill(1, 0, w - 1, 1, border);
        g.fill(1, h - 1, w - 1, h, border);
        g.fill(0, 1, 1, h - 1, border);
        g.fill(w - 1, 1, w, h - 1, border);
        g.fill(1, 1, 2, 2, border);
        g.fill(w - 2, 1, w - 1, 2, border);
        g.fill(1, h - 2, 2, h - 1, border);
        g.fill(w - 2, h - 2, w - 1, h - 1, border);

        g.setColor(1.0F, 1.0F, 1.0F, alpha);
        g.blit(look.icon(), 5, 4, 0.0F, 0.0F, 18, 18, 18, 18);
        g.setColor(1.0F, 1.0F, 1.0F, 1.0F);

        text(g, font, p.title(), HEADER, 5, 0xFFFFFF, alpha, true);
        text(g, font, p.subtitle(), HEADER, 14, look.sub(), alpha, true);

        int y = HEADER;
        for (Panel.Row row : p.rows()) {
            text(g, font, row.label(), PAD, y, look.sub(), alpha, true);
            int valueX = look.valuesRight() ? right - font.width(row.value()) : PAD + column;
            text(g, font, row.value(), valueX, y, 0xFFFFFF, alpha, true);
            text(g, font, row.wants(), right - 10 - font.width(row.wants()), y, look.sub(), alpha, true);
            if (row.mark() == Panel.Mark.OK) {
                pixels(g, TICK, right - 7, y, fade(0xFF000000 | look.ok(), alpha));
            } else if (row.mark() == Panel.Mark.BAD) {
                pixels(g, CROSS, right - 7, y, fade(0xFF000000 | look.bad(), alpha));
            }
            y += ROW;
        }

        if (p.strip().isPresent()) {
            strip(g, font, p.strip().get(), look, y + 2, right, alpha);
        }
    }

    private static void strip(GuiGraphics g, Font font, Panel.Strip strip, Look look, int top, int right, float alpha) {
        int chip = fade(look.chip(), alpha);
        g.fill(PAD - 2, top, right + 2, top + 1, chip);
        g.fill(PAD - 3, top + 1, right + 3, top + STRIP - 1, chip);
        g.fill(PAD - 2, top + STRIP - 1, right + 2, top + STRIP, chip);
        text(g, font, strip.left(), PAD, top + 2, 0xFFFFFF, alpha, false);
        text(g, font, strip.right(), right - font.width(strip.right()), top + 2, strip.color(), alpha, false);
        int length = right - PAD;
        int filled = Math.round(length * Mth.clamp(strip.fill(), 0.0F, 1.0F));
        g.fill(PAD, top + 13, right, top + 16, fade(look.track(), alpha));
        g.fill(PAD, top + 13, PAD + filled, top + 16, fade(0xFF000000 | strip.color(), alpha));
        if (strip.tick() >= 0.0F) {
            int x = Math.min(right - 1, PAD + Math.round(length * Mth.clamp(strip.tick(), 0.0F, 1.0F)));
            g.fill(x, top + 12, x + 1, top + 17, fade(0xFFFFFFFF, alpha));
        }
    }

    private static void text(GuiGraphics g, Font font, Component text, int x, int y, int rgb, float alpha, boolean shadow) {
        g.drawString(font, text, x, y, fade(0xFF000000 | rgb, alpha), shadow);
    }

    private static void pixels(GuiGraphics g, int[] points, int x, int y, int argb) {
        for (int i = 0; i < points.length; i += 2) {
            g.fill(x + points[i], y + points[i + 1], x + points[i] + 1, y + points[i + 1] + 1, argb);
        }
    }

    private static int fade(int argb, float alpha) {
        return Math.round((argb >>> 24) * alpha) << 24 | argb & 0xFFFFFF;
    }
}
