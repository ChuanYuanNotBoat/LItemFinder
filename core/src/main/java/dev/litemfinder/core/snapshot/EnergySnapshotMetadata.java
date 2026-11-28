package dev.litemfinder.core.snapshot;

import dev.litemfinder.core.model.InventorySnapshot;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Forge Energy observations stored alongside existing inventory metadata. */
public final class EnergySnapshotMetadata {
    public static final int BLOCK = -1;
    private static final String PREFIX = "energy.";

    private EnergySnapshotMetadata() { }

    public record Reading(long stored, long capacity) {
        public Reading {
            if (stored < 0 || capacity <= 0 || stored > capacity) {
                throw new IllegalArgumentException("invalid energy reading");
            }
        }
    }

    public record Observation(Reading reading, Instant observedAt, boolean stale) { }

    public static void write(Map<String, String> metadata, int slot, Reading reading, Instant observedAt) {
        metadata.put(PREFIX + slot, encode(new Observation(reading, observedAt, false)));
    }

    public static void unavailable(Map<String, String> metadata, int slot) {
        metadata.put(PREFIX + slot, "unavailable");
    }

    public static Optional<Observation> read(Map<String, String> metadata, int slot) {
        String value = metadata.get(PREFIX + slot);
        if (value == null) return Optional.empty();
        String[] parts = value.split(",", -1);
        if (parts.length != 4) return Optional.empty();
        try {
            return Optional.of(new Observation(new Reading(Long.parseLong(parts[0]), Long.parseLong(parts[1])),
                    Instant.parse(parts[2]), Boolean.parseBoolean(parts[3])));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    static void merge(Map<String, String> metadata, InventorySnapshot previous, InventorySnapshot incoming,
                      Set<Integer> covered, boolean complete) {
        if (previous == null || !previous.container().id().equals(incoming.container().id())) return;
        Map<String, String> old = previous.container().metadata();
        Map<String, String> seen = incoming.container().metadata();
        // Observing item slots alone says nothing about the machine's own energy store.
        if (!seen.containsKey(PREFIX + BLOCK)) {
            if (old.containsKey(PREFIX + BLOCK)) metadata.put(PREFIX + BLOCK, old.get(PREFIX + BLOCK));
        } else if (read(seen, BLOCK).isEmpty()) {
            retain(metadata, old, BLOCK);
        }

        var before = previous.slots().stream().collect(Collectors.toMap(slot -> slot.slot(), slot -> slot.stack()));
        var after = incoming.slots().stream().collect(Collectors.toMap(slot -> slot.slot(), slot -> slot.stack()));
        for (var entry : before.entrySet()) {
            int slot = entry.getKey();
            String key = PREFIX + slot;
            if (!old.containsKey(key) || !complete && !covered.contains(slot)) continue;
            if (entry.getValue().equals(after.get(slot))) {
                if (read(seen, slot).isEmpty()) retain(metadata, old, slot);
            } else if (!seen.containsKey(key)) {
                metadata.remove(key);
            }
        }
    }

    private static void retain(Map<String, String> output, Map<String, String> old, int slot) {
        read(old, slot).ifPresent(prior -> output.put(PREFIX + slot,
                encode(new Observation(prior.reading(), prior.observedAt(), true))));
    }

    private static String encode(Observation value) {
        return value.reading().stored() + "," + value.reading().capacity() + "," + value.observedAt() + "," + value.stale();
    }
}
