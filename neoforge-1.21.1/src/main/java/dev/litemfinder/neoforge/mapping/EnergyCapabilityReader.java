package dev.litemfinder.neoforge.mapping;

import dev.litemfinder.core.snapshot.EnergySnapshotMetadata.Reading;
import dev.litemfinder.neoforge.api.inventory.InventoryReadResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;

public final class EnergyCapabilityReader {
    private EnergyCapabilityReader() { }

    public static InventoryReadResult<Reading> item(ItemStack stack) {
        try {
            var storage = stack.copy().getCapability(Capabilities.EnergyStorage.ITEM);
            return read(storage, storage != null
                    && storage.getClass() == net.neoforged.neoforge.energy.ComponentEnergyStorage.class);
        } catch (RuntimeException | LinkageError failure) {
            return InventoryReadResult.unavailable();
        }
    }

    public static InventoryReadResult<Reading> block(BlockEntity owner, net.minecraft.core.Direction face) {
        try {
            var level = owner.getLevel();
            if (level == null) return InventoryReadResult.unsupported();
            var storage = level.getCapability(Capabilities.EnergyStorage.BLOCK, owner.getBlockPos(),
                    owner.getBlockState(), owner, null);
            if (storage == null && face != null) {
                storage = level.getCapability(Capabilities.EnergyStorage.BLOCK, owner.getBlockPos(),
                        owner.getBlockState(), owner, face);
            }
            return read(storage, false);
        } catch (RuntimeException | LinkageError failure) {
            return InventoryReadResult.unavailable();
        }
    }

    private static InventoryReadResult<Reading> read(IEnergyStorage storage, boolean trustedZero) {
        if (storage == null) return InventoryReadResult.unsupported();
        int stored = storage.getEnergyStored();
        int capacity = storage.getMaxEnergyStored();
        // The generic interface does not say whether zero is client initialization or a synchronized reading.
        return (stored > 0 || trustedZero && stored == 0) && capacity > 0 && capacity >= stored
                ? InventoryReadResult.available(new Reading(stored, capacity))
                : InventoryReadResult.unavailable();
    }
}
