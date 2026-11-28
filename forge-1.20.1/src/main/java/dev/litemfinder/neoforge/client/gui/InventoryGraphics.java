package dev.litemfinder.neoforge.client.gui;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.client.model.data.ModelData;

public final class InventoryGraphics {
    private static final ResourceLocation MAP_ICONS = ResourceLocation.fromNamespaceAndPath("minecraft", "textures/map/map_icons.png");

    private InventoryGraphics() {}

    static void renderPlayerMarker(GuiGraphics graphics, Minecraft minecraft) {
        graphics.setColor(0.45F, 0.84F, 1.0F, 1.0F);
        try {
            graphics.blit(MAP_ICONS, -6, -6, 12, 12, 0F, 0F, 8, 8, 128, 128);
        } finally {
            graphics.setColor(1F, 1F, 1F, 1F);
        }
    }

    public static void renderBlock(Minecraft minecraft, BlockState state, PoseStack pose, MultiBufferSource buffers) {
        minecraft.getBlockRenderer().renderSingleBlock(state, pose, buffers,
                LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, ModelData.EMPTY, null);
    }
}
