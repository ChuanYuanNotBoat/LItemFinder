package dev.litemfinder.neoforge.client.gui;

import dev.litemfinder.core.model.*;
import dev.litemfinder.core.snapshot.FluidSnapshotMetadata;
import dev.litemfinder.core.view.*;
import dev.litemfinder.neoforge.client.ItemFinderClientApi;
import dev.litemfinder.core.view.AcquisitionDraft;
import dev.litemfinder.core.view.InventoryOverview;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.*;
import java.util.*;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class InventoryModeSwitchTest {
    @BeforeAll static void bootstrap() { Bootstrap.bootStrap(); }

    @Test void overviewActionsRemainSeparateAtMinimumGuiWidth() throws Exception {
        Minecraft game = mock(Minecraft.class);
        try (var staticMinecraft = mockStatic(Minecraft.class)) {
            staticMinecraft.when(Minecraft::getInstance).thenReturn(game);
            var api = mock(ItemFinderClientApi.class);
            when(api.overview()).thenReturn(new InventoryOverview(List.of()));
            when(api.fluidOverview()).thenReturn(new FluidOverview(List.of()));
            when(api.energyOverview()).thenReturn(new EnergyOverview(List.of()));
            var screen = new InventoryOverviewScreen(api, new AcquisitionDraft());
            prepare(screen, game);
            screen.width = 320;
            screen.init();

            Button map = button(screen, "gui.litemfinder.map");
            Button plan = button(screen, "gui.litemfinder.plan");
            assertTrue(map.getX() + map.getWidth() < plan.getX());
            assertTrue(plan.getX() + plan.getWidth() <= screen.width - 12);
        }
    }

    @Test void switchingBodyKeepsTheSameHeaderSearchBoxAndItemDraftWithoutOpeningAnotherScreen() throws Exception {
        Minecraft game = mock(Minecraft.class);
        try (var staticMinecraft = mockStatic(Minecraft.class)) {
            staticMinecraft.when(Minecraft::getInstance).thenReturn(game);
            var api = mock(ItemFinderClientApi.class);
            ItemKey diamond = ItemKey.parse("minecraft:diamond");
            when(api.overview()).thenReturn(new InventoryOverview(List.of(new InventoryOverview.ItemRow(diamond.itemId(),
                    List.of(new InventoryOverview.VariantRow(diamond, 23))))));
            when(api.fluidOverview()).thenReturn(new FluidOverview(List.of()));
            when(api.energyOverview()).thenReturn(new EnergyOverview(List.of()));
            var draft = new AcquisitionDraft(); draft.set(diamond, 5, 23);
            var screen = new InventoryOverviewScreen(api, draft);
            prepare(screen, game); screen.init();
            var header = List.copyOf(screen.children());
            var search = (EditBox) screen.children().stream().filter(EditBox.class::isInstance).findFirst().orElseThrow();
            search.setValue("diamond");
            screen.mouseClicked(100, 60, 0);
            button(screen, "gui.litemfinder.tabs.fluids").onPress();
            assertEquals(header, screen.children(), "the host and header widgets must remain in place");
            assertSame(search, screen.children().stream().filter(EditBox.class::isInstance).findFirst().orElseThrow());
            search.setValue("water");
            button(screen, "gui.litemfinder.tabs.items").onPress();
            assertEquals("diamond", search.getValue());
            assertEquals(5, draft.get(diamond));
            button(screen, "gui.litemfinder.tabs.fluids").onPress();
            assertEquals("water", search.getValue());
            button(screen, "gui.litemfinder.tabs.energy").onPress();
            search.setValue("battery");
            button(screen, "gui.litemfinder.tabs.items").onPress();
            assertEquals("diamond", search.getValue());
            button(screen, "gui.litemfinder.tabs.energy").onPress();
            assertEquals("battery", search.getValue());
            assertEquals(5, draft.get(diamond));
            verify(game, never()).setScreen(any());
        }
    }

    @Test void fluidMapHighlightsActualContainersAndDropsDrainedTargetsWithoutCreatingCarriedStops() throws Exception {
        Minecraft game = mock(Minecraft.class);
        try (var staticMinecraft = mockStatic(Minecraft.class)) {
            staticMinecraft.when(Minecraft::getInstance).thenReturn(game);
            var api = mock(ItemFinderClientApi.class);
            var snapshots = new AtomicReference<>(List.of(container("tank", true, 2000), container("carried", false, 500)));
            when(api.containerOverview()).thenAnswer(ignored -> ContainerOverview.from(snapshots.get()));
            var key = new FluidKey(NamespacedId.parse("example:water"), "");
            var map = ContainerMapScreen.forFluids(mock(Screen.class), api, key, null);
            prepare(map, game); map.init();
            var stopsMethod = ContainerMapScreen.class.getDeclaredMethod("sourceStops"); stopsMethod.setAccessible(true);
            assertEquals(List.of(snapshots.get().getFirst().container().location()), stopsMethod.invoke(map));
            snapshots.set(List.of(container("tank", true, 0), container("carried", false, 500)));
            for (int tick = 0; tick < 40; tick++) map.tick();
            assertEquals(List.of(), stopsMethod.invoke(map));
            var header = List.copyOf(map.children());
            button(map, "gui.litemfinder.tabs.items").onPress();
            button(map, "gui.litemfinder.tabs.fluids").onPress();
            assertEquals(header, map.children());
            verify(game, never()).setScreen(any());
        }
    }

    @Test void exactItemMapUsesNearestCurrentWorldSourceAndCarriesOriginalSlotPathIntoContents() throws Exception {
        var game = mock(Minecraft.class);
        var player = mock(net.minecraft.client.player.LocalPlayer.class);
        var level = mock(net.minecraft.client.multiplayer.ClientLevel.class);
        game.player = player;
        game.level = level;
        when(level.dimension()).thenReturn(net.minecraft.world.level.Level.OVERWORLD);
        when(player.position()).thenReturn(new net.minecraft.world.phys.Vec3(0, 64, 0));
        try (var staticMinecraft = mockStatic(Minecraft.class)) {
            staticMinecraft.when(Minecraft::getInstance).thenReturn(game);
            var api = mock(ItemFinderClientApi.class);
            var iron = ItemKey.parse("minecraft:iron_ingot");
            var carried = inventory("carried", new LogicalLocation("scope", "player"), iron);
            var historical = inventory("historical", new WorldLocation("scope", "minecraft:overworld", 2, 64, 0), iron);
            var nearest = inventory("nearest", new WorldLocation("scope", "minecraft:overworld", 8, 64, 0), iron);
            var farther = inventory("farther", new WorldLocation("scope", "minecraft:overworld", 12, 64, 0), iron);
            var otherDimension = inventory("other", new WorldLocation("scope", "minecraft:the_nether", 1, 64, 0), iron);
            var snapshots = List.of(carried, historical, farther, nearest, otherDimension);
            when(api.containerOverview()).thenReturn(ContainerOverview.from(snapshots));
            var entries = snapshots.stream().map(snapshot -> {
                var root = snapshot.container();
                var child = snapshot.slots().getFirst().nestedContainer().orElseThrow().container();
                return new dev.litemfinder.core.index.StorageEntry(root, child, ContainerPath.root(root.id()).append(0, child.id()),
                        3, new ItemStackInfo(iron, 1), Instant.EPOCH, snapshot == historical);
            }).toList();
            when(api.findByItemId(iron.itemId())).thenReturn(new ItemFinderClientApi.ItemLookup(iron.itemId(), entries));
            var map = ContainerMapScreen.forItem(mock(Screen.class), api, iron.itemId());
            prepare(map, game);
            map.init();
            var stops = ContainerMapScreen.class.getDeclaredMethod("sourceStops"); stops.setAccessible(true);
            assertEquals(List.of(nearest.container().location()), stops.invoke(map));
            verify(api, never()).plan(anyMap());
            verify(api, never()).search(any());

            var select = ContainerMapScreen.class.getDeclaredMethod("selectRow", ContainerOverview.RootRow.class);
            select.setAccessible(true);
            var roots = ContainerOverview.from(snapshots).roots();
            select.invoke(map, roots.stream().filter(row -> row.container().equals(farther.container())).findFirst().orElseThrow());
            assertEquals(List.of(farther.container().location()), stops.invoke(map));
            select.invoke(map, roots.stream().filter(row -> row.container().equals(carried.container())).findFirst().orElseThrow());
            assertEquals(List.of(), stops.invoke(map));
            button(map, "gui.litemfinder.map.contents").onPress();
            var opened = org.mockito.ArgumentCaptor.forClass(Screen.class);
            verify(game).setScreen(opened.capture());
            var path = ContainerContentsScreen.class.getDeclaredField("nestedPath"); path.setAccessible(true);
            assertEquals(List.of(0), path.get(opened.getValue()));
            var slot = ContainerContentsScreen.class.getDeclaredField("findSlot"); slot.setAccessible(true);
            assertEquals(3, slot.getInt(opened.getValue()));
        }
    }

    @Test void energyRowFindsTheBlockItemEvenWhenTheRecordedContainerTypeIsAMenu() throws Exception {
        var game = mock(Minecraft.class);
        try (var staticMinecraft = mockStatic(Minecraft.class)) {
            staticMinecraft.when(Minecraft::getInstance).thenReturn(game);
            var api = mock(ItemFinderClientApi.class);
            var block = NamespacedId.parse("minecraft:furnace");
            var metadata = new TreeMap<String, String>();
            metadata.put("minecraftBlock", block.toString());
            var energy = new dev.litemfinder.core.snapshot.EnergySnapshotMetadata.Reading(40, 100);
            dev.litemfinder.core.snapshot.EnergySnapshotMetadata.write(metadata, -1, energy, Instant.EPOCH);
            var record = new ContainerRecord(new ContainerId("furnace"), ContainerType.parse("example:machine_menu"),
                    new WorldLocation("scope", "minecraft:overworld", 1, 64, 0), metadata);
            var snapshot = new InventorySnapshot(record, 0, Instant.EPOCH, List.of());
            var containers = ContainerOverview.from(List.of(snapshot));
            when(api.overview()).thenReturn(new InventoryOverview(List.of()));
            when(api.containerOverview()).thenReturn(containers);
            when(api.energyOverview()).thenReturn(EnergyOverview.from(containers));
            when(api.fluidOverview()).thenReturn(FluidOverview.from(containers));
            when(api.findByItemId(block)).thenReturn(new ItemFinderClientApi.ItemLookup(block, List.of()));

            var overview = new InventoryOverviewScreen(api, new AcquisitionDraft());
            prepare(overview, game);
            overview.init();
            button(overview, "gui.litemfinder.tabs.energy").onPress();
            assertTrue(overview.mouseClicked(45, 60, 0));
            var opened = org.mockito.ArgumentCaptor.forClass(Screen.class);
            verify(game).setScreen(opened.capture());
            var map = assertInstanceOf(ContainerMapScreen.class, opened.getValue());
            prepare(map, game);
            map.init();
            verify(api).findByItemId(block);
        }
    }

    private static InventorySnapshot inventory(String id, ContainerLocation location, ItemKey item) {
        var root = new ContainerRecord(new ContainerId(id), ContainerType.CHEST, location, Map.of());
        var child = new ContainerRecord(new ContainerId(id + "-bag"), ContainerType.SHULKER_BOX, location, Map.of());
        var inside = new InventorySnapshot(child, 9, Instant.EPOCH, List.of(new SlotSnapshot(3, new ItemStackInfo(item, 1))));
        var bag = new ItemStackInfo(ItemKey.parse("minecraft:shulker_box"), 1);
        return new InventorySnapshot(root, 1, Instant.EPOCH, List.of(SlotSnapshot.nested(0, bag, inside)));
    }

    private static void prepare(Screen screen, Minecraft game) throws Exception {
        var font = mock(Font.class);
        when(font.plainSubstrByWidth(anyString(), anyInt())).thenAnswer(call -> call.getArgument(0));
        when(font.plainSubstrByWidth(anyString(), anyInt(), anyBoolean())).thenAnswer(call -> call.getArgument(0));
        var minecraftField = Screen.class.getDeclaredField("minecraft"); minecraftField.setAccessible(true); minecraftField.set(screen, game);
        var fontField = Screen.class.getDeclaredField("font"); fontField.setAccessible(true); fontField.set(screen, font);
        screen.width = 640; screen.height = 360;
    }
    private static Button button(Screen screen, String key) {
        return screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(button -> button.getMessage().getContents() instanceof TranslatableContents translated && translated.getKey().equals(key)).findFirst().orElseThrow();
    }
    private static InventorySnapshot container(String id, boolean world, long amount) {
        var metadata = new TreeMap<String, String>();
        FluidSnapshotMetadata.writeStored(metadata, new FluidSnapshotMetadata.StoredInventory(List.of(
                new FluidSnapshotMetadata.StoredTank(0, amount == 0 ? "" : "example:water", "", amount == 0 ? "" : "opaque", amount, 10000)), Instant.EPOCH));
        return new InventorySnapshot(new ContainerRecord(new ContainerId(id), ContainerType.CHEST, world
                ? new WorldLocation("scope", NamespacedId.parse("example:world"), 1, 64, 2) : new LogicalLocation("scope", "carried"), metadata),
                0, Instant.EPOCH, List.of());
    }
}
