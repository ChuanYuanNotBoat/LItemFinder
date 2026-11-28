package dev.litemfinder.neoforge.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

abstract class InventoryScreen extends Screen {
    protected InventoryScreen(Component title) { super(title); }

    protected final void renderInventoryBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
    }

    @Override public final void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {}

    @Override public final boolean mouseScrolled(double x, double y, double dx, double dy) {
        return scroll(x, y, dx, dy);
    }

    protected boolean scroll(double x, double y, double dx, double dy) {
        return super.mouseScrolled(x, y, dx, dy);
    }
}
