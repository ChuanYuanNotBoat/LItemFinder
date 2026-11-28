package dev.litemfinder.neoforge.mapping;

import dev.litemfinder.neoforge.api.inventory.FluidInventory;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.Capabilities;

import java.util.List;
import java.util.Optional;

/** Fluid item capabilities are inspected on a copy and are never filled/drained. */
public final class ItemFluidContentsReader {
    private ItemFluidContentsReader() { }
    public static Optional<FluidInventory> read(ItemStack stack, HolderLookup.Provider registries) {
        if (stack.isEmpty()) return Optional.of(new FluidInventory(List.of()));
        try {
            if (dev.litemfinder.neoforge.compat.SophisticatedBackpackTankContents.isTankUpgrade(stack)) {
                return dev.litemfinder.neoforge.compat.SophisticatedBackpackTankContents.readLoose(stack);
            }
            var handler = stack.copy().getCapability(Capabilities.FluidHandler.ITEM);
            if (handler == null) return Optional.of(new FluidInventory(List.of()));
            var inventory = FluidInventory.fromHandler(handler);
            if (!(stack.getItem() instanceof net.minecraft.world.item.BucketItem)
                    && inventory.tanks().stream().noneMatch(tank -> tank.amount() > 0)) return Optional.empty();
            return Optional.of(inventory);
        } catch (RuntimeException | LinkageError failure) { return Optional.empty(); }
    }
    public static FluidInventory scale(FluidInventory inventory, int count) {
        return new FluidInventory(inventory.tanks().stream().map(tank -> new FluidInventory.Tank(tank.index(),
                tank.fluid(), Math.multiplyExact(tank.amount(), count), Math.multiplyExact(tank.capacity(), count))).toList());
    }
}
