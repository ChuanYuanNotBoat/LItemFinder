package dev.litemfinder.neoforge.capture;

import dev.litemfinder.core.model.*;
import dev.litemfinder.core.snapshot.EnergySnapshotMetadata;
import dev.litemfinder.neoforge.mapping.EnergyCapabilityReader;
import dev.litemfinder.neoforge.api.inventory.BlockFluidInventory;
import dev.litemfinder.neoforge.api.inventory.InventoryReadResult;
import dev.litemfinder.neoforge.identity.ContainerIdentityFactory;
import dev.litemfinder.neoforge.identity.MinecraftScopeResolver;
import dev.litemfinder.neoforge.mapping.FluidInventoryMetadata;
import dev.litemfinder.neoforge.mapping.MinecraftBlockStateMetadata;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;

/** At most one aimed target per five ticks. Failed/absent reads never emit or replace prior records. */
public final class ClientFluidInventoryCaptureCoordinator {
    private final MinecraftScopeResolver scopes = new MinecraftScopeResolver();
    private final Function<BlockEntity, Optional<BlockFluidInventory>> reader;
    private final Consumer<InventorySnapshot> sink;
    private final Map<ContainerId, Long> last = new LinkedHashMap<>();
    private Level level;
    private String scope;
    private int ticks;
    private EnergyObservation lastEnergy;
    private EnergyTarget energyTarget;
    public ClientFluidInventoryCaptureCoordinator(Consumer<InventorySnapshot> sink) { this(FluidInventoryAdapters::readBlock, sink); }
    ClientFluidInventoryCaptureCoordinator(Function<BlockEntity, Optional<BlockFluidInventory>> reader, Consumer<InventorySnapshot> sink) {
        this.reader = reader; this.sink = sink;
    }
    public void clientTick(Minecraft minecraft) {
        if (minecraft.level == null || minecraft.player == null) { reset(); return; }
        if (ticks++ % 5 != 0 || minecraft.screen != null || !(minecraft.hitResult instanceof BlockHitResult hit)
                || hit.getType() != HitResult.Type.BLOCK) return;
        scopes.resolve(minecraft).ifPresent(scope -> observe(scope, minecraft.level, hit.getBlockPos(), hit.getDirection()));
    }
    public Optional<EnergyTarget> aimedEnergy(Minecraft minecraft) {
        if (level == null || level != minecraft.level || energyTarget == null || minecraft.player == null
                || minecraft.screen != null || !(minecraft.hitResult instanceof BlockHitResult hit)
                || !energyTarget.matches(hit)) return Optional.empty();
        return Optional.of(energyTarget);
    }

    void observe(String scope, Level level, BlockPos position) {
        observe(scope, level, position, null);
    }

    void observe(String scope, Level level, BlockPos position, Direction face) {
        if (this.level != level || !scope.equals(this.scope)) { reset(); this.level = level; this.scope = scope; }
        energyTarget = null;
        if (!level.hasChunk(position.getX() >> 4, position.getZ() >> 4)) return;
        BlockEntity owner = level.getBlockEntity(position);
        if (owner == null || owner.isRemoved()) return;
        if (face != null) observeEnergy(scope, level, owner, face);
        Optional<BlockFluidInventory> result;
        try { result = reader.apply(owner); } catch (RuntimeException | LinkageError failure) { return; }
        if (result.isEmpty()) return;
        var read = result.orElseThrow();
        var canonical = read.position();
        if (!level.hasChunk(canonical.getX() >> 4, canonical.getZ() >> 4)) return;
        var canonicalOwner = level.getBlockEntity(canonical);
        if (canonicalOwner == null || canonicalOwner.isRemoved()) return;
        var state = level.getBlockState(canonical);
        var identity = ContainerIdentityFactory.block(scope, NamespacedId.parse(level.dimension().location().toString()),
                canonical.getX(), canonical.getY(), canonical.getZ(), read.containerType(),
                NamespacedId.parse(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString()));
        long signature = 31 * read.fluids().fingerprint() + state.hashCode() + System.identityHashCode(canonicalOwner);
        if (Objects.equals(last.get(identity.container().id()), signature)) return;
        var root = MinecraftBlockStateMetadata.withState(identity.container(), state);
        var metadata = new TreeMap<>(root.metadata());
        FluidInventoryMetadata.write(metadata, read.fluids(), level.registryAccess(), Instant.now());
        sink.accept(new InventorySnapshot(new ContainerRecord(root.id(), root.type(), root.location(), metadata),
                read.itemSlots(), Instant.now(), List.of()));
        last.put(root.id(), signature);
        if (last.size() > 64) last.remove(last.keySet().iterator().next());
    }
    private void observeEnergy(String scope, Level level, BlockEntity owner, Direction face) {
        var read = EnergyCapabilityReader.block(owner, face);
        if (read.state() != InventoryReadResult.State.UNSUPPORTED) {
            energyTarget = new EnergyTarget(owner.getBlockPos().immutable(), face, owner.getBlockState().getBlock(), read.value());
        }
        if (read.state() == InventoryReadResult.State.UNSUPPORTED
                && (lastEnergy == null || lastEnergy.owner() != owner)) return;
        var observation = new EnergyObservation(owner, read);
        if (observation.equals(lastEnergy)) return;

        var position = owner.getBlockPos();
        var state = owner.getBlockState();
        var block = NamespacedId.parse(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
        var identity = ContainerIdentityFactory.block(scope, NamespacedId.parse(level.dimension().location().toString()),
                position.getX(), position.getY(), position.getZ(), block, block);
        var root = MinecraftBlockStateMetadata.withState(identity.container(), state);
        var metadata = new TreeMap<>(root.metadata());
        var now = Instant.now();
        read.value().ifPresentOrElse(reading -> EnergySnapshotMetadata.write(metadata, EnergySnapshotMetadata.BLOCK, reading, now),
                () -> EnergySnapshotMetadata.unavailable(metadata, EnergySnapshotMetadata.BLOCK));
        sink.accept(new InventorySnapshot(new ContainerRecord(root.id(), root.type(), root.location(), metadata),
                0, now, List.of()));
        lastEnergy = observation;
    }

    public void reset() { last.clear(); lastEnergy = null; energyTarget = null; level = null; scope = null; ticks = 0; }

    public record EnergyTarget(BlockPos position, Direction face, Block block, Optional<EnergySnapshotMetadata.Reading> reading) {
        boolean matches(BlockHitResult hit) {
            return hit.getType() == HitResult.Type.BLOCK && position.equals(hit.getBlockPos()) && face == hit.getDirection();
        }
    }

    private record EnergyObservation(BlockEntity owner,
            InventoryReadResult<EnergySnapshotMetadata.Reading> read) { }
}
