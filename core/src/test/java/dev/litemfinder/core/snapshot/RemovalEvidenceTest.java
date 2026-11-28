package dev.litemfinder.core.snapshot;

import dev.litemfinder.core.model.ContainerId;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RemovalEvidenceTest {
    private final RemovalEvidence evidence = new RemovalEvidence();
    private final ContainerId id = new ContainerId("chest");
    private final Object loadedChunk = new Object();

    @Test
    void requiresPositiveSightingAndSustainedChangeInTheSameLifetime() {
        assertTrue(evidence.observe(id, loadedChunk, "chest", false, "air", 40, 20).isEmpty());
        evidence.observe(id, loadedChunk, "chest", true, "chest", 50, 20);
        assertTrue(evidence.observe(id, loadedChunk, "chest", false, "air", 60, 20).isEmpty());
        assertTrue(evidence.observe(id, loadedChunk, "chest", false, "air", 79, 20).isEmpty());
        var confirmation = evidence.observe(id, loadedChunk, "chest", false, "air", 80, 20).orElseThrow();
        assertTrue(confirmation.getAsBoolean());
        assertTrue(evidence.observe(id, new Object(), "chest", false, "air", 90, 20).isEmpty());
        assertFalse(confirmation.getAsBoolean());
    }

    @Test
    void aDifferentMismatchRevokesAnAlreadyQueuedConfirmation() {
        evidence.observe(id, loadedChunk, "chest", true, "chest", 0, 20);
        evidence.observe(id, loadedChunk, "chest", false, "air", 10, 20);
        var first = evidence.observe(id, loadedChunk, "chest", false, "air", 30, 20).orElseThrow();
        assertTrue(evidence.observe(id, loadedChunk, "chest", false, "stone", 40, 20).isEmpty());
        assertFalse(first.getAsBoolean());
        var second = evidence.observe(id, loadedChunk, "chest", false, "stone", 60, 20).orElseThrow();
        evidence.reset();
        assertFalse(second.getAsBoolean());
    }
}
