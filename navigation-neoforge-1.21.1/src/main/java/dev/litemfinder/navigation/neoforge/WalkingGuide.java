package dev.litemfinder.navigation.neoforge;

import dev.litemfinder.navigation.Waypoint;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Retains a destination while the player walks and requests the next locally verified segment. */
final class WalkingGuide {
    private static final double ARRIVAL_DISTANCE = 1.0;
    private static final double REPLAN_DISTANCE = 3.0;
    private static final double ADVANCE_DISTANCE = 6.0;
    private static final int RETRY_TICKS = 100;

    private final Minecraft game;
    private final LocalNavigation navigation;
    private ClientLevel world;
    private List<Waypoint> stops = List.of();
    private List<Waypoint> path = List.of();
    private Waypoint lastOrigin;
    private LocalNavigation.Result result;
    private long request;
    private int ticks;
    private int lastAttempt;
    private CompletableFuture<LocalNavigation.Result> pending;
    private int pathIndex;

    WalkingGuide(Minecraft game, LocalNavigation navigation) {
        this.game = game;
        this.navigation = navigation;
    }

    boolean start(List<Waypoint> targets) {
        if (game.level == null || game.player == null || targets.isEmpty()) return false;
        var first = targets.getFirst();
        if (!game.level.dimension().location().toString().equals(first.dimension())
                || NavigationScopes.current(game).filter(first.scope()::equals).isEmpty()) return false;
        stop();
        world = game.level;
        stops = List.copyOf(targets);
        return true;
    }

    boolean stop() {
        boolean active = !stops.isEmpty();
        request++;
        world = null;
        stops = List.of();
        resetSegment();
        return active;
    }

    void tick() {
        if (stops.isEmpty()) return;
        if (game.level == null || game.level != world || game.player == null) {
            stop();
            return;
        }
        if (game.screen != null) {
            if (pending != null || result != null) {
                request++;
                resetSegment();
            }
            return;
        }
        ticks++;
        var target = stops.getFirst();
        var dimension = game.level.dimension().location().toString();
        if (!dimension.equals(target.dimension())) {
            stop();
            game.player.displayClientMessage(Component.translatable("litemnavigation.reason.other_dimension"), true);
            return;
        }

        var position = game.player.position();
        var origin = new Waypoint(target.scope(), dimension, position.x, position.y, position.z);
        if (result != null && result.revision() != navigation.revision()) {
            request++;
            resetSegment();
        }
        if (pending != null) return;
        double moved = lastOrigin == null ? Double.POSITIVE_INFINITY : origin.distanceTo(lastOrigin);

        if (!path.isEmpty()) {
            var end = path.getLast();
            double remaining = origin.distanceTo(end);
            if (result.verifiedStops() > 0 && remaining <= ARRIVAL_DISTANCE) {
                stops = stops.subList(1, stops.size());
                resetSegment();
                if (stops.isEmpty()) {
                    stop();
                    game.player.displayClientMessage(Component.translatable("litemnavigation.guide.arrived"), true);
                }
                return;
            }
            int closest = nearestPoint(origin, path);
            pathIndex = Math.max(0, closest - 1);
            boolean offRoute = origin.distanceTo(path.get(closest)) > REPLAN_DISTANCE;
            boolean nextSegment = result.verifiedStops() == 0 && remaining <= ADVANCE_DISTANCE
                    && (moved >= REPLAN_DISTANCE || remaining <= ARRIVAL_DISTANCE && ticks - lastAttempt >= RETRY_TICKS);
            if (!(offRoute && moved >= REPLAN_DISTANCE) && !nextSegment) return;
        } else if (moved < REPLAN_DISTANCE && ticks - lastAttempt < RETRY_TICKS) {
            return;
        }
        requestSegment(origin, target);
    }

    private void requestSegment(Waypoint origin, Waypoint target) {
        long id = ++request;
        lastOrigin = origin;
        lastAttempt = ticks;
        pending = navigation.routeToBlocks(origin, List.of(target)).toCompletableFuture();
        pending.whenComplete((resolved, failure) -> {
            if (id != request) return;
            pending = null;
            if (failure != null) return;
            if (resolved.reason() == LocalNavigation.Reason.WORLD_CHANGED) {
                lastOrigin = null;
                return;
            }
            result = resolved;
            pathIndex = 0;
            path = resolved.legs().isEmpty() ? List.of() : resolved.legs().getFirst().points();
        });
    }

    List<Waypoint> visiblePath() {
        return result != null && result.revision() == navigation.revision() && game.level == world
                ? path.subList(pathIndex, path.size()) : List.of();
    }

    Component status() {
        if (stops.isEmpty() || game.level != world) return Component.empty();
        var target = stops.getFirst();
        String key = pending != null || result == null ? "searching"
                : visiblePath().isEmpty() ? "waiting"
                : result.verifiedStops() > 0 ? "walking" : "segment";
        return Component.translatable("litemnavigation.guide." + key, (int) target.x(), (int) target.y(), (int) target.z());
    }

    private void resetSegment() {
        var previous = pending;
        pending = null;
        if (previous != null) previous.cancel(false);
        result = null;
        lastOrigin = null;
        pathIndex = 0;
        path = List.of();
    }

    private static int nearestPoint(Waypoint origin, List<Waypoint> points) {
        int closest = 0;
        double best = origin.distanceTo(points.getFirst());
        for (int index = 1; index < points.size(); index++) {
            double distance = origin.distanceTo(points.get(index));
            if (distance >= best) continue;
            closest = index;
            best = distance;
        }
        return closest;
    }
}
