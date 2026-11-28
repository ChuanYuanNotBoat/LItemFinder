package dev.litemfinder.forge;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.items.IItemHandler;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Reads only Curios' actual equipped stacks. Missing client capability data is a partial observation. */
final class CuriosSlots {
    private Method inventory;
    private Method groups;
    private Method stacks;
    private boolean warned;

    boolean append(LivingEntity player, List<ItemStack> output, Map<String, String> metadata) {
        if (!ModList.get().isLoaded("curios")) return true;
        try {
            if (inventory == null) {
                groups = Class.forName("top.theillusivec4.curios.api.type.capability.ICuriosItemHandler").getMethod("getCurios");
                stacks = Class.forName("top.theillusivec4.curios.api.type.inventory.ICurioStacksHandler").getMethod("getStacks");
                inventory = Class.forName("top.theillusivec4.curios.api.CuriosApi").getMethod("getCuriosInventory", LivingEntity.class);
            }
            var capability = ((LazyOptional<?>) inventory.invoke(null, player)).resolve();
            if (capability.isEmpty()) return false;
            var handlers = new TreeMap<String, IItemHandler>();
            for (var entry : ((Map<?, ?>) groups.invoke(capability.orElseThrow())).entrySet()) {
                handlers.put((String) entry.getKey(), (IItemHandler) stacks.invoke(entry.getValue()));
            }
            var equipped = new ArrayList<ItemStack>();
            var labels = new TreeMap<String, String>();
            for (var entry : handlers.entrySet()) {
                IItemHandler handler = entry.getValue();
                for (int slot = 0; slot < handler.getSlots(); slot++) {
                    labels.put("accessorySlot." + (output.size() + equipped.size()), entry.getKey() + ":" + slot);
                    equipped.add(handler.getStackInSlot(slot));
                }
            }
            output.addAll(equipped);
            metadata.putAll(labels);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            if (!warned) {
                ForgeClient.LOGGER.warn("LItem Finder could not read Curios equipment", failure);
                warned = true;
            }
            return false;
        }
    }
}
