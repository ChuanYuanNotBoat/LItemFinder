package dev.litemfinder.core.snapshot;

import dev.litemfinder.core.index.InMemoryStorageIndex;
import dev.litemfinder.core.model.ContainerId;
import dev.litemfinder.core.model.ContainerRecord;
import dev.litemfinder.core.model.ContainerType;
import dev.litemfinder.core.model.InventorySnapshot;
import dev.litemfinder.core.model.ItemKey;
import dev.litemfinder.core.model.ItemStackInfo;
import dev.litemfinder.core.model.LogicalLocation;
import dev.litemfinder.core.model.SlotSnapshot;
import dev.litemfinder.core.search.IndexedSearchEngine;
import dev.litemfinder.core.search.SearchResponse;
import dev.litemfinder.core.view.AcquisitionPlan;
import dev.litemfinder.core.view.ContainerOverview;
import dev.litemfinder.core.view.EnergyOverview;
import dev.litemfinder.core.view.SharedNestedStorage;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

class ResourceObservationTest {
    private static final ItemKey IRON = ItemKey.parse("minecraft:iron_ingot");
    private static final ItemStackInfo BAG = item("example:bag", 1);
    private static final Instant FIRST = Instant.EPOCH;
    private static final Instant NEXT = FIRST.plusSeconds(1);

    @Test void positiveOnlyNestedReadKeepsHistoricalSlotsOutsideRetrievalUntilAConfirmedEmptyRead() {
        var before = root("player", FIRST, child("bag", FIRST, Map.of(),
                List.of(new SlotSnapshot(0, new ItemStackInfo(IRON, 3)), new SlotSnapshot(2, new ItemStackInfo(IRON, 5)))));
        var partial = root("player", NEXT, child("bag", NEXT, Map.of(NestedInventoryObservation.POSITIVE_ONLY, "true"),
                List.of(new SlotSnapshot(0, new ItemStackInfo(IRON, 2)))));
        var merged = SnapshotMerger.retainUnavailable(partial, before);
        var index = new InMemoryStorageIndex();
        index.update(merged);
        var result = new IndexedSearchEngine(index).findExact(IRON);
        assertEquals(7, result.totalCount());
        assertEquals(5, result.entries().stream().filter(entry -> entry.historical()).findFirst().orElseThrow().stack().count());
        var plan = AcquisitionPlan.allocate(new SearchResponse(List.of(result)), Map.of(IRON, 7L));
        assertEquals(Map.of(IRON, 5L), plan.missing());
        assertEquals(0, plan.picks().get(0).source().slot());

        var empty = root("player", NEXT.plusSeconds(1), child("bag", NEXT.plusSeconds(1), Map.of(), List.of()));
        index.update(SnapshotMerger.retainUnavailable(empty, merged));
        assertTrue(index.findExact(IRON).isEmpty());
    }

    @Test void sharedIdentityChoosesOnePhysicalViewAndIdenticalIndependentInventoriesBothCount() {
        var index = new InMemoryStorageIndex();
        var contents = List.of(new SlotSnapshot(0, new ItemStackInfo(IRON, 9)));
        var identity = Map.of(SharedNestedStorage.IDENTITY, "example:shared/inventory");
        index.update(root("player", FIRST, child("old", FIRST, identity, contents)));
        index.update(root("chest", NEXT, child("new", NEXT, identity, contents)));
        index.update(root("independent-one", NEXT, child("one", NEXT, Map.of(), contents)));
        index.update(root("independent-two", NEXT, child("two", NEXT, Map.of(), contents)));

        var matches = index.findExact(IRON);
        assertEquals(3, matches.size());
        assertEquals(Set.of("chest", "independent-one", "independent-two"),
                matches.stream().map(entry -> entry.rootContainer().id().value()).collect(java.util.stream.Collectors.toSet()));
        index.remove(new ContainerId("chest"));
        assertEquals(3, index.findExact(IRON).size());
        assertTrue(index.findExact(IRON).stream().anyMatch(entry -> entry.rootContainer().id().value().equals("player")));
    }

    @Test void energyUpdatesLeaveItemSlotsIntactAndUnknownReadsKeepTheOriginalTime() {
        var slots = List.of(new SlotSnapshot(0, BAG));
        var stored = new TreeMap<String, String>();
        var reading = new EnergySnapshotMetadata.Reading(50_000, 100_000);
        EnergySnapshotMetadata.write(stored, EnergySnapshotMetadata.BLOCK, reading, FIRST);
        EnergySnapshotMetadata.write(stored, 0, reading, FIRST);
        var before = child("machine", FIRST, stored, slots);
        var unreadable = new TreeMap<String, String>();
        EnergySnapshotMetadata.unavailable(unreadable, EnergySnapshotMetadata.BLOCK);
        var partial = new InventorySnapshot(record("machine", unreadable), 0, NEXT, List.of());
        var merged = SnapshotMerger.merge(before, new InventoryObservation(partial, Set.of(), false)).orElseThrow();
        assertEquals(slots, merged.slots());
        var energy = EnergyOverview.from(ContainerOverview.from(List.of(merged))).sources();
        assertEquals(2, energy.size());
        var block = energy.stream().filter(source -> source.path().isEmpty()).findFirst().orElseThrow();
        assertTrue(block.stale());
        assertEquals(FIRST, block.observation().observedAt());

        var replaced = child("machine", NEXT, Map.of(), List.of(new SlotSnapshot(0, item("example:replacement", 1))));
        var result = SnapshotMerger.retainUnavailable(replaced, merged);
        assertTrue(EnergySnapshotMetadata.read(result.container().metadata(), 0).isEmpty());
        assertTrue(EnergySnapshotMetadata.read(result.container().metadata(), EnergySnapshotMetadata.BLOCK).isPresent());
    }

    private static InventorySnapshot root(String id, Instant time, InventorySnapshot nested) {
        return new InventorySnapshot(record(id, Map.of()), 1, time, List.of(SlotSnapshot.nested(0, BAG, nested)));
    }

    private static InventorySnapshot child(String id, Instant time, Map<String, String> metadata, List<SlotSnapshot> slots) {
        return new InventorySnapshot(record(id, metadata), 3, time, slots);
    }

    private static ContainerRecord record(String id, Map<String, String> metadata) {
        return new ContainerRecord(new ContainerId(id), ContainerType.CHEST, new LogicalLocation("scope", id), metadata);
    }

    private static ItemStackInfo item(String id, int count) { return new ItemStackInfo(ItemKey.parse(id), count); }
}
