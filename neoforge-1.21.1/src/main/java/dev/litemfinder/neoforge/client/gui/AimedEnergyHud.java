package dev.litemfinder.neoforge.client.gui;

import dev.litemfinder.neoforge.capture.ClientFluidInventoryCaptureCoordinator.EnergyTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class AimedEnergyHud {
    private static final int WIDTH = 156;

    private AimedEnergyHud() { }

    public static void render(Minecraft game, GuiGraphics graphics, EnergyTarget target, KeyMapping findItem) {
        if (game.options.hideGui || game.screen != null || game.player == null || game.player.isSpectator()) return;
        int width = Math.min(WIDTH, graphics.guiWidth() / 2 - 23);
        if (width < 70) return;

        var font = game.font;
        var block = target.block();
        boolean icon = block.asItem() != Items.AIR;
        boolean showKey = icon && !findItem.isUnbound();
        int x = graphics.guiWidth() / 2 + 14;
        int y = graphics.guiHeight() / 2 - 18;
        int height = 35 + (showKey ? 11 : 0);
        graphics.fill(x, y, x + width, y + height, 0xED15171D);
        graphics.fill(x, y, x + 2, y + height, 0xFFE48B46);
        if (icon) graphics.renderItem(new ItemStack(block.asItem()), x + 5, y + 2);
        int textX = x + (icon ? 25 : 6);
        var title = font.plainSubstrByWidth(block.getName().getString(), x + width - textX - 5);
        graphics.drawString(font, title, textX, y + 6, 0xFFFFF4DD, false);
        EnergyBar.render(graphics, font, x + 5, y + 18, width - 10, target.reading().orElse(null), false);
        if (showKey) {
            var hint = Component.translatable("gui.litemfinder.energy.find_key", findItem.getTranslatedKeyMessage());
            graphics.drawString(font, font.plainSubstrByWidth(hint.getString(), width - 10),
                    x + 5, y + 34, 0xFFCEBAA6, false);
        }
    }
}
