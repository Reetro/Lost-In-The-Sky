package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.EntityFilter;
import com.reetro.lostinthesky.ai.graph.GraphRunner;
import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.ai.graph.WorldRef;
import com.reetro.lostinthesky.ai.tree.Behavior;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.SubLevelHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Runs a controller, and is what graph nodes get to work with ({@link AiContext}). Decides nothing itself: what it does
 * is up to its graph, run by the controller's {@link GraphRunner} as {@link AiBehaviors#root}'s task. On any tick the
 * graph doesn't drive the vehicle (no graph, nothing under the root, or a node that doesn't move it) it holds still, so
 * the controls never stay where they were and carry it off.
 */
public final class AiBrain implements AiContext {
    private final AiControllerBlockEntity controller;
    final AiVehicle vehicle;
    private final Behavior<AiBrain> root = AiBehaviors.root(AiBehaviors.runGraph());
    /** Something drove the vehicle this tick. */
    private boolean drove;
    /** What happened on the last tick, for {@code /shipai}. */
    private String last = "nothing yet";
    private String lastDrive = "";
    /** What Align Gun did this tick, for {@code /shipai}. */
    private String lastAim = "";
    /** Switched on with the editor's On/Off button. */
    private boolean enabled;

    AiBrain(AiControllerBlockEntity controller, AiVehicle vehicle) {
        this.controller = controller;
        this.vehicle = vehicle;
    }

    void tick() {
        vehicle.update(level());
        root.tick(this);
        vehicle.output(level());
    }

    boolean isOn() {
        return enabled;
    }

    void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /** It's on a vehicle and has power and something to do. */
    boolean canRun() {
        return vehicle.isOnShip() && controller.isPowered() && enabled;
    }

    ServerLevel level() {
        return (ServerLevel) controller.getLevel();
    }

    BlockPos pos() {
        return controller.getBlockPos();
    }

    /** Tells whoever is watching routes why there's none. */
    void explain(String reason, Object... values) {
        last = reason;
        AiPathDebug.explain(level(), reason, values);
    }

    String lastReport() {
        return last;
    }

    /** How far players see what the ship's AI is up to. */
    private static final double TELL_DISTANCE = 32.0;

    /**
     * Shows players near the ship a message above their hotbar ({@code message.lost_in_the_sky.ai.<key>}). Repeated
     * messages go out once a second, so call it every tick for as long as it's true; "learned" goes out at once.
     */
    void tellNearby(String key, Object... values) {
        if (!key.equals("learned") && level().getGameTime() % 20 != 0) {
            return;
        }
        Vector3d at = vehicle.controllerPosition();
        Component message = Component.translatable("message.lost_in_the_sky.ai." + key, values);
        for (ServerPlayer player : level().players()) {
            if (!player.isSpectator() && player.distanceToSqr(at.x, at.y, at.z) <= TELL_DISTANCE * TELL_DISTANCE) {
                player.displayClientMessage(message, true);
            }
        }
    }

    /** Puts a line in the chat of players near it. */
    void announce(@Nullable Component message) {
        if (message == null) {
            return;
        }
        Vector3d at = vehicle.controllerPosition();
        for (ServerPlayer player : level().players()) {
            if (!player.isSpectator() && player.distanceToSqr(at.x, at.y, at.z) <= TELL_DISTANCE * TELL_DISTANCE) {
                player.sendSystemMessage(message);
            }
        }
    }

    /** Shows players near it how far testing has got (0 to 1), as a bar under the "testing controls" line; twice a second. */
    void showProgress(double progress, boolean now) {
        if (!now && level().getGameTime() % 10 != 0) {
            return;
        }
        Vector3d at = vehicle.controllerPosition();
        var payload = new com.reetro.lostinthesky.network.AiLearningPayload((float) progress);
        for (ServerPlayer player : level().players()) {
            if (!player.isSpectator() && player.distanceToSqr(at.x, at.y, at.z) <= TELL_DISTANCE * TELL_DISTANCE) {
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, payload);
            }
        }
    }

    /** Something saved has changed. */
    void changed() {
        controller.setChanged();
    }

    // ---------------------------------------------------------------- for nodes

    /** A tick of the controller's graph, holding still if it didn't drive. */
    void runGraph() {
        drove = false;
        lastDrive = "";
        lastAim = "";
        var status = controller.runner().tick(this);
        if (!drove) {
            vehicle.holdStill();
        }
        last = "graph " + status + (drove ? lastDrive : ", nothing drove it: held still") + lastAim;
    }

    /** Whatever the graph was doing stops; it starts from its root next time. */
    void stopGraph() {
        controller.runner().stop(this);
    }

    @Nullable
    @Override
    public GraphVariable variable(int index) {
        return controller.runner().variable(index);
    }

    @Override
    public void holdStill() {
        drove = true;
        vehicle.holdStill();
    }

    @Override
    public boolean driveTo(Vector3dc goal, double range, Vector3dc target) {
        drove = true;
        boolean there = vehicle.driveTo(level(), goal, range);
        Vector3d from = vehicle.controllerPosition();
        lastDrive = String.format(java.util.Locale.ROOT, ", driving to %.0f %.0f %.0f (%.0f blocks away, range %.0f)%s%s",
                goal.x(), goal.y(), goal.z(), from.distance(goal.x(), goal.y(), goal.z()), range, there ? ", there" : "",
                vehicle.noWay() ? ", no way found" : "");
        if (vehicle.planeFlyingNow()) {
            AiPathDebug.sendRoute(level(), pos(), from, vehicle.planeRoute(), vehicle.size());
        } else {
            AiPathDebug.send(level(), pos(), vehicle.navigator(), new Vector3d(target));
        }
        return there;
    }

    @Nullable
    @Override
    public Vector3dc locate(WorldRef ref) {
        return switch (ref.kind()) {
            case NOTHING -> null;
            case BLOCK -> {
                // A block on a ship is kept by where it is in its plot: find where that is in the world now.
                Vector3d center = new Vector3d(ref.x() + 0.5, ref.y() + 0.5, ref.z() + 0.5);
                SubLevel ship = Sable.HELPER.getContaining(level(), new BlockPos(ref.x(), ref.y(), ref.z()));
                yield ship == null ? center : ship.logicalPose().transformPosition(center);
            }
            case ENTITY -> {
                Entity entity = entity(ref);
                yield entity == null ? null : new Vector3d(entity.getX(), entity.getY(), entity.getZ());
            }
        };
    }

    /** At most this big each way, in blocks, so a typo can't search half the world. */
    private static final double MAX_SHAPE = 256.0;

    @Override
    public List<WorldRef> entitiesInside(boolean sphere, Vector3dc size, EntityFilter filter) {
        Vector3d center = vehicle.middlePosition();
        double rx = Math.clamp(Math.abs(size.x()), 0.0, MAX_SHAPE) / 2.0;
        double ry = Math.clamp(Math.abs(size.y()), 0.0, MAX_SHAPE) / 2.0;
        double rz = Math.clamp(Math.abs(size.z()), 0.0, MAX_SHAPE) / 2.0;
        CollisionDebug.show(level(), pos(), center, sphere, new Vector3d(rx * 2.0, ry * 2.0, rz * 2.0));
        if (rx <= 0.0 || ry <= 0.0 || rz <= 0.0) {
            return List.of();
        }
        AABB box = new AABB(center.x - rx, center.y - ry, center.z - rz, center.x + rx, center.y + ry, center.z + rz);
        if (filter == EntityFilter.VEHICLE) {
            return vehiclesInside(sphere, center, rx, ry, rz);
        }
        List<WorldRef> found = new ArrayList<>();
        for (LivingEntity entity : level().getEntitiesOfClass(LivingEntity.class, box, LivingEntity::isAlive)) {
            if (entity instanceof Player player && player.isSpectator() || !matches(entity, filter)) {
                continue;
            }
            if (sphere) {
                // Its middle, inside the (squashed) sphere.
                double dx = (entity.getX() - center.x) / rx;
                double dy = (entity.getY() + entity.getBbHeight() / 2.0 - center.y) / ry;
                double dz = (entity.getZ() - center.z) / rz;
                if (dx * dx + dy * dy + dz * dz > 1.0) {
                    continue;
                }
            }
            found.add(WorldRef.entity(entity.getUUID(), entity.getName().getString()));
        }
        return found;
    }

    /**
     * Other Sable sub-levels touching the shape (any part of one: the nearest point of its bounds), not this vehicle or
     * anything joined to it. Each is a block in the middle of its plot, which {@link #locate} follows as it moves.
     */
    private List<WorldRef> vehiclesInside(boolean sphere, Vector3d center, double rx, double ry, double rz) {
        SubLevel own = vehicle.subLevel();
        java.util.Collection<SubLevel> joined = own == null ? List.of() : SubLevelHelper.getConnectedChain(own);
        BoundingBox3d area = new BoundingBox3d(center.x - rx, center.y - ry, center.z - rz, center.x + rx, center.y + ry,
                center.z + rz);
        List<WorldRef> found = new ArrayList<>();
        for (SubLevel ship : Sable.HELPER.getAllIntersecting(level(), area)) {
            if (ship == own || joined.contains(ship) || ship.isRemoved() || !isVehicle(ship)) {
                continue;
            }
            BoundingBox3dc bounds = ship.boundingBox();
            if (sphere) {
                double dx = (Math.clamp(center.x, bounds.minX(), bounds.maxX()) - center.x) / rx;
                double dy = (Math.clamp(center.y, bounds.minY(), bounds.maxY()) - center.y) / ry;
                double dz = (Math.clamp(center.z, bounds.minZ(), bounds.maxZ()) - center.z) / rz;
                if (dx * dx + dy * dy + dz * dz > 1.0) {
                    continue;
                }
            }
            BoundingBox3ic plot = ship.getPlot().getBoundingBox();
            WorldRef middle = WorldRef.block((plot.minX() + plot.maxX()) / 2, (plot.minY() + plot.maxY()) / 2,
                    (plot.minZ() + plot.maxZ()) / 2);
            String name = ship.getName();
            found.add(name == null || name.isBlank() ? middle
                    : new WorldRef(WorldRef.Kind.BLOCK, null, middle.x(), middle.y(), middle.z(), name));
        }
        return found;
    }

    /**
     * Blocks that make a sub-level a vehicle (propellers, burners, wheel mounts, steering wheels, engines, AI
     * Controllers): data-driven, so modpacks can add other mods' parts. Without one it's just a physics object (a
     * loose slab of blocks, an assembled rock), which Collision's Vehicle trigger ignores.
     */
    public static final net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block> VEHICLE_PARTS = net.minecraft.tags.TagKey
            .create(net.minecraft.core.registries.Registries.BLOCK, net.minecraft.resources.ResourceLocation
                    .fromNamespaceAndPath(com.reetro.lostinthesky.LostInTheSky.MODID, "vehicle_parts"));
    /** How long whether a sub-level is a vehicle is remembered, in game ticks: it only changes when it's built on. */
    private static final long VEHICLE_CHECK_TICKS = 100;
    /** Sub-level id -> {game time checked, 1 if a vehicle}. Shared by every controller in the game. */
    private static final java.util.Map<java.util.UUID, long[]> VEHICLES = new java.util.concurrent.ConcurrentHashMap<>();

    /** The longest ray a Raycast node casts, in blocks. */
    private static final double MAX_RAY = 256.0;

    @Override
    @Nullable
    public WorldRef raycast(com.reetro.lostinthesky.ai.graph.RayDirection direction, double distance,
            com.reetro.lostinthesky.ai.graph.RayTarget target) {
        double length = Math.clamp(distance, 0.0, MAX_RAY);
        // From the controller block's middle (2026-12-20, Justin): a fixed point on the ship that players know.
        Vector3d middle = vehicle.controllerPosition();
        Vector3d along = vehicle.worldDirection(direction).normalize(length);
        net.minecraft.world.phys.Vec3 from = new net.minecraft.world.phys.Vec3(middle.x, middle.y, middle.z);
        net.minecraft.world.phys.Vec3 to = from.add(along.x, along.y, along.z);
        if (length <= 0.0) {
            return null;
        }
        // Blocks, through Sable's clip (it sees other sub-levels too), not counting this vehicle or what's joined to it.
        SubLevel own = vehicle.subLevel();
        java.util.Collection<SubLevel> joined = own == null ? List.of() : SubLevelHelper.getConnectedChain(own);
        net.minecraft.world.level.ClipContext clip = new net.minecraft.world.level.ClipContext(from, to,
                net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE,
                net.minecraft.world.phys.shapes.CollisionContext.empty());
        if (own != null) {
            var extension = (dev.ryanhcode.sable.mixinterface.clip_overwrite.ClipContextExtension) clip;
            extension.sable$setIgnoredSubLevel(own);
            extension.sable$setSubLevelIgnoring(ship -> ship == own || joined.contains(ship));
        }
        net.minecraft.world.phys.BlockHitResult block = level().clip(clip);
        boolean blocked = block.getType() != net.minecraft.world.phys.HitResult.Type.MISS;
        double blockDistance = blocked ? block.getLocation().distanceTo(from) : length;
        net.minecraft.world.phys.Vec3 end = blocked ? block.getLocation() : to;
        WorldRef found = null;
        switch (target) {
            case BLOCK -> found = blocked ? WorldRef.block(block.getBlockPos().getX(), block.getBlockPos().getY(), block.getBlockPos().getZ()) : null;
            case VEHICLE -> {
                SubLevel ship = blocked ? Sable.HELPER.getContaining(level(), block.getBlockPos()) : null;
                found = ship != null && ship != own && !joined.contains(ship) && isVehicle(ship) ? vehicleRef(ship) : null;
            }
            default -> {
                EntityFilter filter = switch (target) {
                    case PLAYER -> EntityFilter.PLAYER;
                    case FRIENDLY_MOB -> EntityFilter.FRIENDLY_MOB;
                    case HOSTILE_MOB -> EntityFilter.HOSTILE_MOB;
                    default -> EntityFilter.ENTITY;
                };
                LivingEntity nearest = null;
                double best = blockDistance;
                AABB area = new AABB(from, end).inflate(1.0);
                for (LivingEntity entity : level().getEntitiesOfClass(LivingEntity.class, area, LivingEntity::isAlive)) {
                    if (entity instanceof Player player && player.isSpectator() || !matches(entity, filter) || vehicle.carries(entity)) {
                        continue;
                    }
                    var at = entity.getBoundingBox().inflate(0.3).clip(from, end);
                    if (at.isPresent() && at.get().distanceTo(from) < best) {
                        best = at.get().distanceTo(from);
                        nearest = entity;
                    }
                }
                if (nearest != null) {
                    found = WorldRef.entity(nearest.getUUID(), nearest.getName().getString());
                    end = from.add(along.x * best / length, along.y * best / length, along.z * best / length);
                } else if (target == com.reetro.lostinthesky.ai.graph.RayTarget.ANYTHING && blocked) {
                    SubLevel ship = Sable.HELPER.getContaining(level(), block.getBlockPos());
                    found = ship != null && ship != own && !joined.contains(ship) && isVehicle(ship) ? vehicleRef(ship)
                            : WorldRef.block(block.getBlockPos().getX(), block.getBlockPos().getY(), block.getBlockPos().getZ());
                }
            }
        }
        CollisionDebug.showRay(level(), pos(), from, to, found == null ? null : end);
        return found;
    }

    /** Another vehicle, as the block in the middle of its plot (which {@link #locate} follows), named if it has a name. */
    private static WorldRef vehicleRef(SubLevel ship) {
        BoundingBox3ic plot = ship.getPlot().getBoundingBox();
        WorldRef middle = WorldRef.block((plot.minX() + plot.maxX()) / 2, (plot.minY() + plot.maxY()) / 2,
                (plot.minZ() + plot.maxZ()) / 2);
        String name = ship.getName();
        return name == null || name.isBlank() ? middle
                : new WorldRef(WorldRef.Kind.BLOCK, null, middle.x(), middle.y(), middle.z(), name);
    }

    /** It has a vehicle part on board (see {@link #VEHICLE_PARTS}). */
    private boolean isVehicle(SubLevel ship) {
        long now = level().getGameTime();
        long[] known = VEHICLES.get(ship.getUniqueId());
        if (known != null && now - known[0] < VEHICLE_CHECK_TICKS && now >= known[0]) {
            return known[1] == 1;
        }
        boolean vehicle = false;
        outer:
        for (var holder : ship.getPlot().getLoadedChunks()) {
            var chunk = holder.getChunk();
            if (chunk == null) {
                continue;
            }
            for (var section : chunk.getSections()) {
                if (!section.hasOnlyAir() && section.maybeHas(state -> state.is(VEHICLE_PARTS))) {
                    // maybeHas only says the section's palette has one: check it's still placed.
                    for (int i = 0; i < 4096; i++) {
                        if (section.getBlockState(i & 15, i >> 8, (i >> 4) & 15).is(VEHICLE_PARTS)) {
                            vehicle = true;
                            break outer;
                        }
                    }
                }
            }
        }
        if (VEHICLES.size() > 4096) {
            VEHICLES.clear();
        }
        VEHICLES.put(ship.getUniqueId(), new long[] {now, vehicle ? 1 : 0});
        return vehicle;
    }

    @Override
    public boolean fire(int cannon, int ticks) {
        return vehicle.fire(cannon, ticks);
    }

    @Override
    public void ceaseFire(int cannon) {
        vehicle.ceaseFire(cannon);
    }

    @Override
    public Aim aimGun(int cannon, Vector3dc target, double tolerance) {
        Aim aim = vehicle.aimGun(cannon, target, tolerance);
        lastAim = String.format(java.util.Locale.ROOT, "; aiming %s at %.0f %.0f %.0f: %s",
                cannon == 0 ? "all cannons" : "cannon " + cannon, target.x(), target.y(), target.z(), describe(aim));
        return aim;
    }

    private static String describe(Aim aim) {
        return switch (aim) {
            case FAILED -> "can't (no such cannon, not assembled, or a fixed mount)";
            case TURNING -> "turning";
            case AIMED -> "aimed";
            case BLOCKED -> "blocked: the shot would hit its own ship";
        };
    }

    @Override
    public Aim align(int cannon, Vector3dc target, double tolerance) {
        drove = true;
        Aim aim = vehicle.align(cannon, target, tolerance);
        lastDrive = String.format(java.util.Locale.ROOT, ", turning %s to face %.0f %.0f %.0f: %s",
                cannon == 0 ? "its cannon side (or front)" : "cannon " + cannon, target.x(), target.y(), target.z(),
                aim == Aim.FAILED ? "can't: " + vehicle.alignProblem() : describe(aim));
        return aim;
    }

    /** How far away players see what a Print node says. */
    private static final double PRINT_DISTANCE = 64.0;

    @Override
    public void print(String message) {
        Vector3d at = vehicle.controllerPosition();
        Component line = Component.translatable("message.lost_in_the_sky.ai.print", message);
        for (ServerPlayer player : level().players()) {
            if (player.distanceToSqr(at.x, at.y, at.z) <= PRINT_DISTANCE * PRINT_DISTANCE) {
                player.sendSystemMessage(line);
            }
        }
        com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI at {}] {}", pos().toShortString(), message);
    }

    private static boolean matches(LivingEntity entity, EntityFilter filter) {
        return switch (filter) {
            case PLAYER -> entity instanceof Player;
            case ENTITY -> true;
            case FRIENDLY_MOB -> entity instanceof Mob && !(entity instanceof Enemy);
            case HOSTILE_MOB -> entity instanceof Enemy;
            case VEHICLE -> false;
        };
    }

    @Override
    public boolean isAboard(WorldRef ref) {
        Entity entity = entity(ref);
        return entity != null && vehicle.carries(entity);
    }

    @Nullable
    private Entity entity(WorldRef ref) {
        if (ref.kind() != WorldRef.Kind.ENTITY || ref.entity() == null) {
            return null;
        }
        Entity entity = level().getEntity(ref.entity());
        return entity == null || !entity.isAlive() || entity instanceof Player player && player.isSpectator() ? null : entity;
    }
}
