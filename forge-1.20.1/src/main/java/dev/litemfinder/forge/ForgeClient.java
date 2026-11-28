package dev.litemfinder.forge;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.Command;
import com.mojang.logging.LogUtils;
import dev.litemfinder.core.persistence.SnapshotStorageCoordinator;
import dev.litemfinder.core.snapshot.RemovalEvidence;
import dev.litemfinder.core.view.AcquisitionDraft;
import dev.litemfinder.neoforge.client.DefaultItemFinderClientApi;
import dev.litemfinder.neoforge.client.gui.ClientDisplayConfig;
import dev.litemfinder.neoforge.client.gui.InventoryOverviewScreen;
import dev.litemfinder.neoforge.diagnostics.CaptureDiagnostics;
import dev.litemfinder.neoforge.identity.MinecraftScopeResolver;
import dev.litemfinder.neoforge.mapping.CachedItemTagResolver;
import dev.litemfinder.core.model.ContainerId;
import dev.litemfinder.core.model.InventorySnapshot;
import dev.litemfinder.core.model.WorldLocation;
import dev.litemfinder.storage.sqlite.SqliteSnapshotRepository;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.GameShuttingDownEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLPaths;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;

import java.util.HashSet;

final class ForgeClient {
    static final Logger LOGGER = LogUtils.getLogger();
    private final KeyMapping open = new KeyMapping("key.litemfinder.open_overview", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_O, "key.categories.litemfinder");
    private final SnapshotStorageCoordinator storage = new SnapshotStorageCoordinator(
            FMLPaths.CONFIGDIR.get().resolve("litemfinder/index"), SqliteSnapshotRepository::new,
            InventoryCapture::compatiblePrevious);
    private final CachedItemTagResolver tags = new CachedItemTagResolver();
    private final CaptureDiagnostics diagnostics = new CaptureDiagnostics();
    private final InventoryCapture capture = new InventoryCapture(storage, tags, diagnostics);
    private final DefaultItemFinderClientApi api = new DefaultItemFinderClientApi(storage, tags, diagnostics);
    private final MinecraftScopeResolver scopes = new MinecraftScopeResolver();
    private final AcquisitionDraft draft = new AcquisitionDraft();
    private final RemovalEvidence evidence = new RemovalEvidence();
    private ClientLevel level;
    private String scope;
    private long ticks;
    private boolean openRequested;

    static void register() {
        var client = new ForgeClient();
        ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, ClientDisplayConfig.SPEC);
        FMLJavaModLoadingContext.get().getModEventBus().addListener(client::keys);
        var events = MinecraftForge.EVENT_BUS;
        events.addListener(client::tick);
        events.addListener(client::interact);
        events.addListener(client::commands);
        events.addListener(client::logout);
        events.addListener(client::shutdown);
        LOGGER.info("LItem Finder Forge adapter initialized");
    }

    private void keys(RegisterKeyMappingsEvent event) {
        event.register(open);
    }

    private void commands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("litemfinder").then(Commands.literal("gui").executes(context -> {
            openRequested = true;
            return Command.SINGLE_SUCCESS;
        })));
    }

    private void interact(PlayerInteractEvent.RightClickBlock event) {
        var minecraft = Minecraft.getInstance();
        if (event.getLevel() == minecraft.level && event.getEntity() == minecraft.player) {
            capture.target(event.getPos().immutable(), ticks);
        }
    }

    private void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft minecraft = Minecraft.getInstance();
        while (open.consumeClick()) openRequested = true;
        if (minecraft.player == null || minecraft.level == null) return;
        if (level != minecraft.level) {
            level = minecraft.level;
            evidence.reset();
            capture.reset();
            scope = scopes.resolve(minecraft).orElse(null);
        }
        if (scope == null) return;
        ticks++;
        capture.tick(minecraft, scope, ticks);
        if (ticks % 10 == 0) observeRemoval();
        if (openRequested && minecraft.screen == null) {
            openRequested = false;
            minecraft.setScreen(new InventoryOverviewScreen(api, draft));
        }
    }

    private void observeRemoval() {
        var dimension = InventoryCapture.id(level.dimension().location());
        var observed = new HashSet<ContainerId>();
        for (InventorySnapshot snapshot : storage.currentIndex().rootSnapshots()) {
            if (!(snapshot.container().location() instanceof WorldLocation location)
                    || !scope.equals(location.scope()) || !dimension.equals(location.dimension())) continue;
            var pos = new BlockPos(location.x(), location.y(), location.z());
            var chunk = level.getChunk(pos.getX() >> 4, pos.getZ() >> 4, ChunkStatus.FULL, false);
            String expected = snapshot.container().metadata().get("minecraftBlock");
            if (!level.isInWorldBounds(pos) || !(chunk instanceof LevelChunk full)
                    || full instanceof EmptyLevelChunk || expected == null) continue;
            observed.add(snapshot.container().id());
            var state = full.getBlockState(pos);
            boolean matches = expected.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
            evidence.observe(snapshot.container().id(), full, expected, matches, state, ticks, 20)
                    .ifPresent(confirmation -> storage.removeCurrentScopeContainer(snapshot, confirmation)
                            .whenComplete((removed, failure) -> {
                                confirmation.finished();
                                if (failure != null) LOGGER.warn("Failed to remove indexed container {}", snapshot.container().id(), failure);
                                else if (Boolean.TRUE.equals(removed)) diagnostics.removed("block_missing_or_replaced");
                            }));
        }
        evidence.retainOnly(observed);
    }

    private void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        level = null;
        scope = null;
        openRequested = false;
        evidence.reset();
        capture.reset();
        draft.clear();
        tags.clear();
        storage.leaveScope();
    }

    private void shutdown(GameShuttingDownEvent event) {
        evidence.reset();
        storage.close();
    }

}
