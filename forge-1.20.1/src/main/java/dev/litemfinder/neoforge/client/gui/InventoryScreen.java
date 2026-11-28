package dev.litemfinder.neoforge.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

abstract class InventoryScreen extends Screen {
    protected InventoryScreen(Component title) { super(title); }

    protected final void renderInventoryBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics);
    }

    @Override public final void renderBackground(GuiGraphics graphics) {}

    @Override public final boolean mouseScrolled(double x, double y, double dy) {
        return scroll(x, y, 0, dy);
    }

    protected boolean scroll(double x, double y, double dx, double dy) {
        return super.mouseScrolled(x, y, dy);
    }
}
