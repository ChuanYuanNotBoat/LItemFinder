package dev.litemfinder.compatprobe;

import com.mojang.logging.LogUtils;
import dev.litemfinder.core.index.InMemoryStorageIndex;
import dev.litemfinder.core.model.ItemKey;
import dev.litemfinder.core.search.IndexedSearchEngine;
import dev.litemfinder.core.search.SearchResponse;
import dev.litemfinder.core.snapshot.SnapshotMerger;
import dev.litemfinder.core.view.AcquisitionPlan;
import dev.litemfinder.core.view.ContainerOverview;
import dev.litemfinder.core.view.EnergyOverview;
import dev.litemfinder.neoforge.api.inventory.BlockInventory;
import dev.litemfinder.neoforge.capture.BlockCaptureRequest;
import dev.litemfinder.neoforge.capture.MenuFingerprintCalculator;
import dev.litemfinder.neoforge.identity.ContainerIdentityFactory;
import dev.litemfinder.neoforge.mapping.CachedItemTagResolver;
import dev.litemfinder.neoforge.mapping.MenuSnapshotMapper;
import dev.litemfinder.neoforge.mapping.NestedItemContentsReader;
import dev.litemfinder.storage.sqlite.SqliteSnapshotRepository;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.energy.EnergyStorage;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class StandardCapabilityProbe {
    private static final String MOD = "litemfinder_compat_probe";
    private static final String CARRIER = "universal_carrier";
    private int count = 9;
    private int charge = 3400;
    private int itemLookups;

    StandardCapabilityProbe(IEventBus bus) {
        var items = DeferredRegister.createItems(MOD);
        var carrier = items.registerSimpleItem(CARRIER);
        items.register(bus);
        bus.addListener((RegisterCapabilitiesEvent event) -> {
            event.registerItem(Capabilities.ItemHandler.ITEM, (stack, context) -> {
                itemLookups++;
                var handler = new ItemStackHandler(2);
                if (count > 0) handler.setStackInSlot(1, new ItemStack(Items.IRON_INGOT, count));
                return handler;
            }, carrier);
            event.registerItem(Capabilities.EnergyStorage.ITEM,
                    (stack, context) -> new EnergyStorage(10000, 0, 0, charge), carrier);
        });
    }

    void verify() {
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var carrier = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(MOD, CARRIER)));
        var identity = ContainerIdentityFactory.playerInventory("standard-capability-probe", new UUID(0, 1));
        var reader = new NestedItemContentsReader();
        var calculator = new MenuFingerprintCalculator(reader);
        var mapper = new MenuSnapshotMapper(new CachedItemTagResolver(), reader);
        var inventory = new BlockInventory(MOD, List.of(carrier));
        var stacks = inventory.stacks();
        var sample = calculator.sample(Map.of(0, stacks.getFirst()), registries);
        var snapshot = mapper.map(new BlockCaptureRequest(identity, inventory, stacks, sample), registries, Instant.now());
        require(itemLookups == 1, "fingerprinting and mapping did not share the item capability reading");

        ItemKey iron = ItemKey.parse("minecraft:iron_ingot");
        Path database = Path.of("compat-standard-capability-probe.db");
        try (var repository = new SqliteSnapshotRepository(database)) { repository.save(snapshot); }
        try (var repository = new SqliteSnapshotRepository(database)) {
            var restored = repository.find(snapshot.container().id()).orElseThrow();
            var index = new InMemoryStorageIndex();
            index.update(restored);
            var search = new IndexedSearchEngine(index).findExact(iron);
            require(search.totalCount() == count, "standard item capability did not reach search through SQLite");
            var plan = AcquisitionPlan.allocate(new SearchResponse(List.of(search)), Map.of(iron, 9L));
            require(plan.missing().isEmpty() && plan.picks().getFirst().source().path().hops().getFirst().parentSlot() == 0,
                    "standard item capability did not reach carried retrieval");
            var energy = EnergyOverview.from(ContainerOverview.from(List.of(restored)));
            require(energy.sources().getFirst().observation().reading().stored() == charge,
                    "Forge Energy observation did not round-trip");

            count = 0;
            charge = 0;
            var emptySample = calculator.sample(Map.of(0, stacks.getFirst()), registries);
            require(!sample.fingerprint().equals(emptySample.fingerprint()), "capability changes were not detected");
            var empty = mapper.map(new BlockCaptureRequest(identity, inventory, stacks, emptySample), registries, Instant.now());
            var retained = SnapshotMerger.retainUnavailable(empty, restored);
            index.update(retained);
            require(EnergyOverview.from(ContainerOverview.from(List.of(retained))).sources().getFirst().stale(),
                    "unknown zero energy erased the last observation");
            require(new IndexedSearchEngine(index).findExact(iron).entries().getFirst().historical(),
                    "default-empty item capability erased its last observation");
            require(repository.delete(snapshot.container().id()), "standard capability probe record cleanup failed");
        }
        LogUtils.getLogger().info("STANDARD CAPABILITY PROBE PASSED: ItemHandler, Forge Energy, SQLite, search and carried retrieval");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
