package dev.litemfinder.navigation.neoforge;

import dev.litemfinder.navigation.CollisionWalking;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;

import java.util.LinkedHashMap;
import java.util.Map;

/** Recent collision cells. The active world owns this cache and every hit checks its live state dependencies. */
final class ChunkCollisionCache {
    private static final int MAX_CHUNKS = 64;
    private static final int MAX_CELLS_PER_CHUNK = 512;

    private final LinkedHashMap<Long, LinkedHashMap<BlockPos, Sample>> chunks = new LinkedHashMap<>(16, .75f, true);

    Sample get(BlockPos pos) {
        var chunk = chunks.get(chunkKey(pos));
        return chunk == null ? null : chunk.get(pos);
    }

    void put(BlockPos pos, CollisionWalking.Cell cell, Map<BlockPos, BlockState> states) {
        var chunk = chunks.computeIfAbsent(chunkKey(pos), ignored -> new LinkedHashMap<>(16, .75f, true));
        chunk.put(pos, new Sample(cell, Map.copyOf(states)));
        if (chunk.size() > MAX_CELLS_PER_CHUNK) chunk.pollFirstEntry();
        if (chunks.size() > MAX_CHUNKS) chunks.pollFirstEntry();
    }

    void remove(BlockPos pos) {
        long key = chunkKey(pos);
        var chunk = chunks.get(key);
        if (chunk == null) return;
        chunk.remove(pos);
        if (chunk.isEmpty()) chunks.remove(key);
    }

    void clear() { chunks.clear(); }

    private static long chunkKey(BlockPos pos) { return ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4); }

    record Sample(CollisionWalking.Cell cell, Map<BlockPos, BlockState> states) { }
}
