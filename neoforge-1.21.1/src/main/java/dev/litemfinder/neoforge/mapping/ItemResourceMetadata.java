package dev.litemfinder.neoforge.mapping;

import dev.litemfinder.core.snapshot.EnergySnapshotMetadata;
import dev.litemfinder.core.snapshot.FluidSnapshotMetadata;
import dev.litemfinder.core.snapshot.ItemFluidSnapshotMetadata;
import dev.litemfinder.neoforge.api.inventory.InventoryReadResult;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Writes detached item fluid and energy readings to snapshot metadata. */
final class ItemResourceMetadata {
    private ItemResourceMetadata() { }
    static void capture(Map<String, String> metadata, Map<Integer, ItemStack> items,
            NestedItemContentsReader.Sample sample, HolderLookup.Provider registries, Instant time) {
        Map<Integer, FluidSnapshotMetadata.StoredInventory> known = new TreeMap<>();
        Set<Integer> unavailable = new TreeSet<>();
        items.forEach((slot, stack) -> {
            if (stack.isEmpty()) return;
            var fluids = sample.fluids(stack);
            var energy = sample.energy(stack);
            energy.value().ifPresent(reading -> EnergySnapshotMetadata.write(metadata, slot, reading, time));
            if (energy.state() == InventoryReadResult.State.UNAVAILABLE) {
                EnergySnapshotMetadata.unavailable(metadata, slot);
            }
            if (fluids.isEmpty()) { unavailable.add(slot); return; }
            if (fluids.orElseThrow().tanks().isEmpty()) return;
            known.put(slot, FluidInventoryMetadata.map(fluids.orElseThrow(), registries, time));
        });
        ItemFluidSnapshotMetadata.write(metadata, known, unavailable);
    }
}
