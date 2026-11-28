package dev.litemfinder.forge;

import dev.litemfinder.core.model.ContainerId;
import dev.litemfinder.core.model.ContainerRecord;
import dev.litemfinder.core.model.ContainerType;
import dev.litemfinder.core.model.InventorySnapshot;
import dev.litemfinder.core.model.LogicalLocation;
import dev.litemfinder.core.model.NamespacedId;
import dev.litemfinder.core.model.SlotSnapshot;
import dev.litemfinder.core.model.WorldLocation;
import dev.litemfinder.core.persistence.LatestValueBuffer;
import dev.litemfinder.core.persistence.SnapshotStorageCoordinator;
import dev.litemfinder.core.snapshot.FluidSnapshotMetadata.StoredInventory;
import dev.litemfinder.core.snapshot.EnergySnapshotMetadata;
import dev.litemfinder.core.snapshot.NestedInventoryObservation;
import dev.litemfinder.core.snapshot.ItemFluidSnapshotMetadata;
import dev.litemfinder.neoforge.api.inventory.InventoryLayout;
import dev.litemfinder.neoforge.capture.CaptureReason;
import dev.litemfinder.neoforge.diagnostics.CaptureDiagnostics;
import dev.litemfinder.neoforge.mapping.CachedItemTagResolver;
import dev.litemfinder.neoforge.mapping.InventoryLayoutMetadata;
import dev.litemfinder.neoforge.mapping.MinecraftBlockStateMetadata;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.BrewingStandMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.DispenserMenu;
import net.minecraft.world.inventory.HopperMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.BrewingStandBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.common.capabilities.ForgeCapabilities;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

final class InventoryCapture {
    private static final String CRATE_MENU = "blusunrize.immersiveengineering.common.gui.CrateMenu";
    private static final String CRATE_ENTITY = "blusunrize.immersiveengineering.common.blocks.wooden.WoodenCrateBlockEntity";

    private final SnapshotStorageCoordinator storage;
    private final CachedItemTagResolver tags;
    private final CaptureDiagnostics diagnostics;
    private final CuriosSlots curios = new CuriosSlots();
    private BlockPos target;
    private long targetTick;
    private AbstractContainerMenu menu;
    private MenuCapture menuCapture;
    private ForgeItemStorage.Inventory lastMenu;
    private ForgeItemStorage.Inventory lastPlayer;
    private EnergyObservation lastEnergy;
    private Map<String, String> lastPlayerLabels = Map.of();
    private boolean lastPlayerComplete;

    InventoryCapture(SnapshotStorageCoordinator storage, CachedItemTagResolver tags, CaptureDiagnostics diagnostics) {
        this.storage = storage;
        this.tags = tags;
        this.diagnostics = diagnostics;
    }

    void target(BlockPos position, long tick) {
        target = position;
        targetTick = tick;
    }

    void reset() {
        target = null;
        menu = null;
        menuCapture = null;
        lastMenu = null;
        lastPlayer = null;
        lastEnergy = null;
    }

    void tick(Minecraft minecraft, String scope, long tick) {
        var player = Objects.requireNonNull(minecraft.player);
        if (player.containerMenu != menu) {
            menu = player.containerMenu;
            menuCapture = menu == player.inventoryMenu || target == null || tick - targetTick > 40
                    ? null : menuCapture(minecraft, scope, target, menu);
            if (menu != player.inventoryMenu) target = null;
            lastMenu = null;
        }
        if (tick % 10 != 0) return;

        var carried = read(player.getInventory());
        var labels = new TreeMap<String, String>();
        boolean complete = curios.append(player, carried, labels);
        observeAimedEnergy(minecraft, scope);
        var fingerprint = new ForgeItemStorage().observe(carried.size(), carried::get, 0);
        if (!fingerprint.equals(lastPlayer) || complete != lastPlayerComplete || !labels.equals(lastPlayerLabels)) {
            var root = logical(scope, player.getUUID().toString(), "inventory", ContainerType.PLAYER_INVENTORY, labels);
            if (complete) root = withLayout(root, playerPositions(player, carried.size()));
            var snapshot = snapshot(root, fingerprint, Instant.now());
            if (complete) {
                if (storage.submit(snapshot, true) != LatestValueBuffer.OfferResult.REJECTED_CAPACITY) {
                    lastPlayer = fingerprint;
                    diagnostics.captured(CaptureReason.CONTENT_STABLE);
                }
            } else {
                // The base slots are visible. A missing Curios read must not clear previously observed equipment.
                var covered = IntStream.range(0, carried.size()).boxed().collect(Collectors.toSet());
                storage.submitPartial(snapshot, covered, false);
                lastPlayer = fingerprint;
            }
            lastPlayerComplete = complete;
            lastPlayerLabels = labels;
        }
        if (menuCapture != null && menu.getStateId() != 0) captureMenu(player.getInventory());
    }

    private void captureMenu(Container playerInventory) {
        int size = storageSlots(menu);
        if (size <= 0 || menu.slots.size() < size) return;
        Container backing = menu.slots.get(0).container;
        if (backing == playerInventory || backing.getContainerSize() != size) return;
        var stacks = new ArrayList<ItemStack>(size);
        var positions = new ArrayList<InventoryLayout.Position>(size);
        for (int i = 0; i < size; i++) {
            var slot = menu.slots.get(i);
            if (slot.container != backing || slot.getContainerSlot() != i) return;
            stacks.add(slot.getItem());
            positions.add(new InventoryLayout.Position(i, slot.x, slot.y));
        }
        var fingerprint = new ForgeItemStorage().observe(stacks.size(), stacks::get, 0);
        if (fingerprint.equals(lastMenu)) return;
        var observed = snapshot(withLayout(menuCapture.root(), positions), fingerprint, Instant.now());
        var obsolete = menuCapture.previousLeft() == null ? null : storage.currentIndex().rootSnapshots().stream()
                .filter(root -> root.container().id().equals(menuCapture.previousLeft())).findFirst().orElse(null);
        if (obsolete == null) {
            if (storage.submit(observed, true) == LatestValueBuffer.OfferResult.REJECTED_CAPACITY) return;
        } else {
            // Collapse a left-half record from the original Forge layout only after the full double chest is saved.
            var covered = IntStream.range(0, size).boxed().collect(Collectors.toSet());
            storage.submitPartial(observed, covered, true).thenAccept(saved -> {
                if (saved) storage.removeCurrentScopeContainer(obsolete);
            });
        }
        lastMenu = fingerprint;
        diagnostics.captured(CaptureReason.CONTENT_STABLE);
    }

    private static MenuCapture menuCapture(Minecraft minecraft, String scope, BlockPos pos, AbstractContainerMenu menu) {
        var level = Objects.requireNonNull(minecraft.level);
        if (!level.hasChunkAt(pos)) return null;
        var state = level.getBlockState(pos);
        var block = state.getBlock();
        if (block instanceof EnderChestBlock && menu instanceof ChestMenu chest && chest.getRowCount() == 3) {
            return new MenuCapture(logical(scope, Objects.requireNonNull(minecraft.player).getUUID().toString(), "ender_chest",
                    ContainerType.ENDER_CHEST, Map.of()), null);
        }
        boolean supported = block instanceof ChestBlock && menu instanceof ChestMenu
                || block instanceof BarrelBlock && menu instanceof ChestMenu chest && chest.getRowCount() == 3
                || block instanceof ShulkerBoxBlock && menu instanceof ShulkerBoxMenu
                || block instanceof AbstractFurnaceBlock && menu instanceof AbstractFurnaceMenu
                || block instanceof BrewingStandBlock && menu instanceof BrewingStandMenu
                || block instanceof HopperBlock && menu instanceof HopperMenu
                || block instanceof DispenserBlock && menu instanceof DispenserMenu
                || isCrate(menu) && level.getBlockEntity(pos) != null
                   && level.getBlockEntity(pos).getClass().getName().equals(CRATE_ENTITY);
        if (!supported) return null;

        var dimension = id(level.dimension().location());
        var blockId = id(BuiltInRegistries.BLOCK.getKey(block));
        if (block instanceof ChestBlock && menu instanceof ChestMenu chest) {
            ChestType half = state.getValue(ChestBlock.TYPE);
            if (chest.getRowCount() != (half == ChestType.SINGLE ? 3 : 6)) return null;
            if (half != ChestType.SINGLE) {
                BlockPos other = pos.relative(ChestBlock.getConnectedDirection(state));
                if (!level.hasChunkAt(other)) return null;
                var otherState = level.getBlockState(other);
                ChestType opposite = half == ChestType.RIGHT ? ChestType.LEFT : ChestType.RIGHT;
                if (!otherState.is(block) || otherState.getValue(ChestBlock.TYPE) != opposite
                        || !other.relative(ChestBlock.getConnectedDirection(otherState)).equals(pos)) return null;
                BlockPos right = half == ChestType.RIGHT ? pos : other;
                BlockPos left = half == ChestType.LEFT ? pos : other;
                BlockState rightState = half == ChestType.RIGHT ? state : otherState;
                return new MenuCapture(blockRoot(scope, dimension, right, blockId, rightState), blockId(scope, dimension, left));
            }
        }
        return new MenuCapture(blockRoot(scope, dimension, pos, blockId, state), null);
    }

    private static ContainerRecord blockRoot(String scope, NamespacedId dimension, BlockPos pos, NamespacedId blockId, BlockState state) {
        var location = new WorldLocation(scope, dimension, pos.getX(), pos.getY(), pos.getZ());
        var record = new ContainerRecord(blockId(scope, dimension, pos), new ContainerType(blockId), location, Map.of(
                "identityConfidence", "EXACT",
                "minecraftBlock", blockId.toString()));
        return MinecraftBlockStateMetadata.withState(record, state);
    }

    private static ContainerId blockId(String scope, NamespacedId dimension, BlockPos pos) {
        return new ContainerId("block:" + scope + ":" + dimension + ":" + pos.getX() + "," + pos.getY() + "," + pos.getZ());
    }

    private static int storageSlots(AbstractContainerMenu menu) {
        if (menu instanceof ChestMenu chest) return chest.getRowCount() * 9;
        if (menu instanceof AbstractFurnaceMenu) return 3;
        if (menu instanceof BrewingStandMenu || menu instanceof HopperMenu) return 5;
        if (menu instanceof DispenserMenu) return 9;
        if (menu instanceof ShulkerBoxMenu || isCrate(menu)) return 27;
        return 0;
    }

    private static boolean isCrate(AbstractContainerMenu menu) {
        return menu.getClass().getName().equals(CRATE_MENU);
    }

    private static ContainerRecord logical(String scope, String player, String suffix, ContainerType type,
            Map<String, String> metadata) {
        String key = "player:" + scope + ":" + player + ":" + suffix;
        return new ContainerRecord(new ContainerId(key), type, new LogicalLocation(scope, key), metadata);
    }

    private InventorySnapshot snapshot(ContainerRecord root, ForgeItemStorage.Inventory contents, Instant now) {
        var metadata = new TreeMap<>(root.metadata());
        var slots = new ArrayList<SlotSnapshot>();
        var fluids = new TreeMap<Integer, StoredInventory>();
        var unreadableFluids = new TreeSet<Integer>();
        var unreadableItems = new ArrayList<String>();
        for (var slot : contents.slots()) {
            int index = slot.index();
            var item = slot.item();
            tags.remember(item);
            if (slot.nested().inventory() != null) {
                var child = new ContainerRecord(new ContainerId(root.id() + "/slot:" + index),
                        new ContainerType(item.stack().item().itemId()), root.location(), Map.of());
                slots.add(SlotSnapshot.nested(index, item.stack(), snapshot(child, slot.nested().inventory(), now)));
            } else {
                slots.add(new SlotSnapshot(index, item.stack()));
                if (slot.nested().unavailable()) unreadableItems.add(Integer.toString(index));
            }
            if (slot.fluids().unavailable()) unreadableFluids.add(index);
            if (!slot.fluids().tanks().isEmpty()) fluids.put(index, new StoredInventory(slot.fluids().tanks(), now));
            if (slot.energy().reading() != null) EnergySnapshotMetadata.write(metadata, index, slot.energy().reading(), now);
            else if (slot.energy().unavailable()) EnergySnapshotMetadata.unavailable(metadata, index);
        }
        ItemFluidSnapshotMetadata.write(metadata, fluids, unreadableFluids);
        if (!unreadableItems.isEmpty()) metadata.put(NestedInventoryObservation.UNAVAILABLE, String.join(",", unreadableItems));
        if (!contents.observedEmptySlots()) metadata.put(NestedInventoryObservation.POSITIVE_ONLY, "true");
        if (contents.covered() < contents.size()) {
            metadata.put(NestedInventoryObservation.COVERED_PREFIX, Integer.toString(contents.covered()));
        }
        var record = new ContainerRecord(root.id(), root.type(), root.location(), metadata);
        return new InventorySnapshot(record, contents.size(), now, slots);
    }

    private void observeAimedEnergy(Minecraft minecraft, String scope) {
        var level = minecraft.level;
        if (level == null || minecraft.screen != null || !(minecraft.hitResult instanceof BlockHitResult hit)
                || hit.getType() != HitResult.Type.BLOCK || !level.hasChunkAt(hit.getBlockPos())) return;
        var pos = hit.getBlockPos();
        var owner = level.getBlockEntity(pos);
        if (owner == null || owner.isRemoved()) return;
        ForgeItemStorage.EnergyRead read;
        try {
            var storage = owner.getCapability(ForgeCapabilities.ENERGY).resolve().orElse(null);
            if (storage == null) storage = owner.getCapability(ForgeCapabilities.ENERGY, hit.getDirection()).resolve().orElse(null);
            read = ForgeItemStorage.readEnergy(storage);
        } catch (RuntimeException | LinkageError failure) {
            read = new ForgeItemStorage.EnergyRead(null, true);
        }
        if (read.reading() == null && !read.unavailable() && (lastEnergy == null || lastEnergy.owner() != owner)) return;
        var observation = new EnergyObservation(owner, read);
        if (observation.equals(lastEnergy)) return;
        var state = owner.getBlockState();
        var root = blockRoot(scope, id(level.dimension().location()), pos, id(BuiltInRegistries.BLOCK.getKey(state.getBlock())), state);
        var metadata = new TreeMap<>(root.metadata());
        Instant now = Instant.now();
        if (read.reading() == null) EnergySnapshotMetadata.unavailable(metadata, EnergySnapshotMetadata.BLOCK);
        else EnergySnapshotMetadata.write(metadata, EnergySnapshotMetadata.BLOCK, read.reading(), now);
        var record = new ContainerRecord(root.id(), root.type(), root.location(), metadata);
        storage.submitPartial(new InventorySnapshot(record, 0, now, List.of()), java.util.Set.of(), false);
        lastEnergy = observation;
    }

    private record EnergyObservation(net.minecraft.world.level.block.entity.BlockEntity owner,
                                     ForgeItemStorage.EnergyRead read) { }

    private static ArrayList<ItemStack> read(Container container) {
        var stacks = new ArrayList<ItemStack>(container.getContainerSize());
        for (int slot = 0; slot < container.getContainerSize(); slot++) stacks.add(container.getItem(slot));
        return stacks;
    }

    private static List<InventoryLayout.Position> playerPositions(Player player, int totalSlots) {
        var inventory = player.getInventory();
        var positions = new ArrayList<InventoryLayout.Position>(totalSlots);
        for (var slot : player.inventoryMenu.slots) {
            if (slot.container == inventory) positions.add(new InventoryLayout.Position(slot.getContainerSlot(), slot.x, slot.y));
        }
        int left = positions.stream().mapToInt(InventoryLayout.Position::x).min().orElse(0);
        int top = positions.stream().mapToInt(InventoryLayout.Position::y).max().orElse(0) + 27;
        for (int slot = inventory.getContainerSize(); slot < totalSlots; slot++) {
            int accessory = slot - inventory.getContainerSize();
            positions.add(new InventoryLayout.Position(slot, left + (accessory % 9) * 18, top + (accessory / 9) * 18));
        }
        return positions;
    }

    private static ContainerRecord withLayout(ContainerRecord root, List<InventoryLayout.Position> positions) {
        var metadata = new TreeMap<>(root.metadata());
        try {
            InventoryLayoutMetadata.write(metadata, new InventoryLayout(positions));
        } catch (IllegalArgumentException overlap) {
            return root;
        }
        return new ContainerRecord(root.id(), root.type(), root.location(), metadata);
    }

    static NamespacedId id(ResourceLocation id) {
        return new NamespacedId(id.getNamespace(), id.getPath());
    }

    static InventorySnapshot compatiblePrevious(InventorySnapshot previous, InventorySnapshot incoming) {
        if (previous == null) return null;
        String before = previous.container().metadata().get("minecraftBlock");
        String after = incoming.container().metadata().get("minecraftBlock");
        return before != null && after != null && !before.equals(after) ? null : previous;
    }

    private record MenuCapture(ContainerRecord root, ContainerId previousLeft) {}
}
