package dev.litemfinder.neoforge.mapping;

import dev.litemfinder.core.snapshot.EnergySnapshotMetadata.Reading;
import dev.litemfinder.neoforge.api.inventory.FluidInventory;
import dev.litemfinder.neoforge.api.inventory.InventoryReadResult;
import dev.litemfinder.neoforge.capture.TypedInventoryAdapterRegistry;
import dev.litemfinder.neoforge.compat.SophisticatedBackpackContents;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.neoforged.neoforge.capabilities.Capabilities;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.BiFunction;
import java.util.function.Function;

/** Reads item storage on the client thread. A sample belongs to one root observation. */
public final class NestedItemContentsReader {
    private static final int SLOT_BUDGET = 4096;
    private static final TypedInventoryAdapterRegistry<ItemStack, NestedItemContents> ADAPTERS =
            new TypedInventoryAdapterRegistry<>();

    private final SophisticatedBackpackContents backpacks;
    private final BiFunction<ItemStack, HolderLookup.Provider, Optional<FluidInventory>> itemFluids;

    public NestedItemContentsReader() {
        this(new SophisticatedBackpackContents());
    }

    public NestedItemContentsReader(SophisticatedBackpackContents backpacks) {
        this(backpacks, ItemFluidContentsReader::read);
    }

    public NestedItemContentsReader(SophisticatedBackpackContents backpacks,
            BiFunction<ItemStack, HolderLookup.Provider, Optional<FluidInventory>> itemFluids) {
        this.backpacks = Objects.requireNonNull(backpacks);
        this.itemFluids = Objects.requireNonNull(itemFluids);
    }

    public static AutoCloseable register(ResourceLocation id, int priority,
            Function<ItemStack, InventoryReadResult<NestedItemContents>> reader) {
        return ADAPTERS.register(id, ItemStack.class, priority, reader);
    }

    private boolean usesBackpackCache(ItemStack stack) {
        return backpacks.accepts(stack) || SophisticatedBackpackContents.isBackpackItem(stack);
    }

    public Map<String, String> previewMetadata(ItemStack stack) { return backpacks.previewMetadata(stack); }

    public Optional<NestedItemContents> read(ItemStack stack, HolderLookup.Provider registries) {
        return sample(registries).items(stack).value();
    }

    public Sample sample(HolderLookup.Provider registries) {
        return new Sample(registries);
    }

    public void clear() { backpacks.clear(); }

    public final class Sample {
        private final HolderLookup.Provider registries;
        private final Map<ItemStack, InventoryReadResult<NestedItemContents>> items = new IdentityHashMap<>();
        private final Map<ItemStack, String> sources = new IdentityHashMap<>();
        private final Map<ItemStack, Optional<FluidInventory>> fluids = new IdentityHashMap<>();
        private final Map<ItemStack, InventoryReadResult<Reading>> energy = new IdentityHashMap<>();
        private int remainingSlots = SLOT_BUDGET;

        private Sample(HolderLookup.Provider registries) { this.registries = registries; }

        public InventoryReadResult<NestedItemContents> items(ItemStack stack) {
            return items.computeIfAbsent(stack, this::readItems);
        }

        public String itemSource(ItemStack stack) { return sources.getOrDefault(stack, "none"); }

        public Optional<String> identity(ItemStack stack) {
            var read = items.get(stack);
            if (read != null) {
                var nativeId = read.value().flatMap(NestedItemContents::storageIdentity);
                if (nativeId.isPresent()) return nativeId;
            }
            try { return backpacks.identity(stack); }
            catch (RuntimeException | LinkageError failure) { return Optional.empty(); }
        }

        public Optional<FluidInventory> fluids(ItemStack stack) {
            return fluids.computeIfAbsent(stack, value -> {
                try {
                    return usesBackpackCache(value)
                            ? backpacks.readFluids(value, registries).map(read -> ItemFluidContentsReader.scale(read, value.getCount()))
                            : itemFluids.apply(value, registries).map(read ->
                                    value.getItem() instanceof net.minecraft.world.item.BucketItem
                                            ? ItemFluidContentsReader.scale(read, value.getCount()) : read);
                } catch (RuntimeException | LinkageError failure) {
                    return Optional.empty();
                }
            });
        }

        public InventoryReadResult<Reading> energy(ItemStack stack) {
            return energy.computeIfAbsent(stack, EnergyCapabilityReader::item);
        }

        private InventoryReadResult<NestedItemContents> readItems(ItemStack stack) {
            if (stack.isEmpty()) return InventoryReadResult.unsupported();
            if (remainingSlots == 0) {
                sources.put(stack, "slot budget");
                return InventoryReadResult.unavailable();
            }
            remainingSlots--;
            try {
                boolean shulker = stack.getItem() instanceof BlockItem block && block.getBlock() instanceof ShulkerBoxBlock;
                var container = stack.get(DataComponents.CONTAINER);
                boolean backpack = usesBackpackCache(stack);
                if (shulker || container != null && !backpack) {
                    sources.put(stack, "minecraft:container");
                    int slots = container == null ? 0 : container.getSlots();
                    return slots(shulker ? Math.max(27, slots) : slots,
                            index -> index < slots ? container.getStackInSlot(index) : ItemStack.EMPTY, true);
                }
                if (backpack) {
                    sources.put(stack, "litemfinder:sophisticated_cache");
                    var cached = backpacks.read(stack, registries);
                    if (cached.isEmpty()) return InventoryReadResult.unavailable();
                    var contents = cached.orElseThrow();
                    return slots(contents.slotCount(), contents.coveredSlots(),
                            index -> contents.stacks().getOrDefault(index, ItemStack.EMPTY), true);
                }
                var bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
                if (bundle != null) {
                    sources.put(stack, "minecraft:bundle_contents");
                    return slots(bundle.size(), bundle::getItemUnsafe, true);
                }

                ItemStack probe = stack.copy();
                var provider = ADAPTERS.read(probe, id -> sources.put(stack, id.toString()));
                if (provider.state() == InventoryReadResult.State.UNAVAILABLE) return provider;
                if (provider.value().isPresent()) {
                    var contents = provider.value().orElseThrow();
                    return slots(contents.slotCount(), contents.coveredSlots(),
                            index -> contents.stacks().getOrDefault(index, ItemStack.EMPTY), contents.observedEmptySlots(),
                            contents.storageIdentity().map(id -> itemSource(stack) + "/" + id));
                }

                sources.put(stack, Capabilities.ItemHandler.ITEM.name().toString());
                var handler = probe.getCapability(Capabilities.ItemHandler.ITEM);
                if (handler == null) return InventoryReadResult.unsupported();
                return slots(handler.getSlots(), handler::getStackInSlot, false);
            } catch (RuntimeException | LinkageError failure) {
                return InventoryReadResult.unavailable();
            }
        }

        private InventoryReadResult<NestedItemContents> slots(int size, Function<Integer, ItemStack> get,
                                                               boolean trustedEmpty) {
            return slots(size, size, get, trustedEmpty, Optional.empty());
        }

        private InventoryReadResult<NestedItemContents> slots(int size, int visible, Function<Integer, ItemStack> get,
                                                               boolean trustedEmpty) {
            return slots(size, visible, get, trustedEmpty, Optional.empty());
        }

        private InventoryReadResult<NestedItemContents> slots(int size, int visible, Function<Integer, ItemStack> get,
                                                               boolean trustedEmpty, Optional<String> identity) {
            if (size < 0) return InventoryReadResult.unavailable();
            int covered = Math.min(visible, remainingSlots);
            remainingSlots -= covered;
            Map<Integer, ItemStack> occupied = new TreeMap<>();
            for (int slot = 0; slot < covered; slot++) {
                ItemStack child = get.apply(slot);
                if (!child.isEmpty()) occupied.put(slot, child.copy());
            }
            if (occupied.isEmpty() && !trustedEmpty) return InventoryReadResult.unavailable();
            var observed = new NestedItemContents(size, occupied, covered, identity, trustedEmpty);
            return covered < size || !trustedEmpty ? InventoryReadResult.partial(observed) : InventoryReadResult.available(observed);
        }
    }
}
