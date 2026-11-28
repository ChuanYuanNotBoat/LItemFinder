package dev.litemfinder.neoforge.client.gui;

import dev.litemfinder.core.model.NamespacedId;
import dev.litemfinder.core.model.ItemKey;
import dev.litemfinder.neoforge.client.ItemFinderClientApi;
import dev.litemfinder.core.view.AcquisitionDraft;
import dev.litemfinder.core.view.InventoryOverview;
import dev.litemfinder.core.view.QuantityFormat;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Compact read-only inventory overview with a session-only retrieval quantity draft. */
public final class InventoryOverviewScreen extends InventoryScreen {

    private static final int LIST_TOP = 54;
    private static final int FOOTER_HEIGHT = 27;
    private static final int ROW_HEIGHT = InventoryListStyle.ROW_HEIGHT;
    private static final int EDITOR_EXTRA_HEIGHT = InventoryListStyle.DETAILS_HEIGHT;
    private static final int MAX_SEARCH_CHARS = 120;

    private final ItemFinderClientApi api;
    private final AcquisitionDraft draft;
    private final FluidInventoryPanel fluids;
    private final EnergyInventoryPanel energy;
    private Mode mode = Mode.ITEMS;
    private Button itemsTab, fluidsTab, energyTab, mapButton;
    private String energySearchText = "";
    private String fluidSearchText = "";
    private final Map<NamespacedId, ItemVisual> visualCache = new HashMap<>();
    private final Map<NamespacedId, ItemKey> selectedVariants = new HashMap<>();
    private InventoryOverview overview = new InventoryOverview(List.of());
    private List<InventoryOverview.ItemRow> filteredRows = List.of();
    private List<UnitHit> unitHits = List.of();
    private NamespacedId expanded;
    private EditBox searchBox;
    private EditBox quantityBox;
    private Button minusButton;
    private Button plusButton;
    private Button variantButton;
    private String searchText = "";
    private String notice = "";
    private int titleWidth;
    private int scroll;
    private int ticks;

    public InventoryOverviewScreen(ItemFinderClientApi api, AcquisitionDraft draft) {
        this(api, draft, null);
    }

    public InventoryOverviewScreen(ItemFinderClientApi api, AcquisitionDraft draft, NamespacedId item) {
        super(Component.translatable("gui.litemfinder.overview.title"));
        this.api = Objects.requireNonNull(api, "api must not be null");
        this.draft = Objects.requireNonNull(draft, "draft must not be null");
        fluids = new FluidInventoryPanel(this, api, null);
        energy = new EnergyInventoryPanel(api);
        if (item != null) {
            searchText = item.toString();
            expanded = item;
        }
    }

    public ContainerMapScreen itemSources(NamespacedId item) {
        return ContainerMapScreen.forItem(this, api, item);
    }

    @Override
    protected void init() {
        int searchWidth = Math.max(60, width - 178);
        searchBox = addRenderableWidget(new EditBox(font, 166, 27, searchWidth, 19,
                Component.translatable("gui.litemfinder.search")));
        searchBox.setMaxLength(MAX_SEARCH_CHARS);
        applySearchMode();
        searchBox.setResponder(value -> {
            if (mode == Mode.FLUIDS) { fluidSearchText = value; fluids.search(value); return; }
            if (mode == Mode.ENERGY) { energySearchText = value; energy.search(value); return; }
            searchText = value;
            scroll = 0;
            rebuildFilter();
        });

        Component planLabel = Component.translatable("gui.litemfinder.plan");
        Component mapLabel = Component.translatable("gui.litemfinder.map");
        int planWidth = Math.max(64, font.width(planLabel) + 16);
        int mapWidth = Math.max(64, font.width(mapLabel) + 16);
        int planX = width - 12 - planWidth;
        int mapX = planX - 8 - mapWidth;
        Component settingsLabel = Component.translatable("gui.litemfinder.settings");
        int settingsWidth = Math.max(64, font.width(settingsLabel) + 16);
        int settingsX = mapX - 8 - settingsWidth;
        titleWidth = Math.max(1, settingsX - 20);
        addRenderableWidget(Button.builder(settingsLabel, ignored -> {
            commitQuantity();
            if (minecraft != null) minecraft.setScreen(new DisplaySettingsScreen(this));
        }).bounds(settingsX, 3, settingsWidth, 20).build());
        addRenderableWidget(Button.builder(planLabel, ignored -> {
            commitQuantity();
            if (minecraft != null) {
                minecraft.setScreen(new AcquisitionPlanScreen(this, api, draft));
            }
        }).bounds(planX, 3, planWidth, 20).build());

        mapButton = addRenderableWidget(Button.builder(mapLabel, ignored -> {
            commitQuantity();
            if (minecraft != null) {
                if (mode == Mode.FLUIDS) fluids.openMap();
                else if (expanded != null && draft.selections().isEmpty()) minecraft.setScreen(itemSources(expanded));
                else minecraft.setScreen(new ContainerMapScreen(this, api, draft, expanded));
            }
        }).bounds(mapX, 3, mapWidth, 20).build());

        quantityBox = addRenderableWidget(new EditBox(font, 0, 0, 78, 19,
                Component.translatable("gui.litemfinder.request")));
        itemsTab = addRenderableWidget(Button.builder(Component.translatable("gui.litemfinder.tabs.items"), ignored -> switchMode(Mode.ITEMS))
                .bounds(12, 26, 46, 20).build());
        fluidsTab = addRenderableWidget(Button.builder(Component.translatable("gui.litemfinder.tabs.fluids"), ignored -> switchMode(Mode.FLUIDS))
                .bounds(62, 26, 46, 20).build());
        energyTab = addRenderableWidget(Button.builder(Component.translatable("gui.litemfinder.tabs.energy"),
                ignored -> switchMode(Mode.ENERGY)).bounds(112, 26, 46, 20).build());
        updateTabs();
        quantityBox.setMaxLength(32);
        quantityBox.setFilter(value -> value.isEmpty() || value.chars().allMatch(
                character -> character >= '0' && character <= '9'));
        minusButton = addRenderableWidget(Button.builder(Component.literal("−"), ignored -> adjust(-64))
                .bounds(0, 0, 20, 19).build());
        plusButton = addRenderableWidget(Button.builder(Component.literal("+"), ignored -> adjust(64))
                .bounds(0, 0, 20, 19).build());
        variantButton = addRenderableWidget(Button.builder(Component.translatable("gui.litemfinder.variant"),
                ignored -> cycleVariant()).bounds(0, 0, 150, 19).build());
        fluids.initialize(button -> addRenderableWidget(button));
        fluids.search(fluidSearchText);
        energy.search(energySearchText);

        refreshOverview();
        layoutEditor();
    }

    @Override
    public void tick() {
        super.tick();
        if (++ticks % 20 == 0) {
            refreshOverview();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderInventoryBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(0, 0, width, height, 0xF0121921);
        graphics.fill(0, 0, width, LIST_TOP - 4, 0xFF1C2834);
        graphics.drawString(font, font.plainSubstrByWidth(title.getString(), titleWidth), 12, 9, 0xFFF2F4F6);

        if (mode == Mode.FLUIDS) fluids.render(graphics, font, width, LIST_TOP, listBottom(), mouseX, mouseY);
        else if (mode == Mode.ENERGY) energy.render(graphics, font, width, LIST_TOP, listBottom(), mouseY);
        else {
            fluids.hideControls();
            List<UnitHit> hits = new ArrayList<>();
            graphics.enableScissor(8, LIST_TOP, width - 8, listBottom());
            int rowY = LIST_TOP - scroll;
            for (InventoryOverview.ItemRow row : filteredRows) {
                int rowHeight = rowHeight(row);
                if (rowY + rowHeight >= LIST_TOP && rowY <= listBottom()) {
                    renderRow(graphics, row, rowY, mouseX, mouseY, hits);
                }
                rowY += rowHeight;
            }
            graphics.disableScissor();
            unitHits = List.copyOf(hits);
        }

        graphics.fill(0, listBottom(), width, height, 0xFF1C2834);
        String summary = (switch (mode) {
            case ITEMS -> Component.translatable("gui.litemfinder.summary", filteredRows.size(), draft.selections().size());
            case FLUIDS -> fluids.summary();
            case ENERGY -> energy.summary();
        }).getString();
        graphics.drawString(font, font.plainSubstrByWidth(summary, width - 24), 12,
                height - 18, 0xFFBDCBD7);
        if (mode == Mode.ITEMS && !notice.isEmpty()) {
            graphics.drawString(font, font.plainSubstrByWidth(notice, Math.max(50, width / 2)),
                    Math.max(12, width / 2), height - 18, 0xFFFFC875);
        }

        layoutEditor();
        super.render(graphics, mouseX, mouseY, partialTick);
        if (mode == Mode.FLUIDS) fluids.tooltip(graphics, font, mouseX, mouseY);
    }

    private void renderRow(GuiGraphics graphics, InventoryOverview.ItemRow row, int y,
                           int mouseX, int mouseY, List<UnitHit> hits) {
        int right = width - 12;
        boolean selected = row.itemId().equals(expanded);
        boolean hovered = mouseX >= 10 && mouseX < right && mouseY >= y && mouseY < y + ROW_HEIGHT;
        InventoryListStyle.row(graphics, width, y, selected, hovered);

        ItemVisual visual = visualFor(row.itemId());
        if (!visual.stack().isEmpty()) {
            graphics.renderItem(visual.stack(), 15, y + 3);
        }
        String name = visual.name();
        if (row.variants().size() > 1) {
            name += "  · " + row.variants().size() + "v";
        }
        int stackSize = visual.stackSize();
        String count = QuantityFormat.display(row.totalCount(), Math.max(1, stackSize),
                stackSize > 0 ? ClientDisplayConfig.overviewMode() : QuantityFormat.Mode.NUMBER,
                unitLabel("box"), unitLabel("stack"), unitLabel("item"));
        int countWidth = font.width(count);
        graphics.drawString(font, font.plainSubstrByWidth(name,
                        Math.max(24, width - 72 - countWidth)),
                37, y + 8, 0xFFE7EEF4);
        graphics.drawString(font, count, right - 7 - countWidth, y + 8, 0xFFB9E3B7);

        if (!selected) {
            return;
        }
        int editorY = y + ROW_HEIGHT;
        InventoryListStyle.details(graphics, width, editorY);
        graphics.drawString(font, Component.translatable("gui.litemfinder.request"), 17,
                editorY + 6, 0xFFE4EDF5);
        InventoryOverview.VariantRow variant = selectedVariant(row);
        graphics.drawString(font, Component.translatable("gui.litemfinder.cap", variant.count()),
                17, editorY + 19, 0xFFB8C6D2);

        long requested = draft.get(variant.item());
        int displayStackSize = Math.max(1, stackSize);
        QuantityFormat.Mode mode = stackSize > 0
                ? ClientDisplayConfig.editorMode() : QuantityFormat.Mode.NUMBER;
        int labelY = editorY + (row.variants().size() > 1 ? 56 : 38);
        int labelX = 17;
        if (mode == QuantityFormat.Mode.BOX_STACK_ITEM) {
            long boxSize = QuantityFormat.unitStep(displayStackSize, QuantityFormat.Unit.BOX);
            long remainder = requested % boxSize;
            labelX = drawUnit(graphics, hits, labelX, labelY, requested / boxSize + " " + unitLabel("box"),
                    QuantityFormat.Unit.BOX);
            labelX = drawUnit(graphics, hits, labelX + 8, labelY,
                    remainder / displayStackSize + " " + unitLabel("stack"), QuantityFormat.Unit.STACK);
            drawUnit(graphics, hits, labelX + 8, labelY,
                    remainder % displayStackSize + " " + unitLabel("item"), QuantityFormat.Unit.ITEM);
        } else if (mode == QuantityFormat.Mode.STACK_AND_REMAINDER) {
            labelX = drawUnit(graphics, hits, labelX, labelY,
                    requested / displayStackSize + " " + unitLabel("stack"), QuantityFormat.Unit.STACK);
            drawUnit(graphics, hits, labelX + 8, labelY,
                    requested % displayStackSize + " " + unitLabel("item"), QuantityFormat.Unit.ITEM);
        } else {
            drawUnit(graphics, hits, labelX, labelY,
                    Component.translatable("gui.litemfinder.wheel_64").getString(), null);
        }
    }

    private int drawUnit(GuiGraphics graphics, List<UnitHit> hits, int x, int y,
                         String value, QuantityFormat.Unit unit) {
        int end = x + font.width(value);
        graphics.drawString(font, value, x, y, 0xFFD7ECFB);
        if (unit != null) {
            hits.add(new UnitHit(x, end, y - 3, y + 12, unit));
        }
        return end;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) {
            return super.mouseClicked(mouseX, mouseY, button);
        }
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (mode == Mode.FLUIDS) return fluids.mouseClicked(mouseX, mouseY, button);
        if (mode == Mode.ENERGY) {
            var item = energy.itemAt(mouseX, mouseY, width, LIST_TOP, listBottom());
            if (item.isEmpty() || minecraft == null) return false;
            minecraft.setScreen(itemSources(item.orElseThrow()));
            return true;
        }
        if (mouseX < 10 || mouseX >= width - 12 || mouseY < LIST_TOP || mouseY >= listBottom()) {
            commitQuantity();
            return false;
        }
        int y = LIST_TOP - scroll;
        for (InventoryOverview.ItemRow row : filteredRows) {
            int height = rowHeight(row);
            if (mouseY >= y && mouseY < y + height) {
                if (mouseY < y + ROW_HEIGHT) {
                    commitQuantity();
                    expanded = row.itemId().equals(expanded) ? null : row.itemId();
                    if (expanded != null) {
                        quantityBox.setValue(Long.toString(draft.get(selectedVariant(row).item())));
                    }
                    clampScroll();
                    layoutEditor();
                    return true;
                }
                return true;
            }
            y += height;
        }
        return false;
    }

    @Override
    protected boolean scroll(double mouseX, double mouseY, double deltaX, double deltaY) {
        if (mode == Mode.FLUIDS) return fluids.mouseScrolled(mouseY, deltaY) || super.scroll(mouseX, mouseY, deltaX, deltaY);
        if (mode == Mode.ENERGY) return energy.scroll(mouseY, deltaY, LIST_TOP, listBottom());
        if (deltaY == 0) {
            return super.scroll(mouseX, mouseY, deltaX, deltaY);
        }
        if (mouseY >= LIST_TOP && mouseY < listBottom() && expanded != null) {
            for (UnitHit hit : unitHits) {
                if (hit.contains(mouseX, mouseY)) {
                    int stackSize = visualFor(expanded).stackSize();
                    if (stackSize > 0) {
                        adjust((deltaY > 0 ? 1 : -1) * QuantityFormat.unitStep(stackSize, hit.unit()));
                    }
                    return true;
                }
            }
            if (quantityBox.visible && mouseX >= quantityBox.getX()
                    && mouseX < quantityBox.getX() + quantityBox.getWidth()
                    && mouseY >= quantityBox.getY()
                    && mouseY < quantityBox.getY() + quantityBox.getHeight()) {
                adjust(deltaY > 0 ? 64 : -64);
                return true;
            }
        }
        if (mouseY >= LIST_TOP && mouseY < listBottom()) {
            scroll -= (int) Math.signum(deltaY) * ROW_HEIGHT * 2;
            clampScroll();
            layoutEditor();
            return true;
        }
        return super.scroll(mouseX, mouseY, deltaX, deltaY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (mode == Mode.ITEMS && quantityBox != null && quantityBox.isFocused()
                && (keyCode == 257 || keyCode == 335)) {
            commitQuantity();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        commitQuantity();
        super.onClose();
    }

    private void refreshOverview() {
        if (mode == Mode.FLUIDS) { fluids.refresh(); return; }
        if (mode == Mode.ENERGY) {
            energy.refresh(source -> source.path().isEmpty()
                    ? BuiltInRegistries.BLOCK.get(ResourceLocation.tryParse(source.carrier().toString())).getName().getString()
                    : visualFor(source.carrier()).name(), InventoryOverviewScreen::energyItem);
            return;
        }
        Map<ItemKey, Long> before = draft.selections();
        overview = api.overview();
        draft.reconcile(overview);
        if (!before.equals(draft.selections())) {
            notice = Component.translatable("gui.litemfinder.notice.clamped").getString();
        }
        rebuildFilter();
        if (expanded != null && overview.rows().stream().noneMatch(row -> row.itemId().equals(expanded))) {
            expanded = null;
        }
        if (expanded != null && quantityBox != null && !quantityBox.isFocused()) {
            InventoryOverview.ItemRow row = expandedRow();
            if (row != null) {
                quantityBox.setValue(Long.toString(draft.get(selectedVariant(row).item())));
            }
        }
        clampScroll();
    }

    private static NamespacedId energyItem(dev.litemfinder.core.view.EnergyOverview.Source source) {
        var id = ResourceLocation.tryParse(source.carrier().toString());
        var item = source.path().isEmpty() ? BuiltInRegistries.BLOCK.get(id).asItem() : BuiltInRegistries.ITEM.get(id);
        return item == Items.AIR ? null : NamespacedId.parse(BuiltInRegistries.ITEM.getKey(item).toString());
    }

    private void rebuildFilter() {
        String needle = searchText.trim().toLowerCase(Locale.ROOT);
        filteredRows = overview.rows().stream()
                .filter(row -> needle.isEmpty() || row.itemId().toString().contains(needle)
                        || visualFor(row.itemId()).name().toLowerCase(Locale.ROOT).contains(needle))
                .toList();
        clampScroll();
    }

    private void adjust(long delta) {
        InventoryOverview.ItemRow row = expandedRow();
        if (row == null) {
            return;
        }
        commitQuantity();
        InventoryOverview.VariantRow variant = selectedVariant(row);
        long next = QuantityFormat.adjust(draft.get(variant.item()), delta, variant.count());
        draft.set(variant.item(), next, variant.count());
        quantityBox.setValue(Long.toString(next));
        notice = "";
    }

    private void commitQuantity() {
        if (mode != Mode.ITEMS) return;
        InventoryOverview.ItemRow row = expandedRow();
        if (row == null || quantityBox == null) {
            return;
        }
        String raw = quantityBox.getValue();
        try {
            InventoryOverview.VariantRow variant = selectedVariant(row);
            long bounded = QuantityFormat.parseClamped(raw, variant.count());
            draft.set(variant.item(), bounded, variant.count());
            if (!raw.equals(Long.toString(bounded))) {
                notice = Component.translatable("gui.litemfinder.notice.clamped").getString();
            }
        } catch (IllegalArgumentException exception) {
            notice = Component.translatable("gui.litemfinder.notice.integer").getString();
        }
        quantityBox.setValue(Long.toString(draft.get(selectedVariant(row).item())));
    }

    private InventoryOverview.ItemRow expandedRow() {
        if (expanded == null) {
            return null;
        }
        return overview.rows().stream().filter(row -> row.itemId().equals(expanded)).findFirst().orElse(null);
    }

    private void layoutEditor() {
        if (quantityBox == null || minusButton == null || plusButton == null || variantButton == null) {
            return;
        }
        quantityBox.visible = false;
        minusButton.visible = false;
        plusButton.visible = false;
        variantButton.visible = false;
        if (mode != Mode.ITEMS) return;
        int y = LIST_TOP - scroll;
        for (InventoryOverview.ItemRow row : filteredRows) {
            if (row.itemId().equals(expanded)) {
                int editY = y + ROW_HEIGHT + 3;
                boolean inView = editY >= LIST_TOP
                        && editY + (row.variants().size() > 1 ? 50 : 19) <= listBottom();
                quantityBox.visible = inView;
                minusButton.visible = inView;
                plusButton.visible = inView;
                variantButton.visible = inView && row.variants().size() > 1;
                if (inView) {
                    int x = Math.max(100, width - 134);
                    minusButton.setX(x - 26);
                    minusButton.setY(editY);
                    quantityBox.setX(x);
                    quantityBox.setY(editY);
                    plusButton.setX(x + 83);
                    plusButton.setY(editY);
                    variantButton.setX(17);
                    variantButton.setY(editY + 31);
                    if (row.variants().size() > 1) {
                        InventoryOverview.VariantRow selected = selectedVariant(row);
                        int index = row.variants().indexOf(selected) + 1;
                        String variant = selected.item().variant();
                        String suffix = variant.isEmpty() ? "default"
                                : variant.substring(Math.max(0, variant.length() - 8));
                        variantButton.setMessage(Component.translatable("gui.litemfinder.variant_index",
                                index, row.variants().size(), suffix));
                    }
                }
                break;
            }
            y += rowHeight(row);
        }
    }

    private int rowHeight(InventoryOverview.ItemRow row) {
        return ROW_HEIGHT + (row.itemId().equals(expanded) ? EDITOR_EXTRA_HEIGHT : 0);
    }

    private int listBottom() {
        return Math.max(LIST_TOP + 1, height - FOOTER_HEIGHT);
    }

    private void clampScroll() {
        int total = 0;
        for (InventoryOverview.ItemRow row : filteredRows) {
            total += rowHeight(row);
        }
        scroll = Math.max(0, Math.min(scroll, Math.max(0, total - (listBottom() - LIST_TOP))));
    }

    private ItemVisual visualFor(NamespacedId itemId) {
        return visualCache.computeIfAbsent(itemId, id -> {
            ResourceLocation key = ResourceLocation.tryParse(id.toString());
            Item item = BuiltInRegistries.ITEM.get(key);
            if (item == Items.AIR && !id.toString().equals("minecraft:air")) {
                return new ItemVisual(ItemStack.EMPTY, id.toString(), -1);
            }
            ItemStack stack = new ItemStack(item);
            return new ItemVisual(stack, stack.getHoverName().getString(), stack.getMaxStackSize());
        });
    }

    private static String unitLabel(String unit) {
        return Component.translatable("gui.litemfinder.unit." + unit).getString();
    }

    private InventoryOverview.VariantRow selectedVariant(InventoryOverview.ItemRow row) {
        ItemKey key = selectedVariants.get(row.itemId());
        for (InventoryOverview.VariantRow variant : row.variants()) {
            if (variant.item().equals(key)) {
                return variant;
            }
        }
        InventoryOverview.VariantRow first = row.variants().get(0);
        selectedVariants.put(row.itemId(), first.item());
        return first;
    }

    private void cycleVariant() {
        InventoryOverview.ItemRow row = expandedRow();
        if (row == null || row.variants().size() < 2) {
            return;
        }
        commitQuantity();
        int index = row.variants().indexOf(selectedVariant(row));
        ItemKey next = row.variants().get((index + 1) % row.variants().size()).item();
        selectedVariants.put(row.itemId(), next);
        quantityBox.setValue(Long.toString(draft.get(next)));
        layoutEditor();
    }

    private void switchMode(Mode selected) {
        if (mode == selected) return;
        commitQuantity();
        mode = selected;
        updateTabs();
        applySearchMode();
        if (mode != Mode.FLUIDS) fluids.hideControls();
        refreshOverview();
        layoutEditor();
    }

    private void updateTabs() {
        itemsTab.active = mode != Mode.ITEMS;
        fluidsTab.active = mode != Mode.FLUIDS;
        energyTab.active = mode != Mode.ENERGY;
        mapButton.active = mode != Mode.ENERGY;
    }

    private void applySearchMode() {
        searchBox.setHint(Component.translatable(switch (mode) {
            case ITEMS -> "gui.litemfinder.search";
            case FLUIDS -> "gui.litemfinder.fluids.search";
            case ENERGY -> "gui.litemfinder.energy.search";
        }));
        searchBox.setValue(switch (mode) {
            case ITEMS -> searchText;
            case FLUIDS -> fluidSearchText;
            case ENERGY -> energySearchText;
        });
    }

    private enum Mode { ITEMS, FLUIDS, ENERGY }

    private record ItemVisual(ItemStack stack, String name, int stackSize) {
    }

    private record UnitHit(int left, int right, int top, int bottom, QuantityFormat.Unit unit) {

        private boolean contains(double x, double y) {
            return x >= left && x <= right && y >= top && y <= bottom;
        }
    }
}
