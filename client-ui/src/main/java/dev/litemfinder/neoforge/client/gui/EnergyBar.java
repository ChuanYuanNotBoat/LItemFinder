package dev.litemfinder.neoforge.client.gui;

import dev.litemfinder.core.snapshot.EnergySnapshotMetadata.Reading;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

public final class EnergyBar {
    public static final int HEIGHT = 13;

    private EnergyBar() { }

    public static void render(GuiGraphics graphics, Font font, int x, int y, int width, Reading reading, boolean stale) {
        graphics.fill(x, y, x + width, y + HEIGHT, 0xFF72533B);
        graphics.fill(x + 1, y + 1, x + width - 1, y + HEIGHT - 1, 0xFF281E1B);
        int innerWidth = width - 2;
        if (reading != null) {
            int filled = (int) Math.round(innerWidth * ((double) reading.stored() / reading.capacity()));
            if (filled > 0) {
                graphics.fill(x + 1, y + 1, x + 1 + filled, y + HEIGHT - 1,
                        stale ? 0xFF785E43 : 0xFFB55722);
                graphics.fill(x + 1, y + 1, x + 1 + filled, y + 2,
                        stale ? 0xFF97764E : 0xFFE38943);
            }
        }
        String label = reading == null ? Component.translatable("gui.litemfinder.energy.unavailable").getString()
                : reading.stored() + " / " + reading.capacity() + " FE";
        label = font.plainSubstrByWidth(label, width - 6);
        graphics.drawString(font, label, x + (width - font.width(label)) / 2, y + 3,
                stale ? 0xFFFFD8A4 : 0xFFFFF4DD, true);
    }
}
