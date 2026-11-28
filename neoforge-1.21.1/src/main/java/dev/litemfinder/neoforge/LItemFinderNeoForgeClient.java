package dev.litemfinder.neoforge;

import com.mojang.logging.LogUtils;
import com.mojang.blaze3d.platform.InputConstants;
import dev.litemfinder.neoforge.capture.ClientMenuCaptureCoordinator;
import dev.litemfinder.neoforge.capture.ClientBlockInventoryCaptureCoordinator;
import dev.litemfinder.neoforge.capture.BlockCaptureRequest;
import dev.litemfinder.neoforge.capture.CaptureReason;
import dev.litemfinder.neoforge.capture.ClientPlayerInventoryCaptureCoordinator;
import dev.litemfinder.neoforge.capture.MenuCaptureRequest;
import dev.litemfinder.neoforge.capture.MenuFingerprintCalculator;
import dev.litemfinder.neoforge.capture.RecentInteractionTracker;
import dev.litemfinder.neoforge.capture.VanillaMenuSlotPartitioner;
import dev.litemfinder.neoforge.client.DefaultItemFinderClientApi;
import dev.litemfinder.neoforge.client.ItemFinderClientApi;
import dev.litemfinder.neoforge.client.gui.AimedEnergyHud;
import dev.litemfinder.neoforge.client.gui.ClientDisplayConfig;
import dev.litemfinder.neoforge.client.gui.ContainerMapScreen;
import dev.litemfinder.neoforge.mapping.MinecraftIds;
import dev.litemfinder.neoforge.client.gui.InventoryOverviewScreen;
import dev.litemfinder.core.view.AcquisitionDraft;
import dev.litemfinder.neoforge.command.ClientDebugCommands;
import dev.litemfinder.neoforge.diagnostics.CaptureDiagnostics;
import dev.litemfinder.neoforge.identity.MinecraftContainerIdentityResolver;
import dev.litemfinder.neoforge.identity.MinecraftScopeResolver;
import dev.litemfinder.neoforge.lifecycle.BlockContainerRemovalMonitor;
import dev.litemfinder.neoforge.mapping.CachedItemTagResolver;
import dev.litemfinder.neoforge.mapping.MenuSnapshotMapper;
import dev.litemfinder.neoforge.mapping.NestedItemContentsReader;
import dev.litemfinder.neoforge.persistence.SnapshotStorageCoordinator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.InterModComms;
import net.neoforged.fml.config.ModConfig;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.InterModEnqueueEvent;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import org.slf4j.Logger;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;
import java.time.Instant;
import java.util.function.BiFunction;

/** NeoForge client entry point. Platform integration is added behind this boundary. */
@Mod(value = LItemFinderNeoForgeClient.MOD_ID, dist = Dist.CLIENT)
public final class LItemFinderNeoForgeClient {

    public static final String MOD_ID = "litemfinder";
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final KeyMapping OPEN_OVERVIEW = new KeyMapping(
            "key.litemfinder.open_overview",
            KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_O,
            "key.categories.litemfinder"
    );
    private static final KeyMapping FIND_ITEM = new KeyMapping(
            "key.litemfinder.find_item",
            KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_K,
            "key.categories.litemfinder"
    );
    private final CachedItemTagResolver itemTags = new CachedItemTagResolver();
    private final NestedItemContentsReader nestedContents = new NestedItemContentsReader();
    private final MenuSnapshotMapper snapshots = new MenuSnapshotMapper(itemTags, nestedContents);
    private final SnapshotStorageCoordinator storage;
    private final CaptureDiagnostics diagnostics = new CaptureDiagnostics();
    private final ItemFinderClientApi clientApi;
    private final AcquisitionDraft acquisitionDraft = new AcquisitionDraft();
    private final dev.litemfinder.neoforge.compat.InventoryPluginLoader plugins = new dev.litemfinder.neoforge.compat.InventoryPluginLoader();
    private final ClientDebugCommands commands;
    private final RecentInteractionTracker interactions;
    private final ClientMenuCaptureCoordinator captures;
    private final ClientPlayerInventoryCaptureCoordinator playerInventoryCaptures;
    private final dev.litemfinder.neoforge.capture.ClientTerminalCaptureCoordinator terminalCaptures;
    private final ClientBlockInventoryCaptureCoordinator blockInventoryCaptures;
    private final dev.litemfinder.neoforge.capture.ClientFluidInventoryCaptureCoordinator aimedFluids;
    private final BlockContainerRemovalMonitor removals;
    private boolean openOverviewRequested;

    public LItemFinderNeoForgeClient(IEventBus modEventBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, ClientDisplayConfig.SPEC);
        storage = new SnapshotStorageCoordinator(FMLPaths.CONFIGDIR.get().resolve("litemfinder/index"));
        clientApi = new DefaultItemFinderClientApi(storage, itemTags, diagnostics);
        commands = new ClientDebugCommands(clientApi, this::requestOverview, plugins::report, nestedContents);
        interactions = new RecentInteractionTracker(new MinecraftContainerIdentityResolver());
        captures = new ClientMenuCaptureCoordinator(
                new MinecraftScopeResolver(),
                interactions,
                new VanillaMenuSlotPartitioner(true),
                new MenuFingerprintCalculator(nestedContents),
                diagnostics,
                this::storeCapture
        );
        playerInventoryCaptures = new ClientPlayerInventoryCaptureCoordinator(
                new MinecraftScopeResolver(),
                new MinecraftContainerIdentityResolver(),
                new VanillaMenuSlotPartitioner(true),
                new MenuFingerprintCalculator(nestedContents),
                diagnostics,
                this::storeCapture
        );
        removals = new BlockContainerRemovalMonitor(storage, new MinecraftScopeResolver(), diagnostics);
        blockInventoryCaptures = new ClientBlockInventoryCaptureCoordinator(new MinecraftScopeResolver(),
                new MinecraftContainerIdentityResolver(), new MenuFingerprintCalculator(nestedContents), this::storeBlockCapture);
        terminalCaptures = new dev.litemfinder.neoforge.capture.ClientTerminalCaptureCoordinator(snapshots, storage);
        aimedFluids = new dev.litemfinder.neoforge.capture.ClientFluidInventoryCaptureCoordinator(snapshot ->
                storage.submitPartial(snapshot, java.util.Set.of(), false));
        modEventBus.addListener(this::registerReloadListeners);
        modEventBus.addListener(this::registerInventoryPlugins);
        modEventBus.addListener(this::registerKeyMappings);
        modEventBus.addListener(this::registerGuiLayers);
        modEventBus.addListener(this::publishFactoryLookup);
        NeoForge.EVENT_BUS.addListener(this::onClientLogout);
        NeoForge.EVENT_BUS.addListener(this::onClientTick);
        NeoForge.EVENT_BUS.addListener(this::onRegisterClientCommands);
        NeoForge.EVENT_BUS.addListener(this::onScreenOpening);
        NeoForge.EVENT_BUS.addListener(this::onScreenClosing);
        NeoForge.EVENT_BUS.addListener(this::onRightClickBlock);
        NeoForge.EVENT_BUS.addListener(this::onLeftClickBlock);
        NeoForge.EVENT_BUS.addListener(this::onEntityInteract);
        NeoForge.EVENT_BUS.addListener(this::onEntityInteractSpecific);
        NeoForge.EVENT_BUS.addListener(this::onGameShuttingDown);
        LOGGER.info("LItem Finder NeoForge adapter initialized");
        if (Boolean.getBoolean("litemfinder.m0.sqliteProbe")) {
            Path database = Path.of("litemfinder-m0-sqlite-probe.db");
            SqliteRuntimeProbe.verify(database);
            LOGGER.info("LItem Finder SQLite runtime probe passed (write, close, reopen, read, cleanup)");
        }
    }

    private void publishFactoryLookup(InterModEnqueueEvent event) {
        InterModComms.sendTo("factory_observability", "litemfinder:lookup_item_v1",
                () -> (BiFunction<Screen, ResourceLocation, Boolean>) this::openItemSources);
    }

    private boolean openItemSources(Screen parent, ResourceLocation item) {
        var game = Minecraft.getInstance();
        if (game.player == null || game.level == null || !BuiltInRegistries.ITEM.containsKey(item)) { return false; }
        openOverviewRequested = false;
        game.setScreen(ContainerMapScreen.forItem(parent, clientApi, MinecraftIds.toCore(item)));
        return true;
    }

    private void registerInventoryPlugins(net.neoforged.fml.event.lifecycle.FMLClientSetupEvent event) {
        event.enqueueWork(plugins::loadNeoForge);
    }

    private void registerReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) ignored -> {
            itemTags.clear();
            // Marshal live contents cache invalidation back to the client thread.
            Minecraft.getInstance().execute(nestedContents::clear);
        });
    }

    private void registerKeyMappings(RegisterKeyMappingsEvent event) {
        event.register(OPEN_OVERVIEW);
        event.register(FIND_ITEM);
    }

    private void registerGuiLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.CROSSHAIR, ResourceLocation.fromNamespaceAndPath(MOD_ID, "aimed_energy"),
                (graphics, deltaTracker) -> {
                    var game = Minecraft.getInstance();
                    aimedFluids.aimedEnergy(game).ifPresent(target -> AimedEnergyHud.render(game, graphics, target, FIND_ITEM));
                });
    }

    private void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        terminalCaptures.close();
        playerInventoryCaptures.close();
        captures.close();
        itemTags.clear();
        nestedContents.clear();
        captures.reset();
        playerInventoryCaptures.reset();
        blockInventoryCaptures.reset();
        aimedFluids.reset();
        removals.reset();
        acquisitionDraft.clear();
        openOverviewRequested = false;
        storage.leaveScope();
    }

    private void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        while (OPEN_OVERVIEW.consumeClick()) {
            requestOverview();
        }
        captures.clientTick(minecraft);
        terminalCaptures.clientTick(minecraft);
        playerInventoryCaptures.clientTick(minecraft);
        blockInventoryCaptures.clientTick(minecraft);
        aimedFluids.clientTick(minecraft);
        removals.clientTick(minecraft);
        boolean findRequested = false;
        while (FIND_ITEM.consumeClick()) findRequested = true;
        if (findRequested && minecraft.screen == null && minecraft.player != null && !minecraft.player.isSpectator()) {
            findItem(minecraft);
        }
        if (openOverviewRequested && minecraft.player != null && minecraft.screen == null) {
            openOverviewRequested = false;
            minecraft.setScreen(new InventoryOverviewScreen(clientApi, acquisitionDraft));
        }
    }

    private void findItem(Minecraft game) {
        var item = aimedFluids.aimedEnergy(game).map(target -> target.block().asItem())
                .orElseGet(() -> game.player.getMainHandItem().getItem());
        if (item == Items.AIR) {
            game.player.displayClientMessage(Component.translatable("gui.litemfinder.energy.no_item"), true);
            return;
        }
        var id = MinecraftIds.toCore(BuiltInRegistries.ITEM.getKey(item));
        openOverviewRequested = false;
        game.setScreen(new InventoryOverviewScreen(clientApi, acquisitionDraft, id).itemSources(id));
    }

    private void requestOverview() {
        openOverviewRequested = true;
    }

    private void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        commands.register(event);
    }

    private void onScreenOpening(ScreenEvent.Opening event) {
        terminalCaptures.screenOpened(event.getScreen(), Minecraft.getInstance());
        captures.screenOpened(event.getScreen(), Minecraft.getInstance());
    }

    private void onScreenClosing(ScreenEvent.Closing event) {
        terminalCaptures.screenClosed(event.getScreen());
        captures.screenClosed(event.getScreen());
    }

    private void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getLevel().isClientSide) {
            interactions.rememberBlock(event.getLevel(), event.getPos());
            blockInventoryCaptures.rememberBlock(event.getPos());
        }
    }

    private void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getLevel().isClientSide) {
            blockInventoryCaptures.rememberBlock(event.getPos());
        }
    }

    private void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (event.getLevel().isClientSide) {
            interactions.rememberEntity(event.getTarget());
        }
    }

    private void onEntityInteractSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        if (event.getLevel().isClientSide) {
            interactions.rememberEntity(event.getTarget());
        }
    }

    private void storeCapture(MenuCaptureRequest request) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return;
        }
        try {
            var snapshot = snapshots.map(request, minecraft.level.registryAccess(), Instant.now());
            var queued = storage.submit(snapshot, request.identity().persistable());
            LOGGER.debug(
                    "LItem Finder captured: reason={}, id={}, confidence={}, kind={}, slots={}, occupied={}, queued={}",
                    request.reason(),
                    request.identity().container().id(),
                    request.identity().confidence(),
                    request.partition().kind(),
                    request.fingerprint().slotCount(),
                    request.fingerprint().occupiedSlots(),
                    queued
            );
        } catch (RuntimeException exception) {
            LOGGER.error("Failed to map captured menu {}", request.identity().container().id(), exception);
        }
    }

    private void onGameShuttingDown(GameShuttingDownEvent event) {
        terminalCaptures.close();
        captures.close();
        playerInventoryCaptures.close();
        blockInventoryCaptures.reset();
        aimedFluids.reset();
        storage.close();
        plugins.close();
    }

    private void storeBlockCapture(BlockCaptureRequest request) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) return;
        try {
            var snapshot = snapshots.map(request, minecraft.level.registryAccess(), Instant.now());
            storage.submit(snapshot, request.identity().persistable());
            diagnostics.captured(CaptureReason.BLOCK_OBSERVED);
        } catch (RuntimeException exception) {
            LOGGER.error("Failed to map block inventory {}", request.identity().container().id(), exception);
        }
    }
}
