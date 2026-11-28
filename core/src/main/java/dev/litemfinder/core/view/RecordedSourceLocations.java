package dev.litemfinder.core.view;

import dev.litemfinder.core.model.ContainerId;
import dev.litemfinder.core.model.WorldLocation;
import dev.litemfinder.core.model.WorldPosition;
import java.util.Collection;
import java.util.Comparator;
import java.util.Optional;
import java.util.List;
import java.util.Set;

/** Shared route targets for recorded item and fluid sources. Logical inventories have no world stop. */
public final class RecordedSourceLocations {
    private RecordedSourceLocations() { }
    public static Optional<WorldLocation> nearest(Collection<WorldLocation> locations, WorldPosition origin) {
        return locations.stream()
                .filter(location -> origin.scope().equals(location.scope()) && origin.dimension().equals(location.dimension()))
                .min(Comparator.comparingDouble(location -> distanceSquared(location, origin)));
    }

    private static double distanceSquared(WorldLocation location, WorldPosition origin) {
        double x = location.x() + 0.5 - origin.x();
        double y = location.y() + 0.5 - origin.y();
        double z = location.z() + 0.5 - origin.z();
        return x * x + y * y + z * z;
    }

    public static List<WorldLocation> resolve(ContainerOverview overview, Collection<ContainerId> targets) {
        Set<ContainerId> ids = Set.copyOf(targets);
        return overview.roots().stream().filter(row -> ids.contains(row.container().id()))
                .sorted(java.util.Comparator.comparing(row -> row.container().id()))
                .map(row -> row.container().location()).filter(WorldLocation.class::isInstance)
                .map(WorldLocation.class::cast).distinct().toList();
    }
}
