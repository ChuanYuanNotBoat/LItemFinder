package dev.litemfinder.core.snapshot;

import dev.litemfinder.core.model.ContainerId;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Requires a positive sighting followed by a sustained change in the same observation lifetime. */
public final class RemovalEvidence {
    private final Map<ContainerId, Observation> observations = new HashMap<>();

    public Optional<Confirmation> observe(ContainerId id, Object lifetime, String expectedIdentity,
            boolean matches, Object state, long tick, int confirmationTicks) {
        Observation previous = observations.get(id);
        if (matches) {
            forget(id);
            observations.put(id, new Observation(lifetime, expectedIdentity));
            return Optional.empty();
        }
        if (previous == null || previous.lifetime != lifetime || !previous.expectedIdentity.equals(expectedIdentity)) {
            forget(id);
            return Optional.empty();
        }
        if (!Objects.equals(previous.changedState, state)) {
            if (previous.confirmation != null) previous.confirmation.invalidate();
            previous.confirmation = new Confirmation();
            previous.changedState = state;
            previous.changedSince = tick;
        }
        Confirmation confirmation = previous.confirmation;
        if (confirmation != null && tick - previous.changedSince >= confirmationTicks && !confirmation.pending) {
            confirmation.pending = true;
            return Optional.of(confirmation);
        }
        return Optional.empty();
    }

    public void forget(ContainerId id) {
        Observation previous = observations.remove(id);
        if (previous != null && previous.confirmation != null) previous.confirmation.invalidate();
    }

    public void retainOnly(Set<ContainerId> ids) {
        observations.entrySet().removeIf(entry -> {
            if (ids.contains(entry.getKey())) return false;
            Confirmation confirmation = entry.getValue().confirmation;
            if (confirmation != null) confirmation.invalidate();
            return true;
        });
    }

    public void reset() {
        retainOnly(Set.of());
    }

    public static final class Confirmation implements BooleanSupplier {
        private volatile boolean valid = true;
        private volatile boolean pending;

        private Confirmation() {}

        @Override public boolean getAsBoolean() { return valid; }
        public void finished() { pending = false; }
        private void invalidate() { valid = false; }
    }

    private static final class Observation {
        private final Object lifetime;
        private final String expectedIdentity;
        private Object changedState;
        private long changedSince;
        private Confirmation confirmation;

        private Observation(Object lifetime, String expectedIdentity) {
            this.lifetime = Objects.requireNonNull(lifetime);
            this.expectedIdentity = Objects.requireNonNull(expectedIdentity);
        }
    }
}
