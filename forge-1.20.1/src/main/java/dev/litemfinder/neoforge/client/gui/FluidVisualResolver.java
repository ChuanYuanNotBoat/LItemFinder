package dev.litemfinder.neoforge.client.gui;

import dev.litemfinder.core.view.FluidOverview;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraftforge.client.extensions.common.IClientFluidTypeExtensions;
import net.minecraftforge.fluids.FluidStack;

import java.util.LinkedHashMap;
import java.util.Map;

/** Resolves the Forge fluid tint and sprite from the saved native identity and tag. */
public final class FluidVisualResolver {
    private final Map<String, Visual> cache = new LinkedHashMap<>(16, 0.75f, true);

    public Visual resolve(FluidOverview.Row row) {
        String key = row.fluidId() + "|" + row.variant();
        Visual cached = cache.get(key);
        if (cached != null) return cached;
        Visual visual = new Visual(row.fluidId(), 0xFF477A96, null);
        try {
            ResourceLocation id = ResourceLocation.tryParse(row.fluidId());
            if (id != null && BuiltInRegistries.FLUID.containsKey(id)) {
                var fluid = new FluidStack(BuiltInRegistries.FLUID.get(id), 1000);
                if (!row.variant().isEmpty()) fluid.setTag(TagParser.parseTag(row.variant()));
                var extensions = IClientFluidTypeExtensions.of(fluid.getFluid());
                var texture = extensions.getStillTexture(fluid);
                visual = new Visual(fluid.getDisplayName().getString(), extensions.getTintColor(fluid) | 0xFF000000,
                        texture == null ? null : Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(texture));
            }
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException | RuntimeException | LinkageError unavailable) { }
        cache.put(key, visual);
        if (cache.size() > 256) cache.remove(cache.keySet().iterator().next());
        return visual;
    }

    public void clear() { cache.clear(); }

    public record Visual(String name, int color, TextureAtlasSprite sprite) {
        public void icon(GuiGraphics graphics, int x, int y) {
            if (sprite == null) graphics.fill(x, y, x + 16, y + 16, color);
            else graphics.blit(x, y, 0, 16, 16, sprite,
                    ((color >> 16) & 255) / 255f, ((color >> 8) & 255) / 255f, (color & 255) / 255f, 1f);
        }
    }
}
