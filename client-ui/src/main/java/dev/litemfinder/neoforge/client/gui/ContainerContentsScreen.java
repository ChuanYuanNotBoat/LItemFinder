package dev.litemfinder.neoforge.client.gui;

import dev.litemfinder.core.index.StorageEntry;
import dev.litemfinder.core.model.ContainerId;
import dev.litemfinder.core.model.ContainerPath;
import dev.litemfinder.core.model.NamespacedId;
import dev.litemfinder.core.model.ContainerRecord;
import dev.litemfinder.core.model.InventorySnapshot;
import dev.litemfinder.core.model.ItemKey;
import dev.litemfinder.core.model.SlotSnapshot;
import dev.litemfinder.core.model.WorldLocation;
import dev.litemfinder.neoforge.client.ItemFinderClientApi;
import dev.litemfinder.core.view.ContainerOverview;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Read-only slot and nested-container preview opened from the container map. */
public final class ContainerContentsScreen extends InventoryScreen {

    private static final Duration STALE_HINT_AFTER = Duration.ofMinutes(30);
    private static final int HEADER_HEIGHT = 54;
    private static final int CONTENT_TOP = HEADER_HEIGHT + 20;
    private static final int FOOTER_HEIGHT = 32;
    private static final int SLOT_SIZE = ContainerSlotLayout.SLOT_SIZE;
    private static final int STALE_INDICATOR_SIZE = 11;

    private final Screen parent;
    private final ItemFinderClientApi api;
    private final ContainerId rootId;
    private final FluidInventoryPanel fluids;
    private boolean fluidMode;
    private Button itemsTab, fluidsTab;
    private final List<Integer> nestedPath = new ArrayList<>();
    private List<Integer> findPath = List.of();
    private NamespacedId findItem;
    private int findSlot = -1;
    private boolean revealFoundSlot;
    private final Map<ItemKey, ItemVisual> visuals = new HashMap<>();
    private final ContainerItemTooltip itemTooltip = new ContainerItemTooltip();
    private ContainerOverview.RootRow root;
    private List<SlotHit> slotHits = List.of();
    private Button upButton;
    private Button equipmentButton;
    private int scrollRows;
    private int ticks;
    private ContainerRecord layoutContainer;
    private ContainerSlotLayout slotLayout;
    private java.util.Set<Integer> observedSlots;

    public ContainerContentsScreen(Screen parent, ItemFinderClientApi api, ContainerId rootId) {
        this(parent, api, rootId, false);
    }

    public ContainerContentsScreen(Screen parent, ItemFinderClientApi api, ContainerId rootId, boolean fluidMode) {
        super(Component.translatable("gui.litemfinder.contents.title"));
        this.parent = Objects.requireNonNull(parent, "parent must not be null");
        this.api = Objects.requireNonNull(api, "api must not be null");
        this.rootId = Objects.requireNonNull(rootId, "rootId must not be null");
        fluids = new FluidInventoryPanel(this, api, rootId);
        this.fluidMode = fluidMode;
    }

    ContainerContentsScreen(Screen parent, ItemFinderClientApi api, StorageEntry match) {
        this(parent, api, match.rootContainer().id());
        findPath = match.path().hops().stream().map(ContainerPath.Hop::parentSlot).toList();
        nestedPath.addAll(findPath);
        findItem = match.stack().item().itemId();
        findSlot = match.slot();
        revealFoundSlot = true;
    }

    @Override
    protected void init() {
        upButton = addRenderableWidget(Button.builder(Component.translatable("gui.litemfinder.contents.up"),
                        ignored -> moveUp())
                .bounds(Math.max(12, width - 132), 24, 62, 20).build());
        equipmentButton = addRenderableWidget(Button.builder(Component.translatable("gui.litemfinder.player.equipment"),
                ignored -> jumpToEquipment()).bounds(Math.max(12, width - 210), 24, 72, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.litemfinder.back"), ignored -> onClose())
                .bounds(width - 64, 24, 52, 20).build());
        itemsTab = addRenderableWidget(Button.builder(Component.translatable("gui.litemfinder.tabs.items"), ignored -> switchMode(false))
                .bounds(Math.max(100, 24 + font.width(title)), 3, 46, 20).build());
        itemsTab.active = fluidMode;
        fluidsTab = addRenderableWidget(Button.builder(Component.translatable("gui.litemfinder.tabs.fluids"), ignored -> switchMode(true))
                .bounds(Math.max(100, 24 + font.width(title)) + 50, 3, 46, 20).build());
        fluidsTab.active = !fluidMode;
        fluids.initialize(button -> addRenderableWidget(button));
        refresh();
        PreviewNode node = currentNode();
        if (revealFoundSlot && node != null && nestedPath.equals(findPath)) {
            var layout = layout(node);
            layout.positions().stream().filter(position -> position.slot() == findSlot).findFirst().ifPresent(position -> {
                scrollRows = Math.round((position.y() - layout.minY()) * layout.scale(width)) / SLOT_SIZE;
                clampScroll(node);
            });
        }
        revealFoundSlot = false;
    }

    @Override
    public void tick() {
        super.tick();
        if (++ticks % 40 == 0) {
            refresh();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderInventoryBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(0, 0, width, height, 0xF0121921);
        graphics.fill(0, 0, width, 52, 0xFF1C2834);
        graphics.fill(0, height - FOOTER_HEIGHT, width, height, 0xFF1C2834);
        graphics.drawString(font, title, 12, 8, 0xFFF2F4F6);

        PreviewNode node = currentNode();
        if (node == null) {
            graphics.drawCenteredString(font, Component.translatable("gui.litemfinder.contents.missing"),
                    width / 2, height / 2 - 5, 0xFFFFC875);
            slotHits = List.of();
            updateButtons();
            super.render(graphics, mouseX, mouseY, partialTick);
            return;
        }

        String breadcrumb = breadcrumb(node);
        graphics.drawString(font, font.plainSubstrByWidth(breadcrumb, Math.max(30, width - (equipmentButton.visible ? 238 : 156))),
                12, 31, 0xFFB8C6D2);
        String summary = (fluidMode ? fluids.summary() : Component.translatable("gui.litemfinder.contents.summary",
                node.contents().size(), node.slotCount())).getString();
        if (!fluidMode && "true".equals(node.container().metadata().get("recoveryCapacityUnknown"))) {
            summary = Component.translatable("gui.litemfinder.contents.unknown_capacity", node.contents().size()).getString();
        }
        if (!fluidMode && node.container().metadata().containsKey("captureCoverage")) {
            summary += " · " + Component.translatable("gui.litemfinder.contents.partial").getString();
        }
        boolean recovered = "true".equals(node.container().metadata().get("recoveryIncomplete"));
        if (recovered) summary = Component.translatable("gui.litemfinder.contents.recovered").getString() + " · " + summary;
        boolean stale = node.observedAt().isBefore(Instant.now().minus(STALE_HINT_AFTER));
        int staleX = Math.max(12, width - 23);
        int staleY = 54;
        int summaryWidth = stale ? Math.max(30, staleX - 18) : width - 24;
        graphics.drawString(font, font.plainSubstrByWidth(
                        summary, summaryWidth),
                12, 56, 0xFFD8E7F2);
        if (stale) {
            renderStaleIndicator(graphics, staleX, staleY);
        }

        if (fluidMode) {
            fluids.render(graphics, font, width, CONTENT_TOP, Math.max(CONTENT_TOP + 1, height - FOOTER_HEIGHT), mouseX, mouseY);
            graphics.drawString(font, font.plainSubstrByWidth(fluids.summary().getString(), width - 24), 12, height - 20, 0xFFB8C6D2);
        } else {
            fluids.hideControls();
            renderSlots(graphics, node, mouseX, mouseY);
        }
        updateButtons();
        super.render(graphics, mouseX, mouseY, partialTick);
        if (recovered && mouseY >= 51 && mouseY < CONTENT_TOP) {
            graphics.renderTooltip(font, Component.translatable("gui.litemfinder.contents.recovery_help"), mouseX, mouseY);
        }
        if (fluidMode) fluids.tooltip(graphics, font, mouseX, mouseY);
        else {
            SlotHit hovered = slotHits.stream().filter(hit -> hit.contains(mouseX, mouseY)).findFirst().orElse(null);
            if (hovered != null) {
                PreviewNode current = currentNode();
                String equipment = current == null ? "" : current.container().metadata().getOrDefault("accessorySlot." + hovered.slot().slot(), "");
                if (equipment.isEmpty() && current != null && current.container().type().id().toString().equals("minecraft:player_inventory")) {
                    equipment = playerSlot(hovered.slot().slot());
                }
                boolean container = hovered.slot().nestedContainer().isPresent()
                        || current != null && java.util.Arrays.asList(current.container().metadata()
                        .getOrDefault(dev.litemfinder.core.snapshot.NestedInventoryObservation.UNAVAILABLE, "").split(","))
                        .contains(Integer.toString(hovered.slot().slot()));
                itemTooltip.render(graphics, font, width, height, mouseX, mouseY, Component.literal(hovered.visual().name()),
                        equipment, hovered.slot().stack().count(), container, hovered.slot().nestedContainer().orElse(null));
            }
        }
        if (stale && contains(mouseX, mouseY, staleX, staleY,
                staleX + STALE_INDICATOR_SIZE, staleY + STALE_INDICATOR_SIZE)) {
            graphics.renderTooltip(font, Component.translatable("gui.litemfinder.contents.stale",
                    SnapshotTimeFormatter.format(node.observedAt())), mouseX, mouseY);
        }
    }

    private void renderSlots(GuiGraphics graphics, PreviewNode node, int mouseX, int mouseY) {
        ContainerSlotLayout layout = layout(node);
        clampScroll(node);
        int gridTop = CONTENT_TOP;
        int gridBottom = Math.max(gridTop + 1, height - FOOTER_HEIGHT);
        Map<Integer, SlotSnapshot> occupied = new HashMap<>();
        node.contents().forEach(slot -> occupied.put(slot.slot(), slot));
        List<SlotHit> hits = new ArrayList<>();

        graphics.enableScissor(0, gridTop, width, gridBottom);
        for (var cell : layout.cells(width, gridTop, gridBottom, scrollRows)) {
            int x = cell.x();
            int y = cell.y();
            SlotSnapshot slot = occupied.get(cell.slot());
            boolean hovered = mouseX >= x && mouseX < x + cell.size()
                    && mouseY >= Math.max(y, gridTop) && mouseY < Math.min(y + cell.size(), gridBottom);
            boolean match = slot != null && cell.slot() == findSlot && nestedPath.equals(findPath)
                    && slot.stack().item().itemId().equals(findItem);
            int border = match ? 0xFFFFD36B : slot != null && slot.nestedContainer().isPresent()
                    ? 0xFF72E7B2 : hovered ? 0xFFFFD36B : 0xFF536675;
            graphics.pose().pushPose();
            graphics.pose().translate(x, y, 0);
            graphics.pose().scale(cell.scale(), cell.scale(), 1);
            graphics.fill(0, 0, SLOT_SIZE, SLOT_SIZE, border);
            graphics.fill(1, 1, SLOT_SIZE - 1, SLOT_SIZE - 1,
                    slot == null ? 0xFF1B2731 : 0xFF263746);
            if (slot == null) {
                if (observedSlots != null && !observedSlots.contains(cell.slot())) {
                    graphics.drawCenteredString(font, "?", SLOT_SIZE / 2, 5, 0xFF8C9AA6);
                }
                graphics.pose().popPose();
                continue;
            }
            ItemVisual visual = visualFor(slot.stack().item());
            if (!visual.stack().isEmpty()) {
                graphics.renderItem(visual.stack(), 1, 1);
                graphics.renderItemDecorations(font, visual.stack(), 1, 1,
                        shortCount(slot.stack().count()));
            }
            graphics.pose().popPose();
            hits.add(new SlotHit(x, Math.max(y, gridTop), x + cell.size(),
                    Math.min(y + cell.size(), gridBottom), slot, visual));
        }
        graphics.disableScissor();
        slotHits = List.copyOf(hits);

        SlotHit hovered = hits.stream().filter(hit -> hit.contains(mouseX, mouseY)).findFirst().orElse(null);
        String footer = hovered == null
                ? Component.translatable("gui.litemfinder.contents.hint").getString()
                : slotDescription(hovered);
        graphics.drawString(font, font.plainSubstrByWidth(footer, width - 24),
                12, height - 20, hovered != null && hovered.slot().nestedContainer().isPresent()
                        ? 0xFF72E7B2 : 0xFFB8C6D2);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (button != 0) {
            return false;
        }
        if (fluidMode) return fluids.mouseClicked(mouseX, mouseY, button);
        for (SlotHit hit : slotHits) {
            if (hit.contains(mouseX, mouseY) && hit.slot().nestedContainer().isPresent()) {
                nestedPath.add(hit.slot().slot());
                scrollRows = 0;
                updateButtons();
                return true;
            }
        }
        return false;
    }

    @Override
    protected boolean scroll(double mouseX, double mouseY, double deltaX, double deltaY) {
        if (fluidMode) return fluids.mouseScrolled(mouseY, deltaY) || super.scroll(mouseX, mouseY, deltaX, deltaY);
        if (deltaY != 0 && mouseY >= CONTENT_TOP && mouseY < height - FOOTER_HEIGHT) {
            scrollRows -= (int) Math.signum(deltaY) * 2;
            PreviewNode node = currentNode();
            if (node != null) {
                clampScroll(node);
            }
            return true;
        }
        return super.scroll(mouseX, mouseY, deltaX, deltaY);
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    private void refresh() {
        if (fluidMode) fluids.refresh();
        root = api.containerOverview().roots().stream()
                .filter(row -> row.container().id().equals(rootId))
                .findFirst().orElse(null);
        while (!nestedPath.isEmpty() && currentNode() == null) {
            nestedPath.remove(nestedPath.size() - 1);
        }
        PreviewNode node = currentNode();
        if (node != null) {
            clampScroll(node);
        } else {
            scrollRows = 0;
        }
        updateButtons();
    }

    private PreviewNode currentNode() {
        if (root == null) {
            return null;
        }
        PreviewNode node = new PreviewNode(root.container(), root.observedAt(), root.slots(), root.contents());
        for (int parentSlot : nestedPath) {
            SlotSnapshot slot = node.contents().stream()
                    .filter(candidate -> candidate.slot() == parentSlot)
                    .findFirst().orElse(null);
            InventorySnapshot nested = slot == null ? null : slot.nestedContainer().orElse(null);
            if (nested == null) {
                return null;
            }
            node = new PreviewNode(nested.container(), nested.capturedAt(), nested.slotCount(), nested.slots());
        }
        return node;
    }

    private void moveUp() {
        if (!nestedPath.isEmpty()) {
            nestedPath.remove(nestedPath.size() - 1);
            scrollRows = 0;
            updateButtons();
        }
    }

    private void updateButtons() {
        if (upButton != null) {
            upButton.active = !nestedPath.isEmpty();
        }
        if (equipmentButton != null) equipmentButton.visible = !fluidMode && nestedPath.isEmpty() && root != null
                && root.container().type().id().toString().equals("minecraft:player_inventory")
                && root.container().metadata().keySet().stream().anyMatch(key -> key.startsWith("accessorySlot."));
        fluids.scope(rootId, nestedPath);
    }

    private void jumpToEquipment() {
        PreviewNode node = currentNode();
        if (node == null) return;
        var layout = layout(node);
        int y = layout.positions().stream().filter(position -> node.container().metadata().containsKey("accessorySlot." + position.slot()))
                .mapToInt(dev.litemfinder.neoforge.api.inventory.InventoryLayout.Position::y).min().orElse(layout.minY());
        scrollRows = Math.max(0, (y - layout.minY()) / SLOT_SIZE);
        clampScroll(node);
    }

    private void switchMode(boolean showFluids) {
        fluidMode = showFluids;
        itemsTab.active = fluidMode;
        fluidsTab.active = !fluidMode;
        if (!fluidMode) fluids.hideControls();
        updateButtons();
        fluids.refresh();
    }

    private String breadcrumb(PreviewNode node) {
        StringBuilder result = new StringBuilder(containerName(root.container()));
        if (root.container().location() instanceof WorldLocation location) {
            result.append(" · ").append(location.x()).append(", ").append(location.y()).append(", ").append(location.z());
        }
        for (int parentSlot : nestedPath) {
            result.append(" / #").append(parentSlot + 1);
        }
        if (!nestedPath.isEmpty()) {
            result.append(" · ").append(containerName(node.container()));
        }
        return result.toString();
    }

    private String containerName(ContainerRecord container) {
        String block = container.metadata().get("minecraftBlock");
        if (block != null) {
            ResourceLocation id = ResourceLocation.tryParse(block);
            if (id != null && BuiltInRegistries.BLOCK.containsKey(id)) {
                return BuiltInRegistries.BLOCK.get(id).getName().getString();
            }
        }
        var id = ResourceLocation.tryParse(container.type().id().toString());
        if (id != null && BuiltInRegistries.ITEM.containsKey(id)) {
            return new ItemStack(BuiltInRegistries.ITEM.get(id)).getHoverName().getString();
        }
        if (container.type().id().toString().equals("minecraft:player_inventory")) {
            return Component.translatable("container.inventory").getString();
        }
        return Component.translatable("gui.litemfinder.contents.title").getString();
    }

    private String slotDescription(SlotHit hit) {
        StringBuilder label = new StringBuilder("#").append(hit.slot().slot() + 1).append(" · ")
                .append(hit.visual().name())
                .append(" · ").append(hit.slot().stack().item().itemId())
                .append(" ×").append(hit.slot().stack().count());
        PreviewNode node = currentNode();
        String equipment = node == null ? null : node.container().metadata().get("accessorySlot." + hit.slot().slot());
        if (equipment != null) {
            label.append(" · ").append(ContainerItemTooltip.equipmentName(equipment).getString());
        }
        String variant = hit.slot().stack().item().variant();
        if (!variant.isEmpty()) {
            label.append(" [").append(variant.substring(Math.max(0, variant.length() - 8))).append(']');
        }
        if (hit.slot().nestedContainer().isPresent()) {
            label.append(" · ").append(Component.translatable("gui.litemfinder.contents.open_nested").getString());
        }
        return label.toString();
    }

    private void renderStaleIndicator(GuiGraphics graphics, int x, int y) {
        graphics.fill(x, y, x + STALE_INDICATOR_SIZE, y + STALE_INDICATOR_SIZE, 0xFFFFC875);
        graphics.fill(x + 1, y + 1, x + STALE_INDICATOR_SIZE - 1,
                y + STALE_INDICATOR_SIZE - 1, 0xFF4A3518);
        graphics.drawCenteredString(font, "!", x + STALE_INDICATOR_SIZE / 2, y + 1, 0xFFFFD36B);
    }

    private static boolean contains(double mouseX, double mouseY,
                                    int left, int top, int right, int bottom) {
        return mouseX >= left && mouseX < right && mouseY >= top && mouseY < bottom;
    }

    private ItemVisual visualFor(ItemKey key) {
        return visuals.computeIfAbsent(key, ignored -> {
            ResourceLocation itemId = ResourceLocation.tryParse(key.itemId().toString());
            Item item = BuiltInRegistries.ITEM.get(itemId);
            if (item == Items.AIR && !itemId.toString().equals("minecraft:air")) {
                return new ItemVisual(ItemStack.EMPTY, key.itemId().toString());
            }
            ItemStack stack = new ItemStack(item);
            return new ItemVisual(stack, stack.getHoverName().getString());
        });
    }

    private void clampScroll(PreviewNode node) {
        int viewportHeight = Math.max(1, height - FOOTER_HEIGHT - CONTENT_TOP);
        scrollRows = Math.max(0, Math.min(scrollRows, layout(node).scrollLimit(width, viewportHeight)));
    }

    private ContainerSlotLayout layout(PreviewNode node) {
        if (layoutContainer != node.container()) {
            layoutContainer = node.container();
            slotLayout = ContainerSlotLayout.resolve(node.container().metadata(), node.slotCount());
            observedSlots = null;
            if (node.container().metadata().containsKey("captureCoverage")) {
                observedSlots = new java.util.HashSet<>();
                for (String value : node.container().metadata().getOrDefault("observedSlots", "").split(",")) {
                    try { observedSlots.add(Integer.parseInt(value)); } catch (NumberFormatException ignored) { }
                }
            }
        }
        return slotLayout;
    }

    private static String shortCount(long count) {
        if (count < 1_000) {
            return Long.toString(count);
        }
        if (count < 1_000_000) {
            return count / 1_000 + "k";
        }
        if (count < 1_000_000_000) {
            return count / 1_000_000 + "m";
        }
        return count / 1_000_000_000 + "b";
    }

    private static String playerSlot(int slot) {
        String type = slot < 9 ? "hotbar" : slot < 36 ? "main" : switch (slot) {
            case 36 -> "feet"; case 37 -> "legs"; case 38 -> "chest"; case 39 -> "head"; case 40 -> "offhand";
            default -> "accessory";
        };
        return "player/" + type;
    }

    private record PreviewNode(ContainerRecord container, Instant observedAt, int slotCount,
                               List<SlotSnapshot> contents) {
    }

    private record ItemVisual(ItemStack stack, String name) {
    }

    private record SlotHit(int left, int top, int right, int bottom,
                           SlotSnapshot slot, ItemVisual visual) {

        private boolean contains(double x, double y) {
            return x >= left && x < right && y >= top && y < bottom;
        }
    }
}
