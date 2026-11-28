package dev.litemfinder.neoforge.mapping;

import net.minecraft.world.item.ItemStack;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** Client-thread view of actual storage slots, excluding upgrades and settings filters. */
public record NestedItemContents(int slotCount, Map<Integer, ItemStack> stacks, int coveredSlots,
                                 Optional<String> storageIdentity, boolean observedEmptySlots) {

    public NestedItemContents(int slotCount, Map<Integer, ItemStack> stacks) {
        this(slotCount, stacks, slotCount, Optional.empty(), true);
    }

    public NestedItemContents(int slotCount, Map<Integer, ItemStack> stacks, int coveredSlots) {
        this(slotCount, stacks, coveredSlots, Optional.empty(), true);
    }

    public NestedItemContents(int slotCount, Map<Integer, ItemStack> stacks, int coveredSlots,
                              Optional<String> storageIdentity) {
        this(slotCount, stacks, coveredSlots, storageIdentity, true);
    }

    public NestedItemContents {
        storageIdentity = java.util.Objects.requireNonNull(storageIdentity);
        if (storageIdentity.filter(String::isBlank).isPresent()) throw new IllegalArgumentException("empty storage identity");
        if (coveredSlots < 0 || coveredSlots > slotCount) {
            throw new IllegalArgumentException("invalid slot coverage");
        }
        stacks = Collections.unmodifiableMap(new TreeMap<>(stacks));
        for (var entry : stacks.entrySet()) {
            if (entry.getKey() < 0 || entry.getKey() >= coveredSlots || entry.getValue().isEmpty()) {
                throw new IllegalArgumentException("invalid occupied storage slot");
            }
        }
    }
}
