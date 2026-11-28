package dev.litemfinder.neoforge.persistence;

import dev.litemfinder.storage.sqlite.SqliteSnapshotRepository;

import java.nio.file.Path;

/** Supplies the SQLite repository and native snapshot identity/layout policy to Core. */
public final class SnapshotStorageCoordinator extends dev.litemfinder.core.persistence.SnapshotStorageCoordinator {
    public SnapshotStorageCoordinator(Path indexDirectory) {
        this(indexDirectory, DEFAULT_PENDING_CAPACITY);
    }

    public SnapshotStorageCoordinator(Path indexDirectory, int pendingCapacity) {
        super(indexDirectory, pendingCapacity, SqliteSnapshotRepository::new,
                PartialSnapshotMerger::compatiblePrevious, PartialSnapshotMerger::sanitizeLayout);
    }
}
