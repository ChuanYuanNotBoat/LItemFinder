package dev.litemfinder.core.view;

import dev.litemfinder.core.model.ContainerId;
import dev.litemfinder.core.model.ContainerRecord;
import dev.litemfinder.core.model.ContainerType;
import dev.litemfinder.core.model.InventorySnapshot;
import dev.litemfinder.core.model.SlotSnapshot;
import dev.litemfinder.core.snapshot.NestedInventoryObservation;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;

/** Chooses one indexed path for storage with a provider-confirmed shared identity. */
public final class SharedNestedStorage {
    public static final String IDENTITY = "nestedStorageIdentity";
    private static final Comparator<Candidate> PREFERENCE = Comparator
            .comparing(Candidate::stale)
            .thenComparing(candidate -> candidate.snapshot().capturedAt(), Comparator.reverseOrder())
            .thenComparing(candidate -> !candidate.carried())
            .thenComparing(candidate -> candidate.snapshot().container().id());

    private SharedNestedStorage() { }

    public static boolean hasSharedStorage(InventorySnapshot root) {
        for (var slot : root.slots()) {
            var child = slot.nestedContainer().orElse(null);
            if (child == null) continue;
            if (identity(root.container(), slot.slot(), child.container()) != null || hasSharedStorage(child)) return true;
        }
        return false;
    }

    public static Set<ContainerId> suppressed(ContainerOverview overview) {
        var candidates = new PriorityQueue<>(PREFERENCE);
        var accepted = new HashSet<Key>();
        var suppressed = new HashSet<ContainerId>();
        for (var root : overview.roots()) {
            collect(root.container(), root.contents(), root.container().type().equals(ContainerType.PLAYER_INVENTORY),
                    false, candidates);
        }
        while (!candidates.isEmpty()) {
            var candidate = candidates.remove();
            var snapshot = candidate.snapshot();
            if (accepted.add(candidate.key())) {
                collect(snapshot.container(), snapshot.slots(), candidate.carried(), candidate.stale(), candidates);
            } else {
                suppressed.add(snapshot.container().id());
            }
        }
        return Set.copyOf(suppressed);
    }

    private static void collect(ContainerRecord parent, List<SlotSnapshot> slots, boolean carried, boolean parentStale,
                                PriorityQueue<Candidate> candidates) {
        for (var slot : slots) {
            var child = slot.nestedContainer().orElse(null);
            if (child == null) continue;
            var container = child.container();
            boolean stale = parentStale || NestedInventoryObservation.isHistorical(parent, slot.slot())
                    || container.metadata().containsKey(NestedInventoryObservation.RETAINED);
            String identity = identity(parent, slot.slot(), container);
            if (identity == null) {
                collect(container, child.slots(), carried, stale, candidates);
            } else {
                candidates.add(new Candidate(new Key(parent.location().scope(), identity), child, carried, stale));
            }
        }
    }

    private static String identity(ContainerRecord parent, int slot, ContainerRecord child) {
        return child.metadata().getOrDefault(IDENTITY,
                parent.metadata().get(NestedInventoryObservation.IDENTITY_PREFIX + slot));
    }

    private record Key(String scope, String identity) { }
    private record Candidate(Key key, InventorySnapshot snapshot, boolean carried, boolean stale) { }
}
