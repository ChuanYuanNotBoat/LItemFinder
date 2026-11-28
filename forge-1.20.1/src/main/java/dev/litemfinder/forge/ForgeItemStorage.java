package dev.litemfinder.forge;

import dev.litemfinder.core.model.ItemKey;
import dev.litemfinder.core.model.ItemStackInfo;
import dev.litemfinder.core.snapshot.EnergySnapshotMetadata.Reading;
import dev.litemfinder.core.snapshot.FluidSnapshotMetadata.StoredTank;
import dev.litemfinder.neoforge.mapping.MappedItemStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.FluidUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.IntFunction;
import java.util.stream.Collectors;

final class ForgeItemStorage {
    private static final int MAX_DEPTH = 8;
    private int remaining = 4096;

    Inventory observe(int size, IntFunction<ItemStack> get, int depth) {
        int covered = depth == 0 ? size : Math.min(remaining, size);
        remaining = Math.max(0, remaining - covered);
        var slots = new ArrayList<Slot>();
        for (int i = 0; i < covered; i++) {
            ItemStack stack = get.apply(i);
            if (stack.isEmpty()) continue;
            var item = new ItemKey(InventoryCapture.id(BuiltInRegistries.ITEM.getKey(stack.getItem())),
                    stack.hasTag() ? Objects.requireNonNull(stack.getTag()).toString() : "");
            var mapped = new MappedItemStack(new ItemStackInfo(item, stack.getCount()),
                    stack.getTags().map(tag -> InventoryCapture.id(tag.location())).collect(Collectors.toSet()));
            ItemStack probe = stack.copy();
            slots.add(new Slot(i, mapped, nested(probe, depth), itemEnergy(probe), fluids(probe)));
        }
        return new Inventory(size, covered, List.copyOf(slots), true);
    }

    private Nested nested(ItemStack item, int depth) {
        if (depth == MAX_DEPTH || remaining == 0) return new Nested(null, true);
        try {
            if (item.getItem() instanceof BlockItem block && block.getBlock() instanceof ShulkerBoxBlock) {
                var children = new ItemStack[27];
                java.util.Arrays.fill(children, ItemStack.EMPTY);
                var contents = BlockItem.getBlockEntityData(item);
                if (contents != null) {
                    var items = contents.getList("Items", Tag.TAG_COMPOUND);
                    for (int i = 0; i < items.size(); i++) {
                        var entry = items.getCompound(i);
                        int index = entry.getByte("Slot") & 255;
                        if (index < children.length) children[index] = ItemStack.of(entry);
                    }
                }
                return new Nested(observe(children.length, slot -> children[slot], depth + 1), false);
            }
            var handler = item.getCapability(ForgeCapabilities.ITEM_HANDLER).resolve().orElse(null);
            if (handler == null) return new Nested(null, false);
            int size = handler.getSlots();
            if (size < 0 || size > 4096) return new Nested(null, true);
            var observed = observe(size, handler::getStackInSlot, depth + 1);
            return observed.slots().isEmpty() ? new Nested(null, true)
                    : new Nested(new Inventory(size, observed.covered(), observed.slots(), false), false);
        } catch (RuntimeException | LinkageError failure) {
            return new Nested(null, true);
        }
    }

    private static FluidRead fluids(ItemStack item) {
        try {
            int count = item.getItem() instanceof BucketItem ? item.getCount() : 1;
            if (count > 1) item.setCount(1);
            var handler = FluidUtil.getFluidHandler(item).resolve().orElse(null);
            if (handler == null) return new FluidRead(List.of(), false);
            int size = handler.getTanks();
            if (size < 0 || size > 256) return new FluidRead(List.of(), true);
            var readings = new ArrayList<StoredTank>(size);
            for (int tank = 0; tank < size; tank++) {
                var fluid = handler.getFluidInTank(tank);
                String fluidId = fluid.isEmpty() ? "" : BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString();
                String variant = fluid.getTag() == null ? "" : fluid.getTag().toString();
                readings.add(new StoredTank(tank, fluidId, variant, fluidId,
                        (long) fluid.getAmount() * count, (long) handler.getTankCapacity(tank) * count));
            }
            if (!(item.getItem() instanceof BucketItem) && readings.stream().noneMatch(tank -> tank.amount() > 0)) {
                return new FluidRead(List.of(), true);
            }
            return new FluidRead(List.copyOf(readings), false);
        } catch (RuntimeException | LinkageError failure) {
            return new FluidRead(List.of(), true);
        }
    }

    private static EnergyRead itemEnergy(ItemStack item) {
        try {
            return readEnergy(item.getCapability(ForgeCapabilities.ENERGY).resolve().orElse(null));
        } catch (RuntimeException | LinkageError failure) {
            return new EnergyRead(null, true);
        }
    }

    static EnergyRead readEnergy(IEnergyStorage storage) {
        if (storage == null) return new EnergyRead(null, false);
        int amount = storage.getEnergyStored();
        int capacity = storage.getMaxEnergyStored();
        return amount > 0 && capacity >= amount
                ? new EnergyRead(new Reading(amount, capacity), false) : new EnergyRead(null, true);
    }

    record Inventory(int size, int covered, List<Slot> slots, boolean observedEmptySlots) { }
    record Slot(int index, MappedItemStack item, Nested nested, EnergyRead energy, FluidRead fluids) { }
    record Nested(Inventory inventory, boolean unavailable) { }
    record FluidRead(List<StoredTank> tanks, boolean unavailable) { }
    record EnergyRead(Reading reading, boolean unavailable) { }
}
