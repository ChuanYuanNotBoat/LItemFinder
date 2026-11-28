package dev.litemfinder.core.view;

import dev.litemfinder.core.model.ContainerRecord;
import dev.litemfinder.core.model.NamespacedId;
import dev.litemfinder.core.model.SlotSnapshot;
import dev.litemfinder.core.snapshot.EnergySnapshotMetadata;
import dev.litemfinder.core.snapshot.NestedInventoryObservation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Individual energy readings with the carrier and root-relative path used to find them. */
public record EnergyOverview(List<Source> sources) {
    public EnergyOverview {
        sources = List.copyOf(sources);
    }

    public static EnergyOverview from(ContainerOverview containers) {
        var sources = new ArrayList<Source>();
        var suppressed = SharedNestedStorage.suppressed(containers);
        for (var root : containers.roots()) {
            var container = root.container();
            EnergySnapshotMetadata.read(container.metadata(), EnergySnapshotMetadata.BLOCK).ifPresent(observation ->
                    sources.add(new Source(container, NamespacedId.parse(container.metadata().getOrDefault("minecraftBlock",
                            container.type().id().toString())), List.of(), observation, observation.stale())));
            collect(container, container, root.contents(), List.of(), false, sources, suppressed);
        }
        sources.sort(Comparator.comparing((Source source) -> source.root().location() instanceof dev.litemfinder.core.model.WorldLocation)
                .thenComparing(Source::stale)
                .thenComparing(Comparator.comparingLong((Source source) -> source.observation().reading().stored()).reversed())
                .thenComparing(source -> source.root().id()));
        return new EnergyOverview(sources);
    }

    private static void collect(ContainerRecord root, ContainerRecord container, List<SlotSnapshot> slots,
                                List<Integer> path, boolean parentStale, List<Source> sources,
                                java.util.Set<dev.litemfinder.core.model.ContainerId> suppressed) {
        boolean stale = parentStale || container.metadata().containsKey(NestedInventoryObservation.RETAINED);
        for (var slot : slots) {
            if (slot.nestedContainer().filter(child -> suppressed.contains(child.container().id())).isPresent()) continue;
            boolean slotStale = stale || NestedInventoryObservation.isHistorical(container, slot.slot());
            var childPath = new ArrayList<>(path);
            childPath.add(slot.slot());
            var immutablePath = List.copyOf(childPath);
            EnergySnapshotMetadata.read(container.metadata(), slot.slot()).ifPresent(observation ->
                    sources.add(new Source(root, slot.stack().item().itemId(), immutablePath, observation,
                            slotStale || observation.stale())));
            slot.nestedContainer().ifPresent(child ->
                    collect(root, child.container(), child.slots(), immutablePath, slotStale, sources, suppressed));
        }
    }

    public record Source(ContainerRecord root, NamespacedId carrier, List<Integer> path,
                         EnergySnapshotMetadata.Observation observation, boolean stale) { }
}
