package dev.litemfinder.navigation.neoforge;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** Client-only rendering for the current, revalidated walking segment. */
final class WalkingGuideOverlay {
    private static final RenderType PATH_LAYER = RenderType.debugLineStrip(2.5);

    private WalkingGuideOverlay() { }

    static void renderPath(Minecraft game, WalkingGuide guide, RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || game.options.hideGui
                || game.screen != null || game.player == null) return;
        var points = guide.visiblePath();
        if (points.size() < 2) return;

        var camera = event.getCamera().getPosition();
        var matrix = event.getPoseStack().last().pose();
        var buffers = game.renderBuffers().bufferSource();
        var vertices = buffers.getBuffer(PATH_LAYER);
        for (var point : points) {
            vertices.addVertex(matrix, (float) (point.x() - camera.x), (float) (point.y() - camera.y + .07),
                    (float) (point.z() - camera.z)).setColor(87, 233, 185, 255);
        }
        buffers.endBatch(PATH_LAYER);
    }

    static void renderHud(Minecraft game, WalkingGuide guide, GuiGraphics graphics) {
        if (game.options.hideGui || game.screen != null || game.player == null) return;
        String status = guide.status().getString();
        if (status.isEmpty()) return;
        var font = game.font;
        status = font.plainSubstrByWidth(status, graphics.guiWidth() - 24);
        int y = graphics.guiHeight() - 58;
        int x = Math.max(12, graphics.guiWidth() - font.width(status) - 12);
        graphics.fill(x - 4, y - 3, graphics.guiWidth() - 8, y + 12, 0xDE131B24);
        graphics.drawString(font, status, x, y, 0xFF91F0CC);
    }
}
