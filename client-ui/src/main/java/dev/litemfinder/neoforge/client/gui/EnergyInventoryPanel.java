package dev.litemfinder.neoforge.client.gui;

import dev.litemfinder.core.model.ContainerType;
import dev.litemfinder.core.model.NamespacedId;
import dev.litemfinder.core.model.WorldLocation;
import dev.litemfinder.core.view.EnergyOverview;
import dev.litemfinder.neoforge.client.ItemFinderClientApi;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

final class EnergyInventoryPanel {
    private static final int ROW_HEIGHT = 43;
    private final ItemFinderClientApi api;
    private List<Row> rows = List.of();
    private List<Row> visible = List.of();
    private String query = "";
    private int scroll;

    EnergyInventoryPanel(ItemFinderClientApi api) { this.api = api; }

    void refresh(Function<EnergyOverview.Source, String> name, Function<EnergyOverview.Source, NamespacedId> itemId) {
        rows = api.energyOverview().sources().stream().map(source -> new Row(name.apply(source), location(source), source,
                itemId.apply(source))).toList();
        filter();
    }

    void search(String value) {
        query = value.trim().toLowerCase(Locale.ROOT);
        scroll = 0;
        filter();
    }

    Component summary() {
        String key = visible.stream().anyMatch(row -> row.item() != null)
                ? "gui.litemfinder.energy.summary_find" : "gui.litemfinder.energy.summary";
        return Component.translatable(key, visible.size());
    }

    Optional<NamespacedId> itemAt(double x, double y, int width, int top, int bottom) {
        if (x < 10 || x >= width - 12 || y < top || y >= bottom) return Optional.empty();
        clamp(bottom - top);
        int index = (int) (y - top + scroll) / ROW_HEIGHT;
        return index < visible.size() ? Optional.ofNullable(visible.get(index).item()) : Optional.empty();
    }

    boolean scroll(double mouseY, double delta, int top, int bottom) {
        if (mouseY < top || mouseY >= bottom || delta == 0) return false;
        scroll -= (int) Math.signum(delta) * ROW_HEIGHT * 2;
        clamp(bottom - top);
        return true;
    }

    void render(GuiGraphics graphics, Font font, int width, int top, int bottom, int mouseY) {
        clamp(bottom - top);
        graphics.enableScissor(8, top, width - 8, bottom);
        int y = top - scroll;
        for (var row : visible) {
            if (y + ROW_HEIGHT > top && y < bottom) {
                boolean hovered = row.item() != null && mouseY >= y && mouseY < y + ROW_HEIGHT;
                graphics.fill(10, y, width - 12, y + ROW_HEIGHT - 1, hovered ? 0xFF263646 : 0xFF202C38);
                graphics.drawString(font, font.plainSubstrByWidth(row.name(), width - 38),
                        17, y + 4, 0xFFE7EEF4);
                EnergyBar.render(graphics, font, 17, y + 15, Math.min(180, width - 38),
                        row.source().observation().reading(), row.source().stale());
                String detail = row.location() + "  ·  " + Component.translatable(
                        row.source().stale() ? "gui.litemfinder.energy.stale" : "gui.litemfinder.energy.recorded",
                        SnapshotTimeFormatter.format(row.source().observation().observedAt())).getString();
                graphics.drawString(font, font.plainSubstrByWidth(detail, width - 38), 17, y + 30, row.source().stale() ? 0xFFFFD184 : 0xFFBDCBD7);
            }
            y += ROW_HEIGHT;
        }
        graphics.disableScissor();
    }

    private void filter() {
        visible = rows.stream().filter(row -> query.isEmpty()
                || row.name().toLowerCase(Locale.ROOT).contains(query)
                || row.source().carrier().toString().contains(query)
                || row.item() != null && row.item().toString().contains(query)
                || row.location().toLowerCase(Locale.ROOT).contains(query)
                || "fe".equals(query)).toList();
    }

    private void clamp(int height) {
        scroll = Math.max(0, Math.min(scroll, Math.max(0, visible.size() * ROW_HEIGHT - height)));
    }

    private static String location(EnergyOverview.Source source) {
        var root = source.root();
        String location;
        if (root.location() instanceof WorldLocation world) {
            location = world.dimension() + " " + world.x() + ", " + world.y() + ", " + world.z();
        } else if (root.type().equals(ContainerType.PLAYER_INVENTORY)) {
            location = Component.translatable("gui.litemfinder.energy.player").getString();
        } else if (root.type().equals(ContainerType.ENDER_CHEST)) {
            location = Component.translatable("gui.litemfinder.energy.ender_chest").getString();
        } else {
            location = root.type().id().toString();
        }
        if (source.path().isEmpty()) return location;
        int first = source.path().get(0);
        String accessory = root.metadata().get("accessorySlot." + first);
        String carrier = accessory == null ? Integer.toString(first) : ContainerItemTooltip.equipmentName(accessory).getString();
        String children = source.path().stream().skip(1).map(String::valueOf).collect(Collectors.joining(" / "));
        return location + "  /  " + Component.translatable("gui.litemfinder.energy.slots",
                children.isEmpty() ? carrier : carrier + " / " + children).getString();
    }

    private record Row(String name, String location, EnergyOverview.Source source, NamespacedId item) { }
}
