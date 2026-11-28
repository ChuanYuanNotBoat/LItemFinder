package dev.litemfinder.neoforge.capture;

import dev.litemfinder.neoforge.mapping.NestedContainerMapper;
import dev.litemfinder.neoforge.mapping.NestedItemContents;
import dev.litemfinder.neoforge.mapping.NestedItemContentsReader;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.Objects;
import java.util.Optional;
import java.util.List;

/** Computes a cheap content signature without serializing full data components every tick. */
public final class MenuFingerprintCalculator {

    private static final long FNV_OFFSET = 0xcbf29ce484222325L;
    private static final long FNV_PRIME = 0x100000001b3L;
    private final NestedItemContentsReader contentsReader;

    public MenuFingerprintCalculator() {
        this(new NestedItemContentsReader());
    }

    public MenuFingerprintCalculator(NestedItemContentsReader contentsReader) {
        this.contentsReader = Objects.requireNonNull(contentsReader, "contentsReader must not be null");
    }

    public MenuFingerprint calculate(
            AbstractContainerMenu menu,
            MenuPartition partition,
            HolderLookup.Provider registries
    ) {
        return calculate(menu, partition, registries, List.of());
    }

    public MenuFingerprint calculate(AbstractContainerMenu menu, MenuPartition partition,
                                     HolderLookup.Provider registries, List<AccessorySlot> accessories) {
        return sample(menu, partition, registries, accessories).fingerprint();
    }

    public Observation sample(AbstractContainerMenu menu, MenuPartition partition,
                              HolderLookup.Provider registries, List<AccessorySlot> accessories) {
        Objects.requireNonNull(menu, "menu must not be null");
        Objects.requireNonNull(partition, "partition must not be null");
        Objects.requireNonNull(registries, "registries must not be null");
        if (!partition.supported()) {
            throw new IllegalArgumentException("cannot fingerprint an unsupported partition");
        }

        var sample = contentsReader.sample(registries);
        long hash = FNV_OFFSET;
        int occupied = 0;
        for (MenuSlotRef reference : partition.slots()) {
            Slot slot = menu.getSlot(reference.menuSlot());
            ItemStack stack = slot.getItem();
            hash = mix(hash, reference.containerSlot());
            hash = mix(hash, slot.x);
            hash = mix(hash, slot.y);
            if (stack.isEmpty()) {
                hash = mix(hash, 0);
                continue;
            }
            occupied++;
            hash = hashStack(hash, stack, sample, 0);
        }
        for (AccessorySlot slot : accessories) {
            for (char character : slot.key().toCharArray()) {
                hash = mix(hash, character);
            }
            hash = mix(hash, -1);
            if (slot.stack().isEmpty()) {
                hash = mix(hash, 0);
            } else {
                occupied++;
                hash = hashStack(hash, slot.stack(), sample, 0);
            }
        }
        var fluids = FluidInventoryAdapters.readMenu(menu);
        if (fluids.isPresent()) {
            long signature = fluids.orElseThrow().fingerprint();
            hash = mix(hash, 1);
            hash = mix(hash, (int) signature);
            hash = mix(hash, (int) (signature >>> 32));
        }
        return new Observation(new MenuFingerprint(hash, partition.slots().size() + accessories.size(), occupied),
                sample, fluids);
    }

    public Observation sample(java.util.Map<Integer, ItemStack> slots, HolderLookup.Provider registries) {
        return sample(slots, contentsReader.sample(registries));
    }

    public Observation sample(java.util.Map<Integer, ItemStack> slots, NestedItemContentsReader.Sample sample) {
        long hash = FNV_OFFSET;
        int occupied = 0;
        for (var entry : new java.util.TreeMap<>(slots).entrySet()) {
            hash = mix(hash, entry.getKey());
            if (!entry.getValue().isEmpty()) {
                occupied++;
                hash = hashStack(hash, entry.getValue(), sample, 0);
            }
        }
        return new Observation(new MenuFingerprint(hash, slots.size(), occupied), sample, Optional.empty());
    }

    public record Observation(MenuFingerprint fingerprint, NestedItemContentsReader.Sample contents,
                              Optional<dev.litemfinder.neoforge.api.inventory.FluidInventory> menuFluids) { }

    private long hashStack(long hash, ItemStack stack, NestedItemContentsReader.Sample sample, int depth) {
        hash = mix(hash, ItemStack.hashItemAndComponents(stack));
        hash = mix(hash, stack.getCount());
        long signature = sample.fluids(stack)
                .map(dev.litemfinder.neoforge.api.inventory.FluidInventory::fingerprint).orElse(0L);
        hash = mix(hash, (int) signature);
        hash = mix(hash, (int) (signature >>> 32));
        var energy = sample.energy(stack);
        hash = mix(hash, energy.state().ordinal());
        hash = mix(hash, energy.value().hashCode());
        if (depth >= NestedContainerMapper.DEFAULT_MAX_DEPTH) {
            return hash;
        }
        var read = sample.items(stack);
        hash = mix(hash, read.state().ordinal());
        Optional<NestedItemContents> resolved = read.value();
        if (resolved.isEmpty()) {
            return mix(hash, 0);
        }
        NestedItemContents contents = resolved.orElseThrow();
        hash = mix(hash, contents.slotCount());
        hash = mix(hash, contents.coveredSlots());
        hash = mix(hash, contents.storageIdentity().hashCode());
        for (var entry : contents.stacks().entrySet()) {
            hash = mix(hash, entry.getKey());
            hash = hashStack(hash, entry.getValue(), sample, depth + 1);
        }
        return hash;
    }

    private static long mix(long hash, int value) {
        hash ^= value;
        return hash * FNV_PRIME;
    }
}
