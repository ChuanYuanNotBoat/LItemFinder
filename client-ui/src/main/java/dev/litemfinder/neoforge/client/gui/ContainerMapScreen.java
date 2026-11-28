package dev.litemfinder.neoforge.client.gui;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import dev.litemfinder.core.index.StorageEntry;
import dev.litemfinder.core.model.ContainerId;
import dev.litemfinder.core.model.FluidKey;
import dev.litemfinder.core.view.FluidOverview;
import dev.litemfinder.core.view.FluidQuantityFormat;
import dev.litemfinder.core.view.MapRoute;
import dev.litemfinder.core.view.RecordedSourceLocations;
import dev.litemfinder.core.view.RouteTransition;
import dev.litemfinder.core.view.NavigationSummary;
import dev.litemfinder.neoforge.client.navigation.NavigationSummaries;
import dev.litemfinder.neoforge.client.gui.map.RoutePresentation;
import net.minecraft.Util;
import dev.litemfinder.core.model.ItemKey;
import dev.litemfinder.core.model.NamespacedId;
import dev.litemfinder.core.model.WorldLocation;
import dev.litemfinder.core.model.WorldPosition;
import dev.litemfinder.core.search.SearchQuery;
import dev.litemfinder.neoforge.client.ItemFinderClientApi;
import dev.litemfinder.neoforge.client.gui.map.ContainerMap3DCamera;
import dev.litemfinder.core.view.ContainerRouteOptimizer;
import dev.litemfinder.neoforge.client.gui.map.ContainerVisualResolver;
import dev.litemfinder.neoforge.client.gui.map.ContainerSceneRenderer;
import dev.litemfinder.neoforge.client.gui.map.MapLineClipper;
import dev.litemfinder.neoforge.client.navigation.NavigationGateway;
import dev.litemfinder.core.view.AcquisitionDraft;
import dev.litemfinder.core.view.AcquisitionPlan;
import dev.litemfinder.core.view.ContainerOverview;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.locale.Language;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Full-screen container map backed by recorded container locations. */
public final class ContainerMapScreen extends InventoryScreen {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int HEADER = 48;
    private static final int FOOTER = 28;
    private static final int PANEL_WIDTH = 174;
    private static final double MIN_ZOOM = 0.05;
    private static final double MAX_ZOOM = 8.0;
    private static final double ICON_LOD_ZOOM = 2.0;
    private static final int LOCAL_RADIUS = 64;
    private static final int LOCAL_Y_RADIUS = 24;
    private static final double CLICK_DRAG_THRESHOLD = 4.0;
    private static final double MIN_GRID_STEP = 16.0;
    private static final double GRID_MIN_SCREEN_SPACING = 48.0;
    private static final double GRID_MAX_SCREEN_SPACING = 104.0;
    private static final double LOCAL_OUTLINE_EXPANSION = 1.0 / 64.0;

    private final Screen parent;
    private final ItemFinderClientApi api;
    private final AcquisitionDraft draft;
    private Set<ContainerId> explicitTargets;
    private boolean fluidView;
    private boolean itemSources;
    private Map<ContainerId, StorageEntry> itemSlots = Map.of();
    private Map<ContainerId, Long> itemCounts = Map.of();
    private Set<ContainerId> itemRouteRoots = Set.of();
    private FluidKey highlightedFluid;
    private ContainerId fluidRoot;
    private Map<ContainerId, FluidOverview> fluidsByRoot = Map.of();
    private final FluidVisualResolver fluidVisuals = new FluidVisualResolver();
    private Button itemsTab, fluidsTab;
    private final ContainerVisualResolver visualResolver = new ContainerVisualResolver();
    private final ContainerSceneRenderer sceneRenderer = new ContainerSceneRenderer();
    private final ContainerMap3DCamera localCamera = new ContainerMap3DCamera();
    private final java.util.Optional<NavigationGateway> navigation = NavigationGateway.discover();
    private ContainerOverview overview = new ContainerOverview(List.of());
    private Map<NamespacedId, List<ContainerOverview.RootRow>> rootsByDimension = Map.of();
    private Map<ContainerId, ContainerOverview.RootRow> rootsById = Map.of();
    private List<ContainerOverview.RootRow> logicalRoots = List.of();
    private Set<ContainerId> plannedRoots = Set.of();
    private Map<ItemKey, Long> plannedSelections = Map.of();
    private final Map<ContainerId, ContainerVisualResolver.ContainerBlockVisual> localVisuals = new HashMap<>();
    private AcquisitionPlan routePlan = new AcquisitionPlan(List.of(), Map.of());
    private NavigationGateway.Overlay navigationOverlay;
    private final RoutePresentation routePresentation = new RoutePresentation();
    private RouteTransition.Frame routeFrame = routePresentation.frame(0);
    private float routePartialTick;
    private net.minecraft.client.multiplayer.ClientLevel presentedLevel;
    private List<NamespacedId> dimensions = List.of();
    private NamespacedId dimension;
    private ContainerId selected;
    private NamespacedId highlightedItem;
    private Set<ContainerId> highlightedRoots = Set.of();
    private List<Hit> hits = List.of();
    private List<Hit> logicalHits = List.of();
    private EditBox searchBox;
    private Button dimensionButton;
    private Button modeButton;
    private Button lowerButton;
    private Button upperButton;
    private Button contentsButton;
    private Button playerContentsButton;
    private double playerMarkerX = Double.NaN, playerMarkerY = Double.NaN;
    private final ContainerItemTooltip playerTooltip = new ContainerItemTooltip();
    private Button groupButton;
    private List<ContainerOverview.GroupRow> storageGroups = List.of();
    private String storageGroup;
    private Set<ContainerId> storageGroupMembers = Set.of();
    private boolean localView;
    private boolean panning;
    private int localDragButton = -1;
    private double localPressX;
    private double localPressY;
    private double localDragDistance;
    private WorldLocation localAnchor;
    private boolean initializedView;
    private double centerX;
    private double centerZ;
    private double zoom = 1;
    private double gridStep = 64.0;
    private String searchText = "";
    private int layerY;
    private int ticks;
    private long navigationRequestId;
    private boolean providerFailureLogged;
    private long providerRevision = Long.MIN_VALUE;
    private boolean navigationPending;
    private boolean navigationFailed;
    private Button routeDetailsButton, routeRetryButton, routeGuideButton;
    private NavigationSummary summarySnapshot;
    private NavigationGateway.Overlay summaryOverlay;
    private List<WorldLocation> summaryStops = List.of();
    private ContainerOverview summaryOverview;
    private boolean summaryPending, summaryFailed;
    private Component summaryDestination = Component.empty();
    private List<FormattedCharSequence> summaryLines = List.of();
    private Language summaryLanguage;
    private int summaryWidth = -1, summaryScroll, footerHeight = FOOTER;
    private int lastNavigationTick = -200;
    private WorldPosition routeOrigin;
    private List<WorldLocation> orderedRouteStops = List.of();
    private List<WorldLocation> lastRouteSourceStops = List.of();
    private WorldPosition lastNavigationOrigin;
    private List<WorldLocation> lastNavigationStops = List.of();

    public ContainerMapScreen(Screen parent, ItemFinderClientApi api,
                              AcquisitionDraft draft, NamespacedId highlightedItem) {
        this(parent, api, draft, highlightedItem, Set.of(), null);
    }

    public static ContainerMapScreen forItem(Screen parent, ItemFinderClientApi api, NamespacedId item) {
        var map = new ContainerMapScreen(parent, api, new AcquisitionDraft(), Objects.requireNonNull(item));
        map.itemSources = true;
        map.searchText = item.toString();
        return map;
    }

    public static ContainerMapScreen forFluids(Screen parent, ItemFinderClientApi api, FluidKey fluid, ContainerId root) {
        var screen = new ContainerMapScreen(parent, api, new AcquisitionDraft(), null, Set.of(), null);
        screen.fluidView = true;
        screen.highlightedFluid = fluid;
        screen.fluidRoot = root;
        return screen;
    }

    private ContainerMapScreen(Screen parent, ItemFinderClientApi api, AcquisitionDraft draft,
                               NamespacedId highlightedItem, Set<ContainerId> targets, ContainerId focus) {
        super(Component.translatable("gui.litemfinder.map.title"));
        this.parent = Objects.requireNonNull(parent, "parent must not be null");
        this.api = Objects.requireNonNull(api, "api must not be null");
        this.draft = Objects.requireNonNull(draft, "draft must not be null");
        this.highlightedItem = highlightedItem;
        this.explicitTargets = Set.copyOf(targets);
        this.selected = focus;
    }

    @Override
    protected void init() {
        sceneRenderer.clear();
        itemsTab = addRenderableWidget(Button.builder(Component.translatable("gui.litemfinder.tabs.items"), ignored -> switchContent(false))
                .bounds(110, 3, 46, 20).build());
        fluidsTab = addRenderableWidget(Button.builder(Component.translatable("gui.litemfinder.tabs.fluids"), ignored -> switchContent(true))
                .bounds(160, 3, 46, 20).build());
        itemsTab.active = fluidView; fluidsTab.active = !fluidView;
        itemsTab.visible = !itemSources;
        fluidsTab.visible = !itemSources;
        int dimensionWidth = Math.min(124, Math.max(64, width / 4));
        int searchWidth = Math.max(40, width - dimensionWidth - 144);
        searchBox = addRenderableWidget(new EditBox(font, 12, 25, searchWidth, 18,
                Component.translatable("gui.litemfinder.map.search")));
        searchBox.setHint(Component.literal(font.plainSubstrByWidth(Component.translatable(fluidView
                ? "gui.litemfinder.fluids.search" : "gui.litemfinder.map.search").getString(), Math.max(1, searchWidth - 8))));
        searchBox.setMaxLength(120);
        searchBox.setValue(searchText);
        searchBox.setEditable(!itemSources);
        searchBox.setResponder(value -> {
            searchText = value;
            refreshHighlights();
            refreshNavigation();
        });
        dimensionButton = addRenderableWidget(Button.builder(Component.empty(), ignored -> cycleDimension())
                .bounds(20 + searchWidth, 24, dimensionWidth, 20).build());
        modeButton = addRenderableWidget(Button.builder(Component.empty(), ignored -> toggleMode())
                .bounds(width - 116, 24, 44, 20).build());
        lowerButton = addRenderableWidget(Button.builder(Component.literal("Y−"), ignored -> layerY--)
                .bounds(width - 100, 3, 41, 20).build());
        upperButton = addRenderableWidget(Button.builder(Component.literal("Y+"), ignored -> layerY++)
                .bounds(width - 55, 3, 41, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.litemfinder.back"), ignored -> onClose())
                .bounds(width - 64, 24, 52, 20).build());
        contentsButton = addRenderableWidget(Button.builder(
                        Component.translatable("gui.litemfinder.map.contents"), ignored -> openSelectedContents())
                .bounds(mapRight() + 6, HEADER + 112, PANEL_WIDTH - 18, 20).build());
        playerContentsButton = addRenderableWidget(Button.builder(Component.translatable("gui.litemfinder.player.open"),
                ignored -> openPlayerContents()).bounds(mapRight() + 6, HEADER + 24, PANEL_WIDTH - 18, 20).build());
        groupButton = addRenderableWidget(Button.builder(Component.empty(), ignored -> cycleStorageGroup())
                .bounds(mapRight() + 6, HEADER + 138, PANEL_WIDTH - 18, 20).build());
        routeDetailsButton = addRenderableWidget(Button.builder(Component.translatable("gui.litemfinder.navigation.details"),
                ignored -> minecraft.setScreen(new NavigationReportScreen(this, summarySnapshot, summaryDestination)))
                .bounds(12, height - 24, 140, 20).build());
        routeRetryButton = addRenderableWidget(Button.builder(Component.translatable("gui.litemfinder.navigation.retry"), ignored -> {
            invalidateNavigation();
            refreshNavigation();
        }).bounds(160, height - 24, 140, 20).build());
        routeGuideButton = addRenderableWidget(Button.builder(Component.translatable("gui.litemfinder.navigation.guide"),
                ignored -> startGuidance()).bounds(0, height - 24, 80, 20).build());
        routeGuideButton.visible = false;
        routeDetailsButton.visible = false;
        routeRetryButton.visible = false;
        refresh();
        updateButtons();
    }

    @Override
    public void tick() {
        super.tick();
        if (navigation.isPresent()) {
            try {
                long revision = navigation.orElseThrow().revision();
                if (providerRevision != Long.MIN_VALUE && providerRevision != revision) {
                    invalidateNavigation();
                    refreshNavigation();
                }
                providerRevision = revision;
            } catch (RuntimeException | LinkageError failedProvider) {
                invalidateNavigation();
                navigationFailed = true;
                logProviderFailure(failedProvider);
            }
        }
        if (++ticks % 40 == 0) {
            refresh();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        routePartialTick = partialTick;
        if (minecraft != null && presentedLevel != minecraft.level) {
            if (presentedLevel != null) invalidateNavigation();
            presentedLevel = minecraft.level;
        }
        long now = Util.getMillis();
        updateRoutePresentation(now);
        routeFrame = routePresentation.frame(now);
        prepareNavigationSummary();
        renderInventoryBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(0, 0, width, height, 0xF0101720);
        graphics.fill(0, 0, width, HEADER, 0xFF1C2834);
        graphics.drawString(font, title, 12, 8, 0xFFF2F4F6);
        int right = mapRight();
        graphics.fill(8, HEADER, right, mapBottom(), 0xFF17232C);
        graphics.enableScissor(8, HEADER, right, mapBottom());
        playerMarkerX = playerMarkerY = Double.NaN;
        if (localView) {
            renderLocal(graphics);
            renderPlayerPointer(graphics);
        } else {
            renderGrid(graphics);
            renderRoute(graphics);
            renderMapMarkers(graphics);
            renderPlayerPointer(graphics);
            renderMapCoordinates(graphics, mouseX, mouseY);
        }
        graphics.disableScissor();
        graphics.enableScissor(mapRight(), HEADER, width, mapBottom());
        renderPanel(graphics);
        graphics.disableScissor();
        graphics.fill(0, mapBottom(), width, height, 0xFF1C2834);
        if (!orderedRouteStops.isEmpty()) {
            renderNavigationSummary(graphics);
        } else {
            boolean actualRoute = navigationOverlay != null && !navigationOverlay.segments().isEmpty();
            boolean transitioning = !routeFrame.route().isEmpty() && routeFrame.opacity() < 1;
            String footer = Component.translatable(itemSources ? (highlightedRoots.isEmpty()
                    ? "gui.litemfinder.map.item_missing" : "gui.litemfinder.map.item_no_route")
                    : localView ? "gui.litemfinder.map.local_hint"
                    : navigationPending && actualRoute ? "gui.litemfinder.map.updating_hint"
                    : transitioning ? "gui.litemfinder.map.transition_hint"
                    : actualRoute && navigationOverlay.status() == NavigationGateway.Status.PARTIAL
                    ? "gui.litemfinder.map.partial_hint"
                    : actualRoute ? "gui.litemfinder.map.actual_hint" : "gui.litemfinder.map.overview_hint")
                    .getString();
            graphics.drawString(font, font.plainSubstrByWidth(footer, width - 24), 12,
                    height - 18, 0xFFB8C6D2);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        if (isPlayerHit(mouseX, mouseY)) {
            var row = playerRow();
            playerTooltip.render(graphics, font, width, height, mouseX, mouseY,
                    Component.translatable("gui.litemfinder.player.belongings"), "", 1, true,
                    row.map(dev.litemfinder.core.view.ContainerPreview::snapshot).orElse(null));
        }
    }

    private void renderGrid(GuiGraphics graphics) {
        int left = 8;
        int right = mapRight();
        int top = HEADER;
        int bottom = mapBottom();
        double step = stableGridStep();
        int firstX = (int) Math.floor((centerX - (mapCenterX() - left) / zoom) / step);
        int lastX = (int) Math.ceil((centerX + (right - mapCenterX()) / zoom) / step);
        for (int index = firstX; index <= lastX && index - firstX < 300; index++) {
            int x = stablePixel(screenX(index * step));
            graphics.vLine(x, top, bottom, 0xFF2C4151);
        }
        int firstZ = (int) Math.floor((centerZ - (mapCenterY() - top) / zoom) / step);
        int lastZ = (int) Math.ceil((centerZ + (bottom - mapCenterY()) / zoom) / step);
        for (int index = firstZ; index <= lastZ && index - firstZ < 300; index++) {
            int y = stablePixel(screenZ(index * step));
            graphics.hLine(left, right, y, 0xFF2C4151);
        }
    }

    private void renderMapCoordinates(GuiGraphics graphics, int mouseX, int mouseY) {
        int left = 8;
        int right = mapRight();
        int top = HEADER;
        int bottom = mapBottom();
        double step = stableGridStep();
        int firstX = (int) Math.floor((centerX - (mapCenterX() - left) / zoom) / step);
        int lastX = (int) Math.ceil((centerX + (right - mapCenterX()) / zoom) / step);
        int lastXLabelRight = Integer.MIN_VALUE;
        for (int index = firstX; index <= lastX && index - firstX < 300; index++) {
            int x = stablePixel(screenX(index * step));
            String label = "X " + Math.round(index * step);
            int labelWidth = font.width(label);
            int labelX = Math.max(left + 3, Math.min(x - labelWidth / 2, right - labelWidth - 3));
            if (x >= left && x <= right && labelX > lastXLabelRight + 6) {
                drawMapLabel(graphics, label, labelX, top + 3);
                lastXLabelRight = labelX + labelWidth;
            }
        }
        int firstZ = (int) Math.floor((centerZ - (mapCenterY() - top) / zoom) / step);
        int lastZ = (int) Math.ceil((centerZ + (bottom - mapCenterY()) / zoom) / step);
        int lastZLabelBottom = top + font.lineHeight + 7;
        for (int index = firstZ; index <= lastZ && index - firstZ < 300; index++) {
            int y = stablePixel(screenZ(index * step));
            String label = "Z " + Math.round(index * step);
            int labelY = y - font.lineHeight / 2;
            if (y >= top && y <= bottom && labelY > lastZLabelBottom + 4
                    && labelY + font.lineHeight < bottom - font.lineHeight - 6) {
                drawMapLabel(graphics, label, left + 4, labelY);
                lastZLabelBottom = labelY + font.lineHeight;
            }
        }
        if (mouseX >= left && mouseX < right && mouseY >= top && mouseY < bottom) {
            long cursorX = (long) Math.floor(centerX + (mouseX - mapCenterX()) / zoom);
            long cursorZ = (long) Math.floor(centerZ + (mouseY - mapCenterY()) / zoom);
            drawMapLabel(graphics, "X " + cursorX + "  ·  Z " + cursorZ,
                    left + 4, bottom - font.lineHeight - 4);
        }
    }

    private void drawMapLabel(GuiGraphics graphics, String label, int x, int y) {
        int labelWidth = font.width(label);
        graphics.fill(x - 2, y - 2, x + labelWidth + 2, y + font.lineHeight + 1, 0xC018242E);
        graphics.drawString(font, label, x, y, 0xFFD7E3EC, false);
    }

    /**
     * Keeps grid LOD stable while zooming. The old hard cutovers (16/64/256/1024) could
     * switch an entire grid level at once near a threshold, which looked like the grid was
     * shaking. Hysteresis keeps the current level until it is clearly too dense or sparse.
     */
    private double stableGridStep() {
        while (gridStep * zoom < GRID_MIN_SCREEN_SPACING) {
            gridStep *= 2.0;
        }
        while (gridStep > MIN_GRID_STEP && gridStep * zoom > GRID_MAX_SCREEN_SPACING) {
            gridStep /= 2.0;
        }
        return gridStep;
    }

    private static int stablePixel(double value) {
        return (int) Math.floor(value + 0.5);
    }

    private void renderMapMarkers(GuiGraphics graphics) {
        List<Hit> markers = new ArrayList<>();
        for (ContainerOverview.RootRow row : worldRoots()) {
            WorldLocation location = (WorldLocation) row.container().location();
            double x = screenX(location.x());
            double y = screenZ(location.z());
            if (x < -32 || x > mapRight() + 32 || y < HEADER - 32 || y > mapBottom() + 32) {
                continue;
            }
            int markerX = stablePixel(x);
            int markerY = stablePixel(y);
            boolean active = row.container().id().equals(selected);
            boolean highlighted = highlightedRoots.contains(row.container().id());
            int color = active ? 0xFFFFD36B : highlighted ? 0xFF72E7B2 : 0xFF8EB7D9;

            markers.add(renderOverviewContainerVisual(graphics, row, markerX, markerY, color));
            var fluids = visibleFluids(row.container().id());
            if (fluidView && !fluids.isEmpty() && explicitTargets.contains(row.container().id())) {
                fluidVisuals.resolve(fluids.get(0)).icon(graphics, markerX + 7, markerY - 8);
                if (active || zoom >= 1.5) drawMapLabel(graphics,
                        FluidQuantityFormat.display(fluids.get(0).amount()) + (fluids.size() > 1 ? " +" + (fluids.size() - 1) : ""),
                        markerX + 26, markerY - 2);
            }
        }
        hits = List.copyOf(markers);
    }

    private Hit renderOverviewContainerVisual(GuiGraphics graphics, ContainerOverview.RootRow row,
                                              int x, int y, int outlineColor) {
        var visual = cachedVisual(row);
        var bounds = visual.structure().bounds();
        float iconSize = zoom >= ICON_LOD_ZOOM
                ? (float) Math.max(8.0, Math.min(14.0, zoom * 1.6)) : 8.0F;
        int left = stablePixel(x + (bounds.minX - 0.5) * iconSize);
        int top = stablePixel(y + (bounds.minZ - 0.5) * iconSize);
        int right = stablePixel(x + (bounds.maxX - 0.5) * iconSize);
        int bottom = stablePixel(y + (bounds.maxZ - 0.5) * iconSize);
        if (zoom >= ICON_LOD_ZOOM && !visual.icon().isEmpty()) {
            float scale = iconSize / 16.0F;
            PoseStack pose = graphics.pose();
            for (var part : visual.structure().parts()) {
                pose.pushPose();
                pose.translate(x + part.offset().getX() * iconSize, y + part.offset().getZ() * iconSize, 120);
                pose.scale(scale, scale, 1.0F);
                graphics.renderItem(visual.icon(), -8, -8);
                pose.popPose();
            }
        } else {
            graphics.fill(left, top, right + 1, bottom + 1, outlineColor);
        }
        drawFrame(graphics, left, top, right, bottom, outlineColor);
        return new Hit(left - 3, top - 3, right + 4, bottom + 4, List.of(row));
    }

    private void updateRoutePresentation(long now) {
        try {
            routePresentation.update(playerOrigin(orderedRouteStops), orderedRouteStops, navigationOverlay, now);
        } catch (RuntimeException invalidRoute) {
            navigationOverlay = null;
            logProviderFailure(invalidRoute);
            routePresentation.update(playerOrigin(orderedRouteStops), orderedRouteStops, null, now);
        }
    }

    private void renderRoute(GuiGraphics graphics) {
        if (routeFrame.opacity() <= 0) return;
        var route = routeFrame.route();
        for (int segmentIndex = 0; segmentIndex < route.segments().size(); segmentIndex++) {
            var segment = route.segments().get(segmentIndex);
            int color = presentedRouteColor(segment.mode());
            for (int index = 1; index < segment.points().size(); index++) {
                WorldPosition from = routePoint(segmentIndex, index - 1);
                WorldPosition to = routePoint(segmentIndex, index);
                if (!MapRoute.sameSpace(from, to)) {
                    if (route.kind() == MapRoute.Kind.NAVIGATION && from.dimension().equals(dimension)) {
                        int x = (int) screenX(from.x());
                        int y = (int) screenZ(from.z());
                        graphics.fill(x - 5, y - 5, x + 6, y + 6, color);
                    }
                    continue;
                }
                if (to.dimension().equals(dimension)) {
                    drawDottedLine(graphics, screenX(from.x()), screenZ(from.z()),
                            screenX(to.x()), screenZ(to.z()), color, route.kind() == MapRoute.Kind.SCHEMATIC ? 7 : 2);
                }
            }
        }
    }

    private WorldPosition routePoint(int segment, int index) {
        WorldPosition point = routeFrame.point(segment, index);
        if (segment == 0 && index == 0 && routeFrame.route().followsPlayer()
                && minecraft != null && minecraft.player != null && minecraft.level != null) {
            var position = minecraft.player.getPosition(routePartialTick);
            WorldPosition live = new WorldPosition(point.scope(),
                    NamespacedId.parse(minecraft.level.dimension().location().toString()),
                    position.x, position.y, position.z);
            // Vanilla render interpolation follows ordinary motion. Teleports keep the outgoing path in place.
            if (MapRoute.near(point, live, 8)) return live;
        }
        return point;
    }

    private int presentedRouteColor(String mode) {
        int color = routeFrame.route().kind() == MapRoute.Kind.SCHEMATIC ? 0xFFEDC877 : routeColor(mode);
        return ((int) Math.round(255 * routeFrame.opacity()) << 24) | (color & 0xFFFFFF);
    }

    private void renderPlayerPointer(GuiGraphics graphics) {
        if (minecraft == null || minecraft.player == null || minecraft.level == null || dimension == null
                || !NamespacedId.parse(minecraft.level.dimension().location().toString()).equals(dimension)) {
            return;
        }
        double markerX = screenX(minecraft.player.getX()), markerY = screenZ(minecraft.player.getZ());
        if (localView) {
            if (localAnchor == null) return;
            var point = projectLocal(minecraft.player.getX(), minecraft.player.getY(), minecraft.player.getZ(), localAnchor);
            markerX = point.x(); markerY = point.y();
        }
        if (markerX < 8 || markerX >= mapRight() || markerY < HEADER || markerY >= mapBottom()) return;
        playerMarkerX = markerX; playerMarkerY = markerY;
        PoseStack pose = graphics.pose();
        pose.pushPose();
        pose.translate(markerX, markerY, 200);
        pose.mulPose(Axis.ZP.rotationDegrees(minecraft.player.getYRot()));
        InventoryGraphics.renderPlayerMarker(graphics, minecraft);
        pose.popPose();
    }

    private void renderLocal(GuiGraphics graphics) {
        WorldLocation anchor = localAnchor;
        if (anchor == null) {
            ContainerOverview.RootRow focus = selectedRow();
            if (focus == null || !(focus.container().location() instanceof WorldLocation world)) {
                hits = List.of();
                return;
            }
            anchor = world;
            localAnchor = world;
            localCamera.reset();
        }

        List<ContainerOverview.RootRow> rows = localRows(anchor);

        List<Hit> markers = new ArrayList<>();
        List<ContainerOverview.RootRow> visibleRows = new ArrayList<>();
        for (ContainerOverview.RootRow row : rows) {
            WorldLocation location = (WorldLocation) row.container().location();
            ProjectedBounds bounds = projectLocalBlock(location, anchor, cachedVisual(row));
            if (bounds.right() < 8 || bounds.left() > mapRight()
                    || bounds.bottom() < HEADER || bounds.top() > mapBottom()) {
                continue;
            }
            visibleRows.add(row);
            markers.add(new Hit((int) Math.floor(bounds.left()) - 3,
                    (int) Math.floor(bounds.top()) - 3,
                    (int) Math.ceil(bounds.right()) + 4,
                    (int) Math.ceil(bounds.bottom()) + 4, List.of(row)));
        }
        renderLocalScene(graphics, anchor, visibleRows, plannedRoots);
        hits = List.copyOf(markers);
        renderLocalRoute(graphics, anchor);
        graphics.drawString(font, Component.translatable("gui.litemfinder.map.y_layer", layerY),
                15, HEADER + 10, 0xFFFFD36B);
    }

    private void renderLocalScene(GuiGraphics graphics, WorldLocation anchor,
                                  List<ContainerOverview.RootRow> rows,
                                  Set<ContainerId> planRoots) {
        if (minecraft == null) {
            return;
        }
        PoseStack pose = graphics.pose();
        pose.pushPose();
        pose.translate(mapCenterX(), mapCenterY(), 300);
        float scale = localCamera.pixelsPerBlock();
        pose.scale(scale, -scale, scale);
        pose.mulPose(Axis.XP.rotationDegrees(localCamera.pitchDegrees()));
        pose.mulPose(Axis.YP.rotationDegrees(localCamera.yawDegrees()));
        pose.translate(-localCamera.focusX(), -localCamera.focusY(), -localCamera.focusZ());

        MultiBufferSource.BufferSource bufferSource = minecraft.renderBuffers().bufferSource();
        RenderSystem.enableDepthTest();
        for (ContainerOverview.RootRow row : rows) {
            WorldLocation location = (WorldLocation) row.container().location();
            var visual = cachedVisual(row);
            for (var part : visual.structure().parts()) {
                pose.pushPose();
                pose.translate(location.x() - anchor.x() + part.offset().getX(),
                        location.y() - anchor.y() + part.offset().getY(),
                        location.z() - anchor.z() + part.offset().getZ());
                try {
                    sceneRenderer.render(minecraft, part.state(), pose, bufferSource);
                } catch (RuntimeException renderFailure) {
                    LOGGER.debug("Could not render container block {} on map", visual.block(), renderFailure);
                }
                pose.popPose();
            }
        }

        VertexConsumer lines = bufferSource.getBuffer(RenderType.lines());
        for (ContainerOverview.RootRow row : rows) {
            WorldLocation location = (WorldLocation) row.container().location();
            int color = localOutlineColor(row, planRoots);
            var bounds = cachedVisual(row).structure().bounds();
            pose.pushPose();
            pose.translate(location.x() - anchor.x(), location.y() - anchor.y(), location.z() - anchor.z());
            LevelRenderer.renderLineBox(pose, lines,
                    bounds.minX - LOCAL_OUTLINE_EXPANSION, bounds.minY - LOCAL_OUTLINE_EXPANSION,
                    bounds.minZ - LOCAL_OUTLINE_EXPANSION,
                    bounds.maxX + LOCAL_OUTLINE_EXPANSION, bounds.maxY + LOCAL_OUTLINE_EXPANSION,
                    bounds.maxZ + LOCAL_OUTLINE_EXPANSION,
                    colorChannel(color, 16), colorChannel(color, 8), colorChannel(color, 0),
                    colorChannel(color, 24));
            pose.popPose();
        }
        bufferSource.endBatch();
        RenderSystem.disableDepthTest();
        pose.popPose();
    }

    private int localOutlineColor(ContainerOverview.RootRow row, Set<ContainerId> planRoots) {
        return row.container().id().equals(selected) ? 0xFFFFD36B
                : highlightedRoots.contains(row.container().id()) ? 0xFF72E7B2
                : planRoots.contains(row.container().id()) ? 0xFF74CDEB : 0xB08EB7D9;
    }

    private ContainerVisualResolver.ContainerBlockVisual cachedVisual(ContainerOverview.RootRow row) {
        return localVisuals.computeIfAbsent(row.container().id(), ignored -> visualResolver.resolve(row));
    }

    private ProjectedBounds projectLocalBlock(WorldLocation location, WorldLocation anchor,
                                              ContainerVisualResolver.ContainerBlockVisual visual) {
        double left = Double.POSITIVE_INFINITY;
        double top = Double.POSITIVE_INFINITY;
        double right = Double.NEGATIVE_INFINITY;
        double bottom = Double.NEGATIVE_INFINITY;
        var bounds = visual.structure().bounds();
        for (int corner = 0; corner < 8; corner++) {
            ContainerMap3DCamera.ProjectedPoint point = projectLocal(
                    location.x() + ((corner & 1) == 0 ? bounds.minX : bounds.maxX),
                    location.y() + ((corner & 2) == 0 ? bounds.minY : bounds.maxY),
                    location.z() + ((corner & 4) == 0 ? bounds.minZ : bounds.maxZ), anchor);
            left = Math.min(left, point.x());
            top = Math.min(top, point.y());
            right = Math.max(right, point.x());
            bottom = Math.max(bottom, point.y());
        }
        return new ProjectedBounds(left, top, right, bottom);
    }

    private static float colorChannel(int color, int shift) {
        return ((color >>> shift) & 0xFF) / 255.0F;
    }

    private List<ContainerOverview.RootRow> localRows(WorldLocation anchor) {
        return worldRoots().stream()
                .filter(row -> {
                    WorldLocation location = (WorldLocation) row.container().location();
                    return Math.abs(location.x() - anchor.x()) <= LOCAL_RADIUS
                            && Math.abs(location.z() - anchor.z()) <= LOCAL_RADIUS
                            && Math.abs(location.y() - layerY) <= LOCAL_Y_RADIUS;
                })
                .toList();
    }

    private ContainerMap3DCamera.ProjectedPoint projectLocal(double worldX, double worldY, double worldZ,
                                                              WorldLocation anchor) {
        return localCamera.project(worldX - anchor.x(), worldY - anchor.y(), worldZ - anchor.z(),
                mapCenterX(), mapCenterY());
    }

    private void renderLocalRoute(GuiGraphics graphics, WorldLocation anchor) {
        if (routeFrame.opacity() <= 0) return;
        var route = routeFrame.route();
        for (int segmentIndex = 0; segmentIndex < route.segments().size(); segmentIndex++) {
            var segment = route.segments().get(segmentIndex);
            for (int index = 1; index < segment.points().size(); index++) {
                WorldPosition from = routePoint(segmentIndex, index - 1);
                WorldPosition to = routePoint(segmentIndex, index);
                if (!from.scope().equals(anchor.scope()) || !to.scope().equals(anchor.scope())
                        || !from.dimension().equals(anchor.dimension())
                        || !to.dimension().equals(anchor.dimension())
                        || !withinLocalView(from, anchor) || !withinLocalView(to, anchor)) continue;
                ContainerMap3DCamera.ProjectedPoint fromPoint = projectLocal(from.x(), from.y(), from.z(), anchor);
                ContainerMap3DCamera.ProjectedPoint toPoint = projectLocal(to.x(), to.y(), to.z(), anchor);
                drawDottedLine(graphics, fromPoint.x(), fromPoint.y(), toPoint.x(), toPoint.y(),
                        presentedRouteColor(segment.mode()), route.kind() == MapRoute.Kind.SCHEMATIC ? 7 : 2);
            }
        }
    }

    private boolean withinLocalView(WorldPosition point, WorldLocation anchor) {
        return Math.abs(point.x() - anchor.x()) <= LOCAL_RADIUS
                && Math.abs(point.z() - anchor.z()) <= LOCAL_RADIUS
                && Math.abs(point.y() - layerY) <= LOCAL_Y_RADIUS;
    }

    private static int routeColor(String mode) {
        return switch (mode) {
            case "RAIL" -> 0xFFEC8AC8;
            case "WATER_BOAT", "ICE_BOAT" -> 0xFF74CDEB;
            case "PORTAL" -> 0xFFB38CF2;
            default -> 0xFF72E7B2;
        };
    }

    private void renderPanel(GuiGraphics graphics) {
        int left = mapRight() + 6;
        graphics.fill(mapRight(), HEADER, width, mapBottom(), 0xFF202E3A);
        ContainerOverview.RootRow row = selectedRow();
        int y = HEADER + 9;
        graphics.drawString(font, Component.translatable("gui.litemfinder.map.details"),
                left, y, 0xFFF2F4F6);
        y += 19;
        playerContentsButton.visible = minecraft != null && minecraft.player != null && y + 22 < mapBottom();
        if (playerContentsButton.visible) {
            playerContentsButton.setX(left); playerContentsButton.setY(y);
            y += 26;
        }
        if (row != null) {
            if ("true".equals(row.container().metadata().get("recoveryIncomplete"))) {
                y = panelLine(graphics, Component.translatable("gui.litemfinder.contents.recovered").getString(), left, y, 0xFFFFD36B);
            }
            y = panelLine(graphics, row.container().type().id().toString(), left, y, 0xFFD8E7F2);
            if (row.container().location() instanceof WorldLocation world) {
                y = panelLine(graphics, world.dimension().toString(), left, y, 0xFFB8C6D2);
                y = panelLine(graphics, world.x() + ", " + world.y() + ", " + world.z(),
                        left, y, 0xFFFFD36B);
            } else {
                y = panelLine(graphics, Component.translatable("gui.litemfinder.plan.logical").getString(),
                        left, y, 0xFFB8C6D2);
            }
            y = panelLine(graphics, ("true".equals(row.container().metadata().get("recoveryCapacityUnknown"))
                    ? Component.translatable("gui.litemfinder.contents.unknown_capacity", row.occupiedSlots())
                    : Component.translatable("gui.litemfinder.map.slots", row.occupiedSlots(), row.slots())).getString(), left, y, 0xFFB8C6D2);
            if (itemSources && itemCounts.containsKey(row.container().id())) {
                y = panelLine(graphics, Component.translatable("gui.litemfinder.map.item_amount", itemCounts.get(row.container().id()))
                        .getString(), left, y, 0xFF72E7B2);
            }
            y = panelLine(graphics, SnapshotTimeFormatter.format(row.observedAt()), left, y, 0xFFB8C6D2);
            var fluids = visibleFluids(row.container().id());
            for (int index = 0; index < Math.min(3, fluids.size()) && y + 90 < mapBottom(); index++) {
                var fluid = fluids.get(index);
                var visual = fluidVisuals.resolve(fluid);
                String amount = FluidQuantityFormat.display(fluid.amount());
                visual.icon(graphics, left, y);
                graphics.drawString(font, font.plainSubstrByWidth(visual.name(), Math.max(16, PANEL_WIDTH - 46 - font.width(amount))),
                        left + 20, y + 4, 0xFFE7EEF4);
                graphics.drawString(font, amount, width - 12 - font.width(amount), y + 4, 0xFFB9E3B7);
                y += 20;
            }
            contentsButton.visible = y + 21 < mapBottom();
            contentsButton.setX(left);
            contentsButton.setY(y + 1);
            y += 25;
        } else {
            y = panelLine(graphics, Component.translatable("gui.litemfinder.map.select").getString(),
                    left, y, 0xFFB8C6D2);
            contentsButton.visible = false;
        }
        int logicalY = Math.max(y + 10, HEADER + 121);
        groupButton.visible = !itemSources && !storageGroups.isEmpty() && logicalY + 22 < mapBottom();
        if (groupButton.visible) {
            groupButton.setX(left);
            groupButton.setY(logicalY);
            logicalY += 28;
        }
        graphics.drawString(font, Component.translatable("gui.litemfinder.map.logical"),
                left, logicalY, 0xFFF2F4F6);
        List<Hit> sidebar = new ArrayList<>();
        logicalY += 17;
        for (ContainerOverview.RootRow logical : logicalRoots) {
            if (itemSources && !highlightedRoots.contains(logical.container().id())) continue;
            if (logicalY + 14 >= mapBottom()) {
                break;
            }
            String label = (logical.container().type().equals(dev.litemfinder.core.model.ContainerType.PLAYER_INVENTORY)
                    ? Component.translatable("container.inventory").getString() : logical.container().type().id().path()) + " "
                    + (itemSources ? itemCounts.get(logical.container().id()) : logical.occupiedSlots());
            graphics.drawString(font, font.plainSubstrByWidth(label, PANEL_WIDTH - 18),
                    left, logicalY, logical.container().id().equals(selected) ? 0xFFFFD36B : 0xFFAED4E8);
            sidebar.add(new Hit(left, logicalY - 2, width - 8, logicalY + 12, List.of(logical)));
            logicalY += 17;
        }
        logicalHits = List.copyOf(sidebar);
    }

    private int panelLine(GuiGraphics graphics, String value, int x, int y, int color) {
        graphics.drawString(font, font.plainSubstrByWidth(value, PANEL_WIDTH - 18), x, y, color);
        return y + 16;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (mouseY < HEADER || mouseY >= mapBottom()) {
            return false;
        }
        if (button == 0) {
            for (Hit hit : logicalHits) {
                if (hit.contains(mouseX, mouseY)) {
                    selectRow(hit.rows().get(0));
                    return true;
                }
            }
        }
        if (mouseX >= mapRight()) {
            return false;
        }

        if (localView) {
            if (button == 0 || button == 1) {
                localDragButton = button;
                localPressX = mouseX;
                localPressY = mouseY;
                localDragDistance = 0;
                return true;
            }
            return false;
        }

        if (button != 0) {
            return false;
        }
        if (isPlayerHit(mouseX, mouseY)) { openPlayerContents(); return true; }
        List<Hit> clicked = hits.stream().filter(hit -> hit.contains(mouseX, mouseY)).toList();
        if (!clicked.isEmpty()) {
            int current = -1;
            for (int index = 0; index < clicked.size(); index++) {
                if (clicked.get(index).rows().get(0).container().id().equals(selected)) {
                    current = index;
                    break;
                }
            }
            ContainerOverview.RootRow target = clicked.get((current + 1) % clicked.size()).rows().get(0);
            selectRow(target);
            return true;
        }
        panning = true;
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (localView && button == localDragButton) {
            localDragDistance = Math.max(localDragDistance,
                    Math.hypot(mouseX - localPressX, mouseY - localPressY));
            if (button == 0) {
                localCamera.pan(dragX, dragY);
            } else if (button == 1) {
                localCamera.rotate(dragX, dragY);
            }
            return true;
        }
        if (!localView && button == 0 && panning) {
            centerX -= dragX / zoom;
            centerZ -= dragY / zoom;
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (localView && button == localDragButton) {
            if (button == 0 && localDragDistance <= CLICK_DRAG_THRESHOLD) {
                selectLocalHit(mouseX, mouseY);
            }
            localDragButton = -1;
            localDragDistance = 0;
            return true;
        }
        panning = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private void selectLocalHit(double mouseX, double mouseY) {
        if (isPlayerHit(mouseX, mouseY)) { openPlayerContents(); return; }
        Hit best = hits.stream()
                .filter(hit -> hit.contains(mouseX, mouseY))
                .min(Comparator.comparingDouble(hit -> hit.distanceSquared(mouseX, mouseY)))
                .orElse(null);
        if (best != null && !best.rows().isEmpty()) {
            selectRow(best.rows().get(0));
        }
    }

    private void selectRow(ContainerOverview.RootRow row) {
        selected = row.container().id();
        if ((!localView || itemSources) && row.container().location() instanceof WorldLocation world) layerY = world.y();
        if (itemSources) refreshNavigation();
    }

    @Override
    protected boolean scroll(double mouseX, double mouseY, double deltaX, double deltaY) {
        if (!orderedRouteStops.isEmpty() && mouseY >= mapBottom() && mouseY < height - 27 && deltaY != 0) {
            summaryScroll = Math.max(0, Math.min(summaryMaxScroll(), summaryScroll - (int) Math.signum(deltaY) * 22));
            return true;
        }
        if (mouseX < mapRight() && mouseY >= HEADER && mouseY < mapBottom() && deltaY != 0) {
            if (localView) {
                localCamera.zoom(deltaY);
            } else {
                double worldX = centerX + (mouseX - mapCenterX()) / zoom;
                double worldZ = centerZ + (mouseY - mapCenterY()) / zoom;
                zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom * Math.pow(1.2, deltaY)));
                centerX = worldX - (mouseX - mapCenterX()) / zoom;
                centerZ = worldZ - (mouseY - mapCenterY()) / zoom;
            }
            return true;
        }
        return super.scroll(mouseX, mouseY, deltaX, deltaY);
    }

    @Override
    public void onClose() {
        invalidateNavigation();
        localVisuals.clear();
        visualResolver.clear();
        sceneRenderer.clear();
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public void removed() {
        invalidateNavigation();
        super.removed();
    }

    private void invalidateNavigation() {
        navigationRequestId++;
        navigationPending = false;
        navigationFailed = false;
        navigationOverlay = null;
        lastNavigationOrigin = null;
        lastNavigationStops = List.of();
        lastNavigationTick = -200;
        routePresentation.clear();
    }

    private void refresh() {
        ContainerOverview updated = api.containerOverview();
        boolean inventoryChanged = !overview.equals(updated);
        if (inventoryChanged) {
            overview = updated;
            fluidsByRoot = FluidOverview.from(overview).byRoot();
            storageGroups = overview.groups();
            if (storageGroups.stream().noneMatch(group -> group.id().equals(storageGroup))) storageGroup = null;
            storageGroupMembers = storageGroups.stream().filter(group -> group.id().equals(storageGroup))
                    .findFirst().map(group -> Set.copyOf(group.members())).orElse(Set.of());
            cacheRootRows();
        }
        Map<ItemKey, Long> selections = draft.selections();
        if (inventoryChanged || !plannedSelections.equals(selections)) {
            // An empty acquisition draft needs no full inventory search.
            routePlan = selections.isEmpty()
                    ? new AcquisitionPlan(List.of(), Map.of()) : api.plan(selections);
            plannedSelections = selections;
            plannedRoots = routePlan.picks().stream().map(pick -> pick.source().rootContainer().id())
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
        }
        localVisuals.clear();
        if (inventoryChanged || itemSources && !initializedView) refreshHighlights();
        if (fluidView && selected == null) {
            selected = overview.roots().stream().filter(row -> explicitTargets.contains(row.container().id())
                    && row.container().location() instanceof WorldLocation).map(row -> row.container().id()).findFirst().orElse(null);
        }
        var availableDimensions = new java.util.TreeSet<>(rootsByDimension.keySet());
        if (minecraft != null && minecraft.level != null) availableDimensions.add(NamespacedId.parse(minecraft.level.dimension().location().toString()));
        dimensions = List.copyOf(availableDimensions);
        if (dimension == null || !dimensions.contains(dimension)) {
            NamespacedId playerDimension = minecraft != null && minecraft.level != null
                    ? NamespacedId.parse(minecraft.level.dimension().location().toString()) : null;
            dimension = playerDimension != null && dimensions.contains(playerDimension) ? playerDimension
                    : dimensions.isEmpty() ? null : dimensions.get(0);
            initializedView = false;
        }
        if (selected != null && selectedRow() == null) {
            selected = null;
            localView = false;
            localAnchor = null;
            localDragButton = -1;
        }
        if (itemSources && selected == null) {
            chooseItemSource();
        }
        refreshNavigation();
        if (!initializedView) {
            if (selectedRow() != null && selectedRow().container().location() instanceof WorldLocation focus) {
                dimension = focus.dimension();
                layerY = focus.y();
            }
            fitView();
            initializedView = true;
        }
        updateButtons();
    }

    private void chooseItemSource() {
        var candidates = RecordedSourceLocations.resolve(overview, itemRouteRoots);
        var origin = playerOrigin(candidates);
        if (origin != null && origin.dimension().equals(dimension)) {
            var nearest = RecordedSourceLocations.nearest(candidates, origin);
            if (nearest.isPresent()) {
                selected = rootsByDimension.getOrDefault(origin.dimension(), List.of()).stream()
                        .filter(row -> itemRouteRoots.contains(row.container().id())
                                && row.container().location().equals(nearest.orElseThrow()))
                        .map(row -> row.container().id()).findFirst().orElse(null);
            }
        }
        if (selected == null) {
            selected = logicalRoots.stream().filter(row -> highlightedRoots.contains(row.container().id()))
                    .map(row -> row.container().id()).findFirst().orElse(null);
        }
    }

    private void cacheRootRows() {
        Map<NamespacedId, List<ContainerOverview.RootRow>> byDimension = new HashMap<>();
        Map<ContainerId, ContainerOverview.RootRow> byId = new HashMap<>();
        List<ContainerOverview.RootRow> logical = new ArrayList<>();
        for (ContainerOverview.RootRow row : overview.roots()) {
            if (storageGroup != null && !storageGroupMembers.contains(row.container().id())) continue;
            byId.put(row.container().id(), row);
            if (row.container().location() instanceof WorldLocation world) {
                byDimension.computeIfAbsent(world.dimension(), ignored -> new ArrayList<>()).add(row);
            } else {
                logical.add(row);
            }
        }
        byDimension.replaceAll((key, rows) -> rows.stream()
                .sorted(Comparator.comparing(row -> row.container().id())).toList());
        rootsByDimension = Map.copyOf(byDimension);
        rootsById = Map.copyOf(byId);
        logicalRoots = List.copyOf(logical);
    }

    private void startGuidance() {
        if (minecraft == null || navigation.isEmpty()) return;
        try {
            if (navigation.orElseThrow().startGuidance(orderedRouteStops)) minecraft.setScreen(null);
        } catch (RuntimeException | LinkageError failure) {
            logProviderFailure(failure);
        }
    }

    private void refreshNavigation() {
        List<WorldLocation> sourceStops = sourceStops();
        WorldPosition originNow = playerOrigin(sourceStops);
        if (!Objects.equals(routeOrigin, originNow) || !lastRouteSourceStops.equals(sourceStops)) {
            routeOrigin = originNow;
            lastRouteSourceStops = sourceStops;
            orderedRouteStops = routeOrigin == null
                    ? sourceStops : ContainerRouteOptimizer.order(routeOrigin, sourceStops);
        }

        if (navigation.isPresent() && routeOrigin != null && !orderedRouteStops.isEmpty()) {
            WorldPosition origin = routeOrigin;
            List<WorldLocation> stops = orderedRouteStops;
            boolean changed = !stops.equals(lastNavigationStops)
                    || lastNavigationOrigin == null
                    || !origin.scope().equals(lastNavigationOrigin.scope())
                    || !origin.dimension().equals(lastNavigationOrigin.dimension())
                    || Math.abs(origin.x() - lastNavigationOrigin.x()) > 8
                    || Math.abs(origin.y() - lastNavigationOrigin.y()) > 8
                    || Math.abs(origin.z() - lastNavigationOrigin.z()) > 8;
            if ((!changed && navigationPending) || (!changed && ticks - lastNavigationTick < 200)) {
                return;
            }
            boolean samePlan = stops.equals(lastNavigationStops) && lastNavigationOrigin != null
                    && MapRoute.sameSpace(origin, lastNavigationOrigin);
            if (!samePlan) navigationOverlay = null;
            lastNavigationStops = stops;
            lastNavigationOrigin = origin;
            lastNavigationTick = ticks;
            navigationPending = true;
            navigationFailed = false;
            long requestId = ++navigationRequestId;
            var requestLevel = minecraft.level;
            try {
                navigation.orElseThrow().route(origin, stops).whenComplete((overlay, failure) ->
                        minecraft.execute(() -> {
                            if (requestId != navigationRequestId) {
                                return;
                            }
                            if (minecraft.screen != this || minecraft.level != requestLevel) {
                                invalidateNavigation();
                                return;
                            }
                            navigationPending = false;
                            if (failure != null) {
                                navigationOverlay = null;
                                navigationFailed = true;
                                logProviderFailure(failure);
                                return;
                            }
                            navigationOverlay = null;
                            if (overlay != null) {
                                try {
                                    NavigationSummaries.from(stops, overlay, true, false, false);
                                    if (!overlay.segments().isEmpty()) {
                                        RoutePresentation.navigation(origin, overlay);
                                    } else if (overlay.status() == NavigationGateway.Status.FOUND
                                            && overlay.report().verifiedStops() != stops.size()) {
                                        throw new IllegalArgumentException("an empty complete route needs explicit stop coverage");
                                    }
                                    navigationOverlay = overlay;
                                } catch (RuntimeException invalidRoute) {
                                    navigationFailed = true;
                                    logProviderFailure(invalidRoute);
                                }
                            } else navigationFailed = true;
                        }));
            } catch (RuntimeException | LinkageError failedProvider) {
                navigationPending = false;
                navigationOverlay = null;
                navigationFailed = true;
                logProviderFailure(failedProvider);
            }
            return;
        }
        navigationRequestId++;
        navigationPending = false;
        navigationFailed = false;
        navigationOverlay = null;
        lastNavigationStops = List.of();
        lastNavigationOrigin = null;
    }

    private void cycleStorageGroup() {
        int current = -1;
        for (int index = 0; index < storageGroups.size(); index++) if (storageGroups.get(index).id().equals(storageGroup)) current = index;
        int next = current + 1;
        storageGroup = next >= storageGroups.size() ? null : storageGroups.get(next).id();
        storageGroupMembers = storageGroup == null ? Set.of() : Set.copyOf(storageGroups.get(next).members());
        selected = null;
        initializedView = false;
        cacheRootRows();
        refresh();
    }

    private List<WorldLocation> sourceStops() {
        if (itemSources) {
            var row = selectedRow();
            if (row == null || !itemRouteRoots.contains(row.container().id())
                    || !(row.container().location() instanceof WorldLocation location)
                    || !location.dimension().equals(dimension)) return List.of();
            var origin = playerOrigin(List.of(location));
            return origin != null && origin.dimension().equals(location.dimension()) ? List.of(location) : List.of();
        }
        Set<ContainerId> targets = fluidView ? explicitTargets : plannedRoots;
        return RecordedSourceLocations.resolve(overview, targets);
    }

    private WorldPosition playerOrigin(List<WorldLocation> stops) {
        if (stops.isEmpty() || minecraft == null || minecraft.player == null || minecraft.level == null) {
            return null;
        }
        var player = minecraft.player.position();
        return new WorldPosition(stops.get(0).scope(),
                NamespacedId.parse(minecraft.level.dimension().location().toString()),
                player.x, player.y, player.z);
    }

    private void refreshHighlights() {
        if (searchBox == null) {
            return;
        }
        if (itemSources) {
            Map<ContainerId, Long> counts = new HashMap<>();
            Map<ContainerId, StorageEntry> slots = new HashMap<>();
            Set<ContainerId> routeRoots = new HashSet<>();
            for (var entry : api.findByItemId(highlightedItem).entries()) {
                var id = entry.rootContainer().id();
                counts.merge(id, entry.stack().count(), Math::addExact);
                slots.merge(id, entry, (before, after) -> before.historical() && !after.historical() ? after : before);
                if (!entry.historical()) routeRoots.add(id);
            }
            itemSlots = Map.copyOf(slots);
            itemCounts = Map.copyOf(counts);
            highlightedRoots = itemCounts.keySet();
            itemRouteRoots = Set.copyOf(routeRoots);
            if (selected != null && !highlightedRoots.contains(selected)) selected = null;
            return;
        }
        String query = searchBox.getValue().trim();
        if (fluidView) {
            String needle = query.toLowerCase(java.util.Locale.ROOT);
            explicitTargets = fluidsByRoot.entrySet().stream()
                    .filter(entry -> fluidRoot == null || fluidRoot.equals(entry.getKey()))
                    .filter(entry -> entry.getValue().rows().stream().anyMatch(row -> (highlightedFluid == null || highlightedFluid.equals(row.key()))
                            && (needle.isEmpty() || row.fluidId().contains(needle) || fluidVisuals.resolve(row).name().toLowerCase(java.util.Locale.ROOT).contains(needle))))
                    .map(Map.Entry::getKey).collect(java.util.stream.Collectors.toUnmodifiableSet());
            highlightedRoots = explicitTargets;
            return;
        }
        if (query.isEmpty() && highlightedItem == null) {
            highlightedRoots = Set.of();
            return;
        }
        Set<ContainerId> roots = new HashSet<>();
        if (query.isEmpty()) {
            api.findByItemId(highlightedItem).entries().forEach(entry ->
                    roots.add(entry.rootContainer().id()));
        } else {
            api.search(SearchQuery.all().withText(query)).results().forEach(result ->
                    result.entries().forEach(entry -> roots.add(entry.rootContainer().id())));
        }
        highlightedRoots = Set.copyOf(roots);
    }

    private void fitView() {
        List<ContainerOverview.RootRow> rows = worldRoots();
        if (!explicitTargets.isEmpty()) {
            var targets = rows.stream().filter(row -> explicitTargets.contains(row.container().id())).toList();
            if (!targets.isEmpty()) rows = targets;
        }
        if (rows.isEmpty()) {
            centerX = minecraft != null && minecraft.player != null ? minecraft.player.getX() : 0;
            centerZ = minecraft != null && minecraft.player != null ? minecraft.player.getZ() : 0;
            zoom = 1;
            return;
        }
        double minX = rows.stream().mapToDouble(row -> ((WorldLocation) row.container().location()).x())
                .min().orElse(0);
        double maxX = rows.stream().mapToDouble(row -> ((WorldLocation) row.container().location()).x())
                .max().orElse(0);
        double minZ = rows.stream().mapToDouble(row -> ((WorldLocation) row.container().location()).z())
                .min().orElse(0);
        double maxZ = rows.stream().mapToDouble(row -> ((WorldLocation) row.container().location()).z())
                .max().orElse(0);
        if (itemSources && minecraft != null && minecraft.level != null && minecraft.player != null
                && dimension != null && dimension.toString().equals(minecraft.level.dimension().location().toString())) {
            minX = Math.min(minX, minecraft.player.getX());
            maxX = Math.max(maxX, minecraft.player.getX());
            minZ = Math.min(minZ, minecraft.player.getZ());
            maxZ = Math.max(maxZ, minecraft.player.getZ());
        }
        centerX = (minX + maxX) / 2;
        centerZ = (minZ + maxZ) / 2;
        zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM,
                Math.min((mapRight() - 50.0) / Math.max(16, maxX - minX + 16),
                        (mapBottom() - HEADER - 40.0) / Math.max(16, maxZ - minZ + 16))));
    }

    private List<FluidOverview.Row> visibleFluids(ContainerId root) {
        var fluids = fluidsByRoot.get(root);
        if (fluids == null) return List.of();
        return fluids.rows().stream().filter(row -> !fluidView || highlightedFluid == null || highlightedFluid.equals(row.key())).toList();
    }

    private void switchContent(boolean showFluids) {
        fluidView = showFluids;
        if (!fluidView) explicitTargets = Set.of();
        itemsTab.active = fluidView; fluidsTab.active = !fluidView;
        searchBox.setHint(Component.translatable(fluidView ? "gui.litemfinder.fluids.search" : "gui.litemfinder.map.search"));
        refreshHighlights();
        initializedView = false;
        refresh();
    }

    private void cycleDimension() {
        if (dimensions.isEmpty()) {
            return;
        }
        dimension = dimensions.get((dimensions.indexOf(dimension) + 1) % dimensions.size());
        selected = null;
        localView = false;
        localAnchor = null;
        localDragButton = -1;
        if (itemSources) chooseItemSource();
        fitView();
        if (itemSources) refreshNavigation();
        updateButtons();
    }

    private void toggleMode() {
        if (!localView) {
            ContainerOverview.RootRow row = localEntryRow();
            if (row == null || !(row.container().location() instanceof WorldLocation world)) {
                return;
            }
            // Entering 3D must not require an earlier marker selection. Anchor the local scene
            // to the selected container when available, otherwise to the container nearest the
            // current 2D viewport centre. Selecting the anchor also makes the details panel
            // immediately useful and gives G3.2 a deterministic click/preview target.
            selected = row.container().id();
            layerY = world.y();
            localAnchor = world;
            localCamera.reset();
            localDragButton = -1;
            localDragDistance = 0;
        } else {
            localDragButton = -1;
            localDragDistance = 0;
        }
        localView = !localView;
        updateButtons();
    }

    private void openSelectedContents() {
        ContainerOverview.RootRow row = selectedRow();
        if (row != null && minecraft != null) {
            openContents(row.container().id());
        }
    }

    private void openContents(ContainerId root) {
        var match = itemSlots.get(root);
        minecraft.setScreen(match == null ? new ContainerContentsScreen(this, api, root, fluidView)
                : new ContainerContentsScreen(this, api, match));
    }

    private ContainerOverview.RootRow localEntryRow() {
        ContainerOverview.RootRow current = selectedRow();
        if (current != null && current.container().location() instanceof WorldLocation world
                && world.dimension().equals(dimension)) {
            return current;
        }
        return worldRoots().stream()
                .min(Comparator.comparingDouble(row -> {
                    WorldLocation world = (WorldLocation) row.container().location();
                    double dx = world.x() - centerX;
                    double dz = world.z() - centerZ;
                    return dx * dx + dz * dz;
                }))
                .orElse(null);
    }

    private void updateButtons() {
        if (dimensionButton == null || modeButton == null) {
            return;
        }
        dimensionButton.setMessage(dimension == null ? Component.translatable("gui.litemfinder.map.no_dimension")
                : Component.literal(dimension.path()));
        modeButton.setMessage(Component.literal(localView ? "2D" : "3D"));
        modeButton.active = localView || !worldRoots().isEmpty();
        lowerButton.visible = localView;
        upperButton.visible = localView;
        if (groupButton != null) {
            String name = storageGroups.stream().filter(group -> group.id().equals(storageGroup))
                    .findFirst().map(ContainerOverview.GroupRow::name)
                    .orElse(Component.translatable("gui.litemfinder.groups.all").getString());
            groupButton.setMessage(Component.translatable("gui.litemfinder.groups.select", name));
            groupButton.visible = !itemSources && !storageGroups.isEmpty();
        }
    }

    private List<ContainerOverview.RootRow> worldRoots() {
        if (dimension == null) return List.of();
        var roots = rootsByDimension.getOrDefault(dimension, List.of());
        return itemSources ? roots.stream().filter(row -> highlightedRoots.contains(row.container().id())).toList() : roots;
    }

    private ContainerOverview.RootRow selectedRow() {
        return selected == null ? null : rootsById.get(selected);
    }

    private Optional<ContainerOverview.RootRow> playerRow() {
        return minecraft == null || minecraft.player == null ? Optional.empty()
                : dev.litemfinder.core.view.ContainerPreview.player(overview, minecraft.player.getUUID());
    }
    private boolean isPlayerHit(double x, double y) {
        return x >= 8 && x < mapRight() && y >= HEADER && y < mapBottom()
                && Math.abs(x - playerMarkerX) <= 8 && Math.abs(y - playerMarkerY) <= 8;
    }
    private void openPlayerContents() {
        if (minecraft == null || minecraft.player == null) return;
        var id = playerRow().map(row -> row.container().id());
        if (id.isEmpty()) id = new dev.litemfinder.neoforge.identity.MinecraftScopeResolver().resolve(minecraft)
                .map(scope -> dev.litemfinder.neoforge.identity.ContainerIdentityFactory.playerInventory(scope, minecraft.player.getUUID()).container().id());
        id.ifPresent(root -> {
            if (itemSources) openContents(root);
            else minecraft.setScreen(new ContainerContentsScreen(this, api, root));
        });
    }

    private int mapRight() {
        return Math.max(110, width - PANEL_WIDTH - 8);
    }

    private int mapBottom() {
        return Math.max(HEADER + 1, height - footerHeight);
    }

    private void prepareNavigationSummary() {
        boolean changed = summarySnapshot == null || summaryOverlay != navigationOverlay
                || !summaryStops.equals(orderedRouteStops) || summaryPending != navigationPending
                || summaryFailed != navigationFailed || summaryOverview != overview;
        if (changed) {
            summarySnapshot = NavigationSummaries.from(orderedRouteStops, navigationOverlay,
                    navigation.isPresent(), navigationPending, navigationFailed);
            summaryOverlay = navigationOverlay;
            summaryStops = orderedRouteStops;
            summaryPending = navigationPending;
            summaryFailed = navigationFailed;
            summaryOverview = overview;
            summaryDestination = destinationLabel();
        }
        if (changed || summaryWidth != width || summaryLanguage != Language.getInstance()) {
            List<FormattedCharSequence> wrapped = new ArrayList<>();
            for (Component paragraph : NavigationSummaryText.summary(summarySnapshot, summaryDestination)) {
                wrapped.addAll(font.split(paragraph, Math.max(1, width - 28)));
            }
            summaryLines = List.copyOf(wrapped);
            summaryWidth = width;
            summaryLanguage = Language.getInstance();
            summaryScroll = 0;
        }
        footerHeight = orderedRouteStops.isEmpty() ? FOOTER
                : Math.min(Math.max(FOOTER, height - HEADER - 40), summaryLines.size() * (font.lineHeight + 2) + 36);
        routeDetailsButton.visible = !orderedRouteStops.isEmpty();
        routeRetryButton.visible = !orderedRouteStops.isEmpty();
        routeRetryButton.active = navigation.isPresent() && !navigationPending;
        routeGuideButton.visible = !orderedRouteStops.isEmpty() && navigation.isPresent()
                && navigation.orElseThrow().supportsGuidance();
        routeGuideButton.active = routeGuideButton.visible && routeOrigin != null
                && routeOrigin.dimension().equals(orderedRouteStops.get(0).dimension());
        int buttons = routeGuideButton.visible ? 3 : 2;
        int buttonWidth = Math.max(1, Math.min(160, (width - 24 - (buttons - 1) * 12) / buttons));
        routeGuideButton.setX(36 + buttonWidth * 2);
        routeGuideButton.setY(height - 24);
        routeGuideButton.setWidth(buttonWidth);
        routeDetailsButton.setX(12); routeDetailsButton.setY(height - 24); routeDetailsButton.setWidth(buttonWidth);
        routeRetryButton.setX(24 + buttonWidth); routeRetryButton.setY(height - 24); routeRetryButton.setWidth(buttonWidth);
        summaryScroll = Math.min(summaryScroll, summaryMaxScroll());
    }

    private Component destinationLabel() {
        if (!orderedRouteStops.isEmpty()) {
            var target = orderedRouteStops.get(0);
            var row = overview.roots().stream().filter(root -> root.container().location().equals(target)).findFirst();
            if (row.isPresent()) {
                String block = row.orElseThrow().container().metadata().get("minecraftBlock");
                if (block != null) {
                    var id = net.minecraft.resources.ResourceLocation.tryParse(block);
                    if (id != null && net.minecraft.core.registries.BuiltInRegistries.BLOCK.containsKey(id)) {
                        return net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(id).getName();
                    }
                }
            }
        }
        return Component.translatable("gui.litemfinder.navigation.container");
    }

    private void renderNavigationSummary(GuiGraphics graphics) {
        int top = mapBottom() + 6;
        graphics.enableScissor(8, top, width - 8, height - 28);
        for (int index = 0; index < summaryLines.size(); index++) {
            int y = top + index * (font.lineHeight + 2) - summaryScroll;
            if (y + font.lineHeight >= top && y < height - 28) graphics.drawString(font, summaryLines.get(index), 12, y, 0xFFD7E3EC);
        }
        graphics.disableScissor();
        if (summaryMaxScroll() > 0) {
            int area = Math.max(1, height - 28 - top);
            int thumb = Math.max(8, area * area / Math.max(area, summaryLines.size() * (font.lineHeight + 2)));
            int y = top + (area - thumb) * summaryScroll / summaryMaxScroll();
            graphics.fill(width - 6, y, width - 3, y + thumb, 0xFF8CAFC4);
        }
    }

    private int summaryMaxScroll() {
        return Math.max(0, summaryLines.size() * (font.lineHeight + 2) - Math.max(1, footerHeight - 34));
    }

    private double mapCenterX() {
        return (8 + mapRight()) / 2.0;
    }

    private double mapCenterY() {
        return (HEADER + mapBottom()) / 2.0;
    }

    private double screenX(double worldX) {
        return mapCenterX() + (worldX - centerX) * zoom;
    }

    private double screenZ(double worldZ) {
        return mapCenterY() + (worldZ - centerZ) * zoom;
    }

    private void logProviderFailure(Throwable failure) {
        if (!providerFailureLogged) {
            providerFailureLogged = true;
            LOGGER.warn("Optional navigation provider failed; showing schematic stops", failure);
        }
    }

    private static void drawFrame(GuiGraphics graphics, int left, int top, int right, int bottom, int color) {
        graphics.hLine(left, right, top, color);
        graphics.hLine(left, right, bottom, color);
        graphics.vLine(left, top, bottom, color);
        graphics.vLine(right, top, bottom, color);
    }

    private void drawDottedLine(GuiGraphics graphics, double x1, double y1, double x2, double y2,
                                       int color, int spacing) {
        var clipped = MapLineClipper.clip(x1, y1, x2, y2, 8, HEADER, mapRight(), mapBottom());
        if (clipped.isEmpty()) {
            return;
        }
        var line = clipped.orElseThrow();
        int steps = (int) Math.ceil(Math.max(Math.abs(line.x2() - line.x1()),
                Math.abs(line.y2() - line.y1())));
        if (steps == 0) {
            return;
        }
        for (int i = 0; i <= steps; i += spacing) {
            int x = (int) Math.round(line.x1() + (line.x2() - line.x1()) * (i / (double) steps));
            int y = (int) Math.round(line.y1() + (line.y2() - line.y1()) * (i / (double) steps));
            graphics.fill(x - 1, y - 1, x + 2, y + 2, color);
        }
    }

    private record Hit(int left, int top, int right, int bottom,
                       List<ContainerOverview.RootRow> rows) {

        private boolean contains(double x, double y) {
            return x >= left && x < right && y >= top && y < bottom;
        }

        private double distanceSquared(double x, double y) {
            double centerX = (left + right) * 0.5;
            double centerY = (top + bottom) * 0.5;
            double dx = x - centerX;
            double dy = y - centerY;
            return dx * dx + dy * dy;
        }
    }

    private record ProjectedBounds(double left, double top, double right, double bottom) {
    }
}
