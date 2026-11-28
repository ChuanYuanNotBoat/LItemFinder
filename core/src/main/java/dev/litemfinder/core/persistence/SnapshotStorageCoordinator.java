package dev.litemfinder.core.persistence;

import dev.litemfinder.core.index.InMemoryStorageIndex;
import dev.litemfinder.core.index.StorageIndex;
import dev.litemfinder.core.model.ContainerId;
import dev.litemfinder.core.model.InventorySnapshot;
import dev.litemfinder.core.snapshot.InventoryObservation;
import dev.litemfinder.core.snapshot.SnapshotMerger;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import static java.lang.System.Logger.Level.ERROR;
import static java.lang.System.Logger.Level.INFO;
import static java.lang.System.Logger.Level.WARNING;

/** Serializes immutable snapshots to one scope database without blocking the client tick. */
public class SnapshotStorageCoordinator implements AutoCloseable {

    public static final int DEFAULT_PENDING_CAPACITY = 128;
    public static final Duration DEFAULT_CLOSE_TIMEOUT = Duration.ofSeconds(3);

    private static final System.Logger LOGGER = System.getLogger(SnapshotStorageCoordinator.class.getName());

    private final Object pendingLock = new Object();
    private final Path indexDirectory;
    private final Function<Path, SnapshotRepository> openRepository;
    private final BiFunction<InventorySnapshot, InventorySnapshot, InventorySnapshot> compatiblePrevious;
    private final UnaryOperator<InventorySnapshot> sanitizePartial;
    private final LatestValueBuffer<ContainerId, PendingSnapshot> pending;
    private final ExecutorService executor;
    private final SnapshotIndexLoader indexLoader = new SnapshotIndexLoader();

    private volatile StorageIndex currentIndex = new InMemoryStorageIndex();
    private boolean drainScheduled;
    private boolean accepting = true;
    private final java.util.concurrent.atomic.AtomicInteger pendingPartial = new java.util.concurrent.atomic.AtomicInteger();

    // Accessed only by the storage executor.
    private String currentScope;
    private SnapshotRepository currentRepository;
    private SnapshotRepository removedRepository;

    public SnapshotStorageCoordinator(Path indexDirectory, Function<Path, SnapshotRepository> openRepository,
            BiFunction<InventorySnapshot, InventorySnapshot, InventorySnapshot> compatiblePrevious) {
        this(indexDirectory, DEFAULT_PENDING_CAPACITY, openRepository, compatiblePrevious, UnaryOperator.identity());
    }

    public SnapshotStorageCoordinator(Path indexDirectory, int pendingCapacity,
            Function<Path, SnapshotRepository> openRepository,
            BiFunction<InventorySnapshot, InventorySnapshot, InventorySnapshot> compatiblePrevious,
            UnaryOperator<InventorySnapshot> sanitizePartial) {
        this.openRepository = Objects.requireNonNull(openRepository);
        this.compatiblePrevious = Objects.requireNonNull(compatiblePrevious);
        this.sanitizePartial = Objects.requireNonNull(sanitizePartial);
        this.indexDirectory = Objects.requireNonNull(indexDirectory, "indexDirectory must not be null")
                .toAbsolutePath()
                .normalize();
        pending = new LatestValueBuffer<>(pendingCapacity);
        ThreadFactory threads = runnable -> {
            Thread thread = new Thread(runnable, "litemfinder-snapshot-storage");
            thread.setDaemon(true);
            return thread;
        };
        executor = Executors.newSingleThreadExecutor(threads);
    }

    public LatestValueBuffer.OfferResult submit(InventorySnapshot snapshot, boolean persistable) {
        Objects.requireNonNull(snapshot, "snapshot must not be null");
        String scope = snapshot.container().location().scope();
        synchronized (pendingLock) {
            if (!accepting) {
                return LatestValueBuffer.OfferResult.REJECTED_CAPACITY;
            }
            LatestValueBuffer.OfferResult result = pending.offer(
                    snapshot.container().id(),
                    new PendingSnapshot(scope, snapshot, persistable)
            );
            if (result != LatestValueBuffer.OfferResult.REJECTED_CAPACITY && !drainScheduled) {
                drainScheduled = true;
                executor.execute(this::drainPending);
            }
            return result;
        }
    }

    public StorageIndex currentIndex() {
        return currentIndex;
    }

    /** Partial pages must be applied in order; coalescing them would discard previously visible ranges. */
    public CompletableFuture<Boolean> submitPartial(InventorySnapshot observed, java.util.Set<Integer> covered, boolean complete) {
        covered = java.util.Set.copyOf(covered);
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        if (!isAccepting()) { result.complete(false); return result; }
        if (pendingPartial.incrementAndGet() > DEFAULT_PENDING_CAPACITY) {
            pendingPartial.decrementAndGet();
            result.complete(false);
            return result;
        }
        var range = covered;
        try {
            executor.execute(() -> {
                try {
                    ensureScope(observed.container().location().scope());
                    var previous = currentIndex.rootSnapshots().stream()
                            .filter(root -> root.container().id().equals(observed.container().id())).findFirst().orElse(null);
                    var merged = SnapshotMerger.merge(compatiblePrevious.apply(previous, observed),
                            new InventoryObservation(observed, range, complete)).map(sanitizePartial);
                    if (merged.isPresent()) {
                        currentRepository.save(merged.orElseThrow());
                        currentIndex.update(merged.orElseThrow());
                    }
                    result.complete(merged.isPresent());
                } catch (RuntimeException failure) { result.completeExceptionally(failure); }
                finally { pendingPartial.decrementAndGet(); }
            });
        } catch (RuntimeException failure) { pendingPartial.decrementAndGet(); result.completeExceptionally(failure); }
        return result;
    }

    /** Waits for all work already submitted by the caller to finish without closing the active scope. */
    public void flush() {
        if (!isAccepting()) {
            return;
        }
        awaitControl(() -> null, DEFAULT_CLOSE_TIMEOUT, "flush storage", null);
    }

    /** Drains current work and closes the active scope before the client leaves a world/server. */
    public void leaveScope() {
        if (!isAccepting()) {
            return;
        }
        awaitControl(() -> {
            closeCurrentScope();
            return null;
        }, DEFAULT_CLOSE_TIMEOUT, "leave scope", null);
    }

    /** Deletes all persisted and in-memory snapshots for the active scope. */
    public int clearCurrentScopeData() {
        if (!isAccepting()) {
            return -1;
        }
        return awaitControl(this::clearCurrentScopeDataOnExecutor,
                DEFAULT_CLOSE_TIMEOUT, "clear current scope data", -1);
    }

    /** Removes the observed snapshot only if it is still current after earlier writes finish. */
    public CompletableFuture<Boolean> removeCurrentScopeContainer(InventorySnapshot expectedSnapshot) {
        return removeCurrentScopeContainer(expectedSnapshot, () -> true);
    }

    /** The client can revoke physical removal evidence while this write waits behind other work. */
    public CompletableFuture<Boolean> removeCurrentScopeContainer(InventorySnapshot expectedSnapshot,
            java.util.function.BooleanSupplier evidenceValid) {
        Objects.requireNonNull(expectedSnapshot, "expectedSnapshot must not be null");
        Objects.requireNonNull(evidenceValid, "evidenceValid must not be null");
        if (!isAccepting()) {
            return CompletableFuture.completedFuture(false);
        }
        ContainerId containerId = expectedSnapshot.container().id();
        String expectedScope = expectedSnapshot.container().location().scope();
        CompletableFuture<Boolean> removed = new CompletableFuture<>();
        try {
            executor.execute(() -> {
                try {
                    boolean snapshotIsCurrent = expectedScope.equals(currentScope)
                            && currentIndex.rootSnapshots().stream().anyMatch(expectedSnapshot::equals);
                    if (!snapshotIsCurrent || !evidenceValid.getAsBoolean()) {
                        removed.complete(false);
                        return;
                    }
                    // Keep a complete recovery copy before any automatic physical deletion. If this write fails,
                    // abort removal; an unavailable recovery store must never turn into permanent data loss.
                    if (currentRepository != null) {
                        if (removedRepository == null) removedRepository = openRepository.apply(removedDatabaseFile(currentScope));
                        removedRepository.save(expectedSnapshot);
                    }
                    if (!evidenceValid.getAsBoolean()) { removed.complete(false); return; }
                    boolean repositoryRemoved = currentRepository != null && currentRepository.delete(containerId);
                    boolean indexRemoved = currentIndex.remove(containerId);
                    removed.complete(repositoryRemoved || indexRemoved);
                } catch (Throwable throwable) {
                    removed.completeExceptionally(throwable);
                }
            });
        } catch (RuntimeException exception) {
            removed.completeExceptionally(exception);
        }
        return removed;
    }

    @Override
    public void close() {
        synchronized (pendingLock) {
            if (!accepting) {
                return;
            }
            accepting = false;
        }
        awaitControl(() -> {
            closeCurrentScope();
            return null;
        }, DEFAULT_CLOSE_TIMEOUT, "shut down storage", null);
        executor.shutdown();
        try {
            if (!executor.awaitTermination(DEFAULT_CLOSE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }

    public Path databaseFile(String scope) {
        String prefix = "scope:v1:";
        if (!scope.startsWith(prefix)) {
            throw new IllegalArgumentException("unsupported scope format");
        }
        String hash = scope.substring(prefix.length());
        if (!hash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("scope hash must be lowercase SHA-256");
        }
        return indexDirectory.resolve(hash + ".db");
    }

    public Path removedDatabaseFile(String scope) {
        return indexDirectory.resolve("removed").resolve(databaseFile(scope).getFileName());
    }

    private void drainPending() {
        while (true) {
            Optional<LatestValueBuffer.PendingValue<ContainerId, PendingSnapshot>> next;
            synchronized (pendingLock) {
                next = pending.poll();
                if (next.isEmpty()) {
                    drainScheduled = false;
                    return;
                }
            }
            persist(next.orElseThrow().value());
        }
    }

    private void persist(PendingSnapshot pendingSnapshot) {
        try {
            ensureScope(pendingSnapshot.scope());
            InventorySnapshot snapshot = pendingSnapshot.snapshot();
            var previous = currentIndex.rootSnapshots().stream()
                    .filter(root -> root.container().id().equals(pendingSnapshot.snapshot().container().id()))
                    .findFirst().orElse(null);
            previous = compatiblePrevious.apply(previous, snapshot);
            if (SnapshotMerger.isOutdated(previous, snapshot)) return;
            snapshot = SnapshotMerger.retainUnavailable(snapshot, previous);
            if (pendingSnapshot.persistable()) {
                currentRepository.save(snapshot);
            }
            currentIndex.update(snapshot);
        } catch (RuntimeException exception) {
            LOGGER.log(ERROR, "Failed to store snapshot " + pendingSnapshot.snapshot().container().id()
                    + " in scope " + pendingSnapshot.scope(), exception);
        }
    }

    private void ensureScope(String scope) {
        if (scope.equals(currentScope)) {
            return;
        }
        closeCurrentScope();
        SnapshotRepository repository = openRepository.apply(databaseFile(scope));
        InMemoryStorageIndex restoredIndex = new InMemoryStorageIndex();
        int restored = indexLoader.load(repository, restoredIndex);
        currentRepository = repository;
        currentScope = scope;
        currentIndex = restoredIndex;
        LOGGER.log(INFO, "LItem Finder opened scope database and restored {0} root snapshots", restored);
    }

    private void closeCurrentScope() {
        if (removedRepository != null) {
            removedRepository.close();
            removedRepository = null;
        }
        if (currentRepository != null) {
            currentRepository.close();
        }
        currentRepository = null;
        currentScope = null;
        currentIndex = new InMemoryStorageIndex();
    }

    private int clearCurrentScopeDataOnExecutor() {
        if (currentRepository == null) {
            currentIndex = new InMemoryStorageIndex();
            return 0;
        }
        if (removedRepository == null && java.nio.file.Files.exists(removedDatabaseFile(currentScope))) {
            removedRepository = openRepository.apply(removedDatabaseFile(currentScope));
        }
        if (removedRepository != null) {
            for (var snapshot : removedRepository.findAll()) removedRepository.delete(snapshot.container().id());
        }
        var snapshots = currentRepository.findAll();
        for (InventorySnapshot snapshot : snapshots) {
            currentRepository.delete(snapshot.container().id());
        }
        currentIndex = new InMemoryStorageIndex();
        return snapshots.size();
    }

    private boolean isAccepting() {
        synchronized (pendingLock) {
            return accepting;
        }
    }

    private <T> T awaitControl(Supplier<T> action, Duration timeout, String description, T fallback) {
        CompletableFuture<T> completed = new CompletableFuture<>();
        try {
            executor.execute(() -> {
                try {
                    completed.complete(action.get());
                } catch (Throwable throwable) {
                    completed.completeExceptionally(throwable);
                }
            });
        } catch (RuntimeException exception) {
            LOGGER.log(ERROR, "Failed to schedule " + description, exception);
            return fallback;
        }
        try {
            return completed.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            LOGGER.log(WARNING, "Interrupted while attempting to " + description, exception);
        } catch (TimeoutException exception) {
            LOGGER.log(WARNING, "Timed out after {0} ms while attempting to {1}", timeout.toMillis(), description);
        } catch (ExecutionException exception) {
            LOGGER.log(ERROR, "Failed to " + description, exception.getCause());
        }
        return fallback;
    }

    private record PendingSnapshot(String scope, InventorySnapshot snapshot, boolean persistable) {

        private PendingSnapshot {
            Objects.requireNonNull(scope, "scope must not be null");
            Objects.requireNonNull(snapshot, "snapshot must not be null");
        }
    }
}
