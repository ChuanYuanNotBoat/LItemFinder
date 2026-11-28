package dev.litemfinder.neoforge.client.gui;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.maps.MapDecoration;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.neoforged.neoforge.client.model.data.ModelData;

import java.util.Optional;

public final class InventoryGraphics {
    private static final MapDecoration PLAYER = new MapDecoration(MapDecorationTypes.PLAYER, (byte) 0, (byte) 0, (byte) 0,
            Optional.empty());

    private InventoryGraphics() {}

    static void renderPlayerMarker(GuiGraphics graphics, Minecraft minecraft) {
        var sprite = minecraft.getMapDecorationTextures().get(PLAYER);
        graphics.blit(-6, -6, 0, 12, 12, sprite, 0.45F, 0.84F, 1.0F, 1.0F);
    }

    public static void renderBlock(Minecraft minecraft, BlockState state, PoseStack pose, MultiBufferSource buffers) {
        minecraft.getBlockRenderer().renderSingleBlock(state, pose, buffers,
                LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, ModelData.EMPTY, null);
    }
}
