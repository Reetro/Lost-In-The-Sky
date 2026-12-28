package com.reetro.lostinthesky.ai;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.SubLevelHelper;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import com.reetro.lostinthesky.ai.graph.AiContext;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.PlotChunkHolder;
import java.util.ArrayList;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * The body an {@link AiBrain} works with: knows its controls, how it's moving, how big it is and how to get somewhere.
 * Decides nothing. It knows nothing about engines, balloons or wheels either: {@link ControlLearner} finds out what
 * each control does (by itself, the first time it's switched on and whenever its links change), {@link Pilot} uses them
 * and {@link PathFollower} goes round obstacles.
 */
final class AiVehicle {
    static final int MAX_LINKS = 64;
    private static final double TICK = 0.05;
    /** Game ticks between changes to the controls. */
    private static final int OUTPUT_TICKS = 4;
    /** How often to look again where other vehicles are. */
    private static final int GRID_TICKS = 20;
    /** Ticks in the air moving along (not just falling) before it counts as flying, and the speed that takes. */
    private static final int FLYING_TICKS = 60;
    private static final double FLYING_SPEED = 3.0;
    /**
     * Its underside at least this far (blocks) over the ground under its middle (the heightmap) to count as flying.
     * Rolling over rough ground the contact check says "air" for seconds at a time: a plane taxiing over bumps once got
     * the air test on the ground, and coming down a slope was called a crash.
     */
    private static final double FLYING_CLEARANCE = 3.0;
    private double clearanceNow;
    /**
     * How far its underside sits above the ground at rest (NaN until seen): wheels on suspension hold the body up
     * without any block of it touching, so clear of the ground means this much more. Only low rests count, so one
     * hovering in the air at rest isn't taken for standing.
     */
    private double restClearance = Double.NaN;
    private int restTicks;
    private static final double REST_CLEARANCE_MAX = 8.0;
    /**
     * Learning held still (see StillLearner): the vehicle pinned in place while each control is tried and the air is
     * asked what it would do. It's the only way it learns: nothing is driven or flown to learn.
     */
    private final StillLearner still = new StillLearner();
    private final ShipPin pin = new ShipPin();
    private boolean waitLogged;
    /** Only this still (blocks/s) or on the ground is it pinned to learn: a plane gliding would drop when let go. */
    private static final double STILL_SPEED = 2.0;
    /** Ceiling: this long on full lift (after the lag) rising less than CEILING_RISE means it can't get higher. */
    private static final int CEILING_TICKS = 100;
    private static final double CEILING_RISE = 0.3;
    /** Wanting to climb at least this fast (blocks/s), with what lifts it by at least CEILING_LIFT on full. */
    private static final double CEILING_CLIMB = 0.3;
    private static final double CEILING_LIFT = 0.3;
    /** Seen this far over it, the ceiling is raised to there. */
    private static final double CEILING_RAISE = 2.0;
    /** Routes keep its middle this far under it. */
    private static final double CEILING_MARGIN = 1.5;
    /** Take-off run: kept clear past where it would stop (blocks). */
    private static final double RUNWAY_MARGIN = 2.0;
    /** Take-off line-up: how far it looks for clear ground (blocks), and in how many directions for the longest line. */
    private static final double LINE_UP_LOOK = 192.0;
    private static final int LINE_UP_DIRECTIONS = 8;
    /**
     * Take-off: past the end of the clear ground, open air to climb into, this far out (blocks) rising this much per block,
     * checked with its size like a route; a wall of rock past a runway (a cliff, a hill, a build) is no runway.
     */
    private static final double CLIMB_OUT = 128.0;
    private static final double CLIMB_OUT_SLOPE = 0.15;
    /** ...starting this far above its underside (a step at the runway's end is no wall), in pieces this long (blocks). */
    private static final double CLIMB_OUT_CLEARANCE = 2.0;
    private static final double CLIMB_OUT_STEP = 16.0;
    private boolean climbOutLogged;
    /** Ticks a vehicle that knows nothing may wait in the air to land or start flying before it tests anyway. */
    private static final int AIR_WAIT_TICKS = 200;
    /** How long, knowing nothing in the air, it coasts with everything off before it may decide it's a plane flying. */
    private static final int AIR_SETTLE_TICKS = 100;
    /** Share of its radius a vehicle's height can grow by for leaning. */
    private static final double MAX_LEAN = 0.35;

    private final AiControllerBlockEntity controller;
    /** By where they are (plot coordinates, so they move with the vehicle). */
    private final Map<Link, Control> controls = new LinkedHashMap<>();

    /** No key: a control that's a whole block (a speed controller, redstone link, gearshift, clutch or lever). */
    static final int NO_KEY = -1;

    /**
     * What a control is: a block, or one key on a Linked Typewriter (its key code; a typewriter gives one control per
     * bound key). Plot positions, so they move with the vehicle.
     */
    record Link(BlockPos pos, int key) {
        Link {
            pos = pos.immutable();
        }

        boolean isKey() {
            return key != NO_KEY;
        }
    }
    /**
     * Linked cannon mounts (Create Big Cannons; plot positions) and their numbers, which Fire nodes use. Not controls,
     * so never tried out or driven, only fired.
     */
    private final Map<BlockPos, Integer> guns = new LinkedHashMap<>();
    /** Cannons firing now, and how many more ticks they keep at it. */
    private final Map<BlockPos, Integer> firing = new java.util.HashMap<>();
    /**
     * Cannons that just stopped, and the ticks before they may start again: a big cannon fires when its signal comes
     * on, so it has to be seen off first. Firing asked for meanwhile waits in {@link #waiting}.
     */
    private final Map<BlockPos, Integer> resting = new java.util.HashMap<>();
    private final Map<BlockPos, Integer> waiting = new java.util.HashMap<>();
    private static final int REST_TICKS = 2;
    private final ControlLearner learner = new ControlLearner();
    /** What each on/off control really switches (held, or toggling something it has to be pulsed to change). */
    private final Circuits circuits = new Circuits();
    /** Toggling controls pulsed back to where they were when it was switched off, and when to let go of them. */
    private final Map<Link, Long> restoring = new LinkedHashMap<>();
    /** Switched off with a stored level up: its lowering control is held until it's at the bottom, at most this long. */
    private final Map<Link, Long> lowering = new LinkedHashMap<>();
    private static final int LOWER_TICKS = 20 * 30;
    private final Pilot pilot = new Pilot();
    private final PathFollower navigator = new PathFollower();
    @Nullable
    private PathSearch.Grid grid;
    private long gridTime;
    private int gridCell;
    private long sizeTime = Long.MIN_VALUE / 2;
    private double radius;
    /** How far it reaches from its middle along its own X and Z (blocks), from {@link #measure}. */
    private double reachX;
    private double reachZ;
    private double halfHeight;
    private double lean;
    private boolean locked;
    /** Its front is the side away from the controller's shaft, not the shaft side (the editor's Front button). */
    private boolean frontFlipped;
    /** Its controls are being worked, and have to be set; otherwise they're left as they are. */
    private boolean active;
    private boolean outputsOn;
    /** It has had the air test (see {@link ControlLearner}); saved with the links, so spawned copies don't test again. */
    private boolean airLearned;
    /** Ticks it has been flying in a row, and has waited in the air to learn. */
    private int flyingTicks;
    private int airWait;
    /** Controls logged as overstressing it, this learning. */
    private final Set<Control> stalledLogged = new HashSet<>();
    /** Kinetic blocks on it, looked up again every {@link #KINETICS_TICKS}. */
    private final List<BlockPos> kinetics = new ArrayList<>();
    private long kineticsTime = Long.MIN_VALUE;
    private static final int KINETICS_TICKS = 40;

    /** Any kinetic network on it is overstressed: Create has stopped all of that network. */
    private boolean overstressed() {
        ServerLevel level = (ServerLevel) level();
        long now = level.getGameTime();
        if (now - kineticsTime >= KINETICS_TICKS) {
            kineticsTime = now;
            kinetics.clear();
            BoundingBox3ic box = subLevel.getPlot().getBoundingBox();
            for (int cx = box.minX() >> 4; cx <= box.maxX() >> 4; cx++) {
                for (int cz = box.minZ() >> 4; cz <= box.maxZ() >> 4; cz++) {
                    net.minecraft.world.level.chunk.LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                    if (chunk == null) {
                        continue;
                    }
                    for (net.minecraft.world.level.block.entity.BlockEntity entity : chunk.getBlockEntities().values()) {
                        BlockPos pos = entity.getBlockPos();
                        if (entity instanceof com.simibubi.create.content.kinetics.base.KineticBlockEntity
                                && pos.getY() >= box.minY() && pos.getY() <= box.maxY()) {
                            kinetics.add(pos);
                        }
                    }
                }
            }
        }
        for (BlockPos pos : kinetics) {
            if (level.getBlockEntity(pos) instanceof com.simibubi.create.content.kinetics.base.KineticBlockEntity kinetic
                    && kinetic.isOverStressed()) {
                return true;
            }
        }
        return false;
    }

    /** The pause in testing was logged; once per pause. */
    private boolean interruptLogged;
    /** The test it logged last (pass and control), so each one is logged once as it starts. */
    private String loggedTest = "";
    /**
     * The highest its middle gets (world Y), found by flying: on full lift and no longer rising. Infinite until then.
     * Saved with the links, so spawned copies know it.
     */
    private double ceiling = Double.POSITIVE_INFINITY;
    /** Ticks it has been on full lift without rising, and from what height. */
    private int ceilingTicks;
    private double ceilingFrom;
    private volatile Vector3dc velocity = new Vector3d();
    private volatile Vector3dc spin = new Vector3d();
    // This tick's:
    @Nullable
    private SubLevel subLevel;
    private Motion motion = new Motion(new Quaterniond(), velocity, spin);
    private List<Control> list = List.of();

    AiVehicle(AiControllerBlockEntity controller) {
        this.controller = controller;
    }

    @Nullable
    private Level level() {
        return controller.getLevel();
    }

    @Nullable
    SubLevel subLevel() {
        return level() == null ? null : Sable.HELPER.getContaining(controller);
    }

    /** The controller is on a Sable physics object. */
    boolean isOnShip() {
        return subLevel() != null;
    }

    /** Where the controller is in the world. */
    Vector3d controllerPosition() {
        BlockPos pos = controller.getBlockPos();
        Vector3d center = new Vector3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        SubLevel ship = subLevel();
        return ship == null ? center : ship.logicalPose().transformPosition(center);
    }

    private static Vector3d middle(SubLevel subLevel) {
        BoundingBox3ic bounds = subLevel.getPlot().getBoundingBox();
        return subLevel.logicalPose().transformPosition(new Vector3d((bounds.minX() + bounds.maxX() + 1) * 0.5,
                (bounds.minY() + bounds.maxY() + 1) * 0.5, (bounds.minZ() + bounds.maxZ() + 1) * 0.5));
    }

    /** The middle of the vehicle's own blocks, in the world; where the controller is if it isn't on a ship. */
    Vector3d middlePosition() {
        SubLevel ship = subLevel();
        return ship == null ? controllerPosition() : middle(ship);
    }

    /** One of its sides (its front is the controller's, see {@link #frontFlipped}), as a world direction. */
    Vector3d worldDirection(com.reetro.lostinthesky.ai.graph.RayDirection side) {
        Direction front = frontFlipped ? facing().getOpposite() : facing();
        Direction local = switch (side) {
            case FRONT -> front;
            case BACK -> front.getOpposite();
            case RIGHT -> front.getClockWise();
            case LEFT -> front.getCounterClockWise();
            case UP -> Direction.UP;
            case DOWN -> Direction.DOWN;
        };
        Vector3d direction = new Vector3d(local.getStepX(), local.getStepY(), local.getStepZ());
        SubLevel ship = subLevel();
        return ship == null ? direction : ship.logicalPose().orientation().transform(direction);
    }

    /** It's standing on or riding this vehicle. */
    boolean carries(Entity entity) {
        return subLevel != null && Sable.HELPER.getTrackingOrVehicleSubLevel(entity) == subLevel;
    }

    // ---------------------------------------------------------------- state

    boolean locked() {
        return locked;
    }

    boolean hasControls() {
        return !controls.isEmpty();
    }

    boolean canMove() {
        return pilot.canMove() || pilot.canFly();
    }

    boolean canTurn() {
        return pilot.canTurn();
    }

    /** Forgets what every control does, so they're tested again (learning starts by itself). */
    void forgetControls() {
        learner.cancel();
        stopStill();
        crashed = null;
        tuner.reset();
        pilot.attitude.forget();
        autopilot.reset();
        // How each is wired is kept: only what it does is forgotten. A link made again is checked again.
        circuits.cancelCheck();
        for (Control control : controls.values()) {
            control.forget();
        }
        airLearned = false;
        ceiling = Double.POSITIVE_INFINITY;
        pilot.setMinSpeed(0.0);
        pilot.reset();
        forgetRoute();
    }

    /** What it knows and does, for {@code /shipai}. */
    List<String> report() {
        List<String> lines = new ArrayList<>();
        if (learning()) {
            lines.add("testing control " + learned() + " of " + learnTotal());
        }
        lines.add(String.format(java.util.Locale.ROOT, "pilot: move %s, fly %s, turn %s, parked %s | on ground %s, speed %.1f %.1f %.1f, turning %.2f",
                pilot.canMove(), pilot.canFly(), pilot.canTurn(), pilot.parked(), motion.grounded(),
                motion.speed[0], motion.speed[1], motion.speed[2], motion.speed[Motion.YAW]));
        lines.add(forces == null ? "forces: not read" : String.format(java.util.Locale.ROOT,
                "forces now (from everything but gravity): along %+.2f, up %+.2f, across %+.2f, turn %+.3f, tip %+.3f %+.3f%s",
                forces[0], forces[1], forces[2], forces[3], forces[4], forces[5], overstressedNow ? " | OVERSTRESSED" : ""));
        if (lastPlane != null && pilot.needsSpeed() && !motion.grounded()) {
            lines.add(String.format(java.util.Locale.ROOT, "autopilot: %s | bank %+.2f, nose %+.2f, throttle %.2f, turn %+.3f, holding y %.0f",
                    lastPlane.why(), lastPlane.bank(), lastPlane.noseUp(), lastPlane.throttle(), lastPlane.turnRate(), lastPlane.height()));
            lines.add("attitude: " + pilot.attitude.describe());
            lines.add("assist: " + assist.describe());
        }
        if (pilot.needsSpeed()) {
            StringBuilder legs = new StringBuilder();
            for (Vector3d p : autopilot.route()) {
                legs.append(String.format(java.util.Locale.ROOT, " (%.0f %.0f %.0f)", p.x, p.y, p.z));
            }
            lines.add("route: " + autopilot.routeNote() + (legs.isEmpty() ? "" : ", through" + legs));
        }
        lines.add(String.format(java.util.Locale.ROOT, "ground: ray down %s, standing %s, clear of it %.1f (heightmap %.1f)",
                Double.isFinite(rayDown) ? String.format(java.util.Locale.ROOT, "%.1f", rayDown) : "nothing",
                Double.isNaN(restRay) ? "not seen" : String.format(java.util.Locale.ROOT, "%.1f", restRay), heightNow, aboveRest(clearanceNow)));
        lines.add(String.format(java.util.Locale.ROOT, "flight: hovers %s, tilts %s, air tested %s, min speed %.1f, turn radius %.1f, circling %s, ceiling %s | lean %.2f %.2f",
                pilot.hovers(), pilot.canTilt(), airLearned, pilot.needsSpeed() ? pilot.minSpeed() : 0.0, pilot.turnRadius(),
                pilot.loitering(), Double.isFinite(ceiling) ? String.format(java.util.Locale.ROOT, "%.0f", ceiling)
                        + (ceilingTicks > 0 ? " (checking)" : "") : ceilingTicks > 0 ? "checking" : "not found",
                motion.tiltX, motion.tiltZ));
 lines.add(String.format(java.util.Locale.ROOT, "path: size radius %.1f half height %.1f | %s | %s",
                radius, halfHeight, navigator.describe(),
                grid instanceof LevelGrid world ? world.describe() : grid instanceof GroundGrid ? "on the ground" : "no grid"));
        guns.forEach((pos, number) -> lines.add("cannon " + number + " at " + pos.subtract(controller.getBlockPos()).toShortString()
                + ": " + (level() == null ? "?" : CannonFiring.describe(level(), pos))));
        controls.forEach((link, c) -> lines.add(String.format(java.util.Locale.ROOT,
                "%s %s: value %.2f actual %.2f | %s%s | effect (%.1f, up %.1f, %.1f, turn %.2f, tip %.2f %.2f)%s lag %.1f",
                link.isKey() ? "typewriter key " + Typewriters.name(link.key())
                        + (level() != null && Typewriters.isDown(level(), link.pos(), link.key()) ? " (down)" : " (up)")
                        + (circuits.follower(link) ? " (lowers a stored level, driven with the key that raises it)"
                                : circuits.ramp(link) != null && level() != null ? String.format(java.util.Locale.ROOT,
                                " (raises a stored level, now %.0f%%; value is the level wanted)", circuits.ramp(link).fraction() * 100.0) : "")
                        : (level() == null ? "?" : net.minecraft.core.registries.BuiltInRegistries.BLOCK
                                .getKey(level().getBlockState(link.pos()).getBlock()).getPath())
                        + (c.min < 0.0 ? " (shaft)" : " (redstone)")
                        + (circuits.get(link) == null ? "" : circuits.get(link).engaged(level()) ? " (toggles, on)" : " (toggles, off)"),
                link.pos().subtract(controller.getBlockPos()).toShortString(), c.value, c.actual,
                c.learned ? (c.inverted ? "known, works off (rests on)" : "known") : "unknown", c.brakes() ? ", brakes" : "", c.effect[0], c.effect[1], c.effect[2], c.effect[3],
                c.effect[Motion.TILT_X], c.effect[Motion.TILT_Z], c.learnedSpeed != 0.0 ? String.format(java.util.Locale.ROOT, " on the move at %.1f", c.learnedSpeed) : "", c.lag)));
        return lines;
    }

    /** It found no way all the way to where it's going. */
    boolean noWay() {
        return navigator.noWay();
    }

    PathFollower navigator() {
        return navigator;
    }

    /** From the physics thread. */
    void setVelocity(RigidBodyHandle handle) {
        velocity = handle.getLinearVelocity(new Vector3d());
        spin = handle.getAngularVelocity(new Vector3d());
    }

    // ---------------------------------------------------------------- linking

    /** Everything linked: controls and cannons. */
    List<BlockPos> links() {
        List<BlockPos> all = new ArrayList<>(controlBlocks());
        all.addAll(guns.keySet());
        return all;
    }

    /** The blocks its controls are on, each once (a typewriter has a control per key). */
    private java.util.Set<BlockPos> controlBlocks() {
        java.util.Set<BlockPos> blocks = new java.util.LinkedHashSet<>();
        for (Link link : controls.keySet()) {
            blocks.add(link.pos());
        }
        return blocks;
    }

    /** How many controls (not cannons) are linked. */
    int controlCount() {
        return controls.size();
    }

    /** Debugging: has {@link BlockLossWatch} log anything that removes the controller, its links or what touches them. */
    void watchBlocks(Level level) {
        java.util.List<BlockPos> positions = new java.util.ArrayList<>(controlBlocks());
        positions.addAll(guns.keySet());
        positions.add(controller.getBlockPos());
        BlockLossWatch.watch(level, this, positions);
    }

    /** Keeps every linked mount's cannon assembled (see {@link CannonFiring#hold}). */
    void holdCannons(Level level) {
        if (!controller.brain().isOn()) {
            return;
        }
        for (BlockPos pos : guns.keySet()) {
            CannonFiring.holdQuietly(level, pos);
            CannonFiring.dropCasings(level, pos, !controller.spawned());
        }
    }

    /** Lets go of every linked cannon: the controller is gone. They disassemble, as a lever going off would. */
    void releaseCannons() {
        Level level = level();
        if (level == null) {
            return;
        }
        for (BlockPos pos : guns.keySet()) {
            CannonFiring.fire(level, pos, false);
            CannonFiring.hold(level, pos, false);
            CannonFiring.dropCasings(level, pos, true);
        }
    }

    /** The linked cannons' numbers, by where they are. */
    Map<BlockPos, Integer> cannons() {
        return java.util.Collections.unmodifiableMap(guns);
    }

    private boolean isGun(BlockPos pos) {
        return level() != null && CannonFiring.isMount(level().getBlockState(pos));
    }

    // ---------------------------------------------------------------- firing

    /**
     * Fires linked cannon number {@code cannon} (every one if it's 0) for this many ticks: a big cannon once, an
     * autocannon for as long. One firing already keeps going until the later of the two. False if there's no such cannon
     * (or none are linked).
     */
    /** The linked cannons with that number, or all of them for 0. */
    private List<BlockPos> gunsNumbered(int cannon) {
        return guns.entrySet().stream().filter(gun -> cannon == 0 || gun.getValue() == cannon).map(Map.Entry::getKey)
                .toList();
    }

    /** See {@link com.reetro.lostinthesky.ai.graph.AiContext#aimGun}. */
    AiContext.Aim aimGun(int cannon, Vector3dc target, double tolerance) {
        Level level = level();
        List<BlockPos> which = gunsNumbered(cannon);
        if (which.isEmpty() || level == null) {
            return AiContext.Aim.FAILED;
        }
        boolean all = true;
        for (BlockPos pos : which) {
            AiContext.Aim aim = GunAiming.aim(level, pos, target, tolerance);
            if (aim == AiContext.Aim.FAILED || aim == AiContext.Aim.BLOCKED) {
                return aim;
            }
            all &= aim == AiContext.Aim.AIMED;
        }
        return all ? AiContext.Aim.AIMED : AiContext.Aim.TURNING;
    }

    /** Why Align last failed, for {@code /shipai}. */
    private String alignProblem = "";

    String alignProblem() {
        return alignProblem;
    }

    /** See {@link com.reetro.lostinthesky.ai.graph.AiContext#align}. */
    AiContext.Aim align(int cannon, Vector3dc target, double tolerance) {
        Level level = level();
        if (level == null || !active || !pilot.canTurnOnTheSpot()) {
            alignProblem = "nothing it controls turns it standing still";
            return AiContext.Aim.FAILED;
        }
        alignProblem = "no such cannon, or none assembled";
        double gunX;
        double gunZ;
        Vector3d from;
        if (cannon == 0 && !guns.isEmpty()) {
            // 0 is "its cannons", as in Fire and Align Gun: the lowest-numbered one, whose side the others likely share.
            cannon = guns.values().stream().min(Integer::compare).orElseThrow();
        }
        if (cannon == 0) {
            Direction forward = frontFlipped ? facing().getOpposite() : facing();
            gunX = forward.getStepX();
            gunZ = forward.getStepZ();
            from = middle(subLevel);
        } else {
            List<BlockPos> which = gunsNumbered(cannon);
            // The side it was built to fire from, not where it's turned now: turned along the deck, it would bring
            // the deck round with it.
            Vector3d barrel = which.isEmpty() ? null : GunAiming.builtDirectionLocal(level, which.getFirst());
            if (barrel == null || Math.hypot(barrel.x, barrel.z) < 0.05) {
                return AiContext.Aim.FAILED; // no such cannon, none assembled, or it points straight up or down
            }
            gunX = barrel.x; // the plot's level frame is the vehicle's
            gunZ = barrel.z;
            from = GunAiming.mountPosition(level, which.getFirst());
        }
        navigator.reset();
        double toX = target.x() - from.x;
        double toZ = target.z() - from.z;
        boolean facing = pilot.face(motion, list, gunX, gunZ, motion.localX(toX, toZ), motion.localZ(toX, toZ),
                Math.toRadians(tolerance));
        return facing ? AiContext.Aim.AIMED : AiContext.Aim.TURNING;
    }

    boolean fire(int cannon, int ticks) {
        List<BlockPos> which = guns.entrySet().stream().filter(gun -> cannon == 0 || gun.getValue() == cannon)
                .map(Map.Entry::getKey).toList();
        Level level = level();
        if (which.isEmpty() || level == null) {
            return false;
        }
        for (BlockPos pos : which) {
            if (resting.containsKey(pos)) {
                waiting.merge(pos, Math.max(1, ticks), Math::max); // starts once it has been off long enough
                continue;
            }
            boolean already = firing.containsKey(pos);
            firing.merge(pos, Math.max(1, ticks), Math::max);
            if (!already && level.isLoaded(pos)) {
                CannonFiring.fire(level, pos, safeToFire(level, pos));
            }
        }
        return true;
    }

    /** Stops cannon number {@code cannon} firing (all of them if it's 0). */
    void ceaseFire(int cannon) {
        Level level = level();
        for (var gun : List.copyOf(guns.entrySet())) {
            if (cannon != 0 && gun.getValue() != cannon) {
                continue;
            }
            waiting.remove(gun.getKey());
            if (firing.remove(gun.getKey()) != null) {
                resting.put(gun.getKey(), REST_TICKS);
                if (level != null && level.isLoaded(gun.getKey())) {
                    CannonFiring.fire(level, gun.getKey(), false);
                }
            }
        }
    }

    /** Counts down the cannons firing, stopping each when its time is up. Every tick. */
    private void tickFiring(ServerLevel level) {
        for (var it = resting.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            if (entry.getValue() <= 1) {
                it.remove();
                Integer wanted = waiting.remove(entry.getKey());
                if (wanted != null) {
                    firing.put(entry.getKey(), wanted);
                    if (level.isLoaded(entry.getKey())) {
                        CannonFiring.fire(level, entry.getKey(), safeToFire(level, entry.getKey()));
                    }
                }
            } else {
                entry.setValue(entry.getValue() - 1);
            }
        }
        for (var it = firing.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            if (entry.getValue() <= 1) {
                it.remove();
                resting.put(entry.getKey(), REST_TICKS);
                if (level.isLoaded(entry.getKey())) {
                    CannonFiring.fire(level, entry.getKey(), false);
                }
            } else {
                entry.setValue(entry.getValue() - 1);
                if (level.isLoaded(entry.getKey())) {
                    // Holds fire while the barrel points into the vehicle itself (a burst, a turning ship).
                    CannonFiring.fire(level, entry.getKey(), safeToFire(level, entry.getKey()));
                }
            }
        }
    }

    /** It wouldn't hit its own vehicle, pointing where it does now. */
    private static boolean safeToFire(Level level, BlockPos mount) {
        return !GunAiming.pointsAtOwnShip(level, mount);
    }

    /**
     * By the block, not its block entity: just after a world (or a ship) loads, the blocks can be there before their
     * block entities, and a speed controller missing its for a moment would be unlinked for good.
     */
    private boolean isControl(BlockPos pos) {
        if (level() == null) {
            return false;
        }
        BlockState state = level().getBlockState(pos);
        return CreateControls.isControl(state) || CannonFiring.isMount(state) || Typewriters.isTypewriter(state);
    }

    /** Blocks on this vehicle that can be linked. */
    List<BlockPos> linkCandidates() {
        List<BlockPos> found = new ArrayList<>();
        SubLevel subLevel = subLevel();
        if (subLevel == null) {
            return found;
        }
        for (PlotChunkHolder holder : subLevel.getPlot().getLoadedChunks()) {
            var chunk = holder.getChunk();
            for (int index = 0; index < chunk.getSectionsCount(); index++) {
                LevelChunkSection section = chunk.getSection(index);
                if (section.hasOnlyAir() || !section.maybeHas(state -> CreateControls.isControl(state) || CannonFiring.isMount(state)
                        || Typewriters.isTypewriter(state))) {
                    continue;
                }
                int bottom = chunk.getSectionYFromSectionIndex(index) << 4;
                for (BlockPos pos : BlockPos.betweenClosed(chunk.getPos().getMinBlockX(), bottom, chunk.getPos().getMinBlockZ(),
                        chunk.getPos().getMaxBlockX(), bottom + 15, chunk.getPos().getMaxBlockZ())) {
                    if (isControl(pos)) {
                        found.add(pos.immutable());
                    }
                }
            }
        }
        return found;
    }

    boolean isLinkCandidate(BlockPos pos) {
        Level level = level();
        return level != null && isControl(pos) && Sable.HELPER.getContaining(level, pos) == subLevel();
    }

    /** Links or unlinks a control. Returns true if it's linked now; false if unlinked or there are too many. */
    boolean toggleLink(BlockPos pos) {
        if (isGun(pos)) {
            // A cannon: kept apart from the controls, so linking one doesn't make it test its controls again.
            Integer number = guns.remove(pos);
            if (number != null) {
                waiting.remove(pos);
                resting.remove(pos);
                if (firing.remove(pos) != null && level() != null) {
                    CannonFiring.fire(level(), pos, false);
                }
                if (level() != null) {
                    CannonFiring.hold(level(), pos, false); // let go: it disassembles, as a lever going off would
                    CannonFiring.dropCasings(level(), pos, true);
                }
                controller.sendData();
                controller.setChanged();
                return false;
            }
            if (guns.size() >= MAX_LINKS) {
                return false;
            }
            guns.put(pos.immutable(), freeCannonNumber());
            if (level() != null) {
                CannonFiring.hold(level(), pos, true); // assembled, and kept so
            }
            controller.sendData();
            controller.setChanged();
            return true;
        }
        boolean linked = false;
        if (level() != null && Typewriters.isTypewriter(level().getBlockState(pos))) {
            // A typewriter: every key bound on it is a control, linked and unlinked together.
            if (controls.keySet().removeIf(link -> {
                if (link.pos().equals(pos)) {
                    output(link, 0.0);
                    return true;
                }
                return false;
            })) {
                linksChanged();
                return false;
            }
            List<Integer> keys = Typewriters.keys(level(), pos);
            if (keys.isEmpty() || controls.size() + keys.size() > MAX_LINKS) {
                return false;
            }
            for (int key : keys) {
                controls.put(new Link(pos, key), new Control(0.0));
            }
            linksChanged();
            return true;
        }
        Link block = new Link(pos, NO_KEY);
        if (controls.containsKey(block)) {
            controls.remove(block);
            if (level() != null) {
                CreateControls.release(level(), pos);
            }
        } else if (controls.size() < MAX_LINKS) {
            boolean shaft = level() != null && CreateControls.kind(level().getBlockState(pos)) == CreateControls.Kind.SPEED;
            controls.put(block, new Control(shaft ? -1.0 : 0.0));
            linked = true;
        } else {
            return false;
        }
        linksChanged();
        return linked;
    }

    /**
     * Keys bound on a linked typewriter after it was linked become controls too (Justin's W and S weren't: only the keys
     * bound when it was linked were taken). Keys unbound are dropped by the check in {@link #update}. True if any were
     * added, so it tests its controls again.
     */
    private boolean syncTypewriters(ServerLevel level) {
        java.util.Set<BlockPos> typewriters = new java.util.LinkedHashSet<>();
        for (Link link : controls.keySet()) {
            if (link.isKey()) {
                typewriters.add(link.pos());
            }
        }
        boolean added = false;
        for (BlockPos pos : typewriters) {
            if (!level.isLoaded(pos)) {
                continue;
            }
            for (int key : Typewriters.keys(level, pos)) {
                Link link = new Link(pos, key);
                if (!controls.containsKey(link) && controls.size() < MAX_LINKS) {
                    controls.put(link, new Control(0.0));
                    added = true;
                }
            }
        }
        return added;
    }

    /** The lowest number no linked cannon has, from 1. */
    private int freeCannonNumber() {
        int number = 1;
        while (guns.containsValue(number)) {
            number++;
        }
        return number;
    }

    private void linksChanged() {
        learner.cancel();
        stopStill();
        controller.sendData();
        controller.setChanged();
    }

    // ---------------------------------------------------------------- every tick

    /** Call first every tick. */
    void update(ServerLevel level) {
        if (pin.pinned() && !still.running() && !needsToLearn()) {
            pin.release(); // never left held once there's nothing to learn
        }
        // Off a ship it may still be being built, controller first.
        if (isOnShip() && level.getGameTime() % 20 == 0 && controls.keySet().removeIf(link -> level.isLoaded(link.pos())
                && (!isControl(link.pos()) || isGun(link.pos())
                || link.isKey() != Typewriters.isTypewriter(level.getBlockState(link.pos()))
                || link.isKey() && !Typewriters.hasKey(level, link.pos(), link.key())))) {
            linksChanged();
        }
        if (level.getGameTime() % 20 == 0) {
            circuits.retain(controls.keySet());
        }
        recordFlight();
        if (isOnShip() && level.getGameTime() % 20 == 0 && syncTypewriters(level)) {
            linksChanged();
        }
        if (isOnShip() && level.getGameTime() % 20 == 0 && guns.keySet().removeIf(pos -> level.isLoaded(pos) && !isGun(pos))) {
            controller.sendData();
            controller.setChanged();
        }
        tickFiring(level);
        if (!outputsOn && level.getGameTime() % 100 == 0 && forces != null && Math.hypot(forces[0], forces[2]) > STILL_PUSHED) {
            // Off, yet still pushed along: a stored level left up (its count drifted, or nothing answered the keys
            // while it was held): run it all the way down again.
            for (Link link : controls.keySet()) {
                Circuits.Ramp ramp = circuits.ramp(link);
                if (ramp != null && !lowering.containsKey(ramp.down) && level.isLoaded(link.pos())) {
                    ramp.lose();
                    output(link, 0.0);
                    lowering.put(ramp.down, level.getGameTime() + LOWER_TICKS);
                    com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] switched off but still pushed along ({}): running {} down again",
                            String.format(java.util.Locale.ROOT, "%.1f", Math.hypot(forces[0], forces[2])), controlLabel(link));
                }
            }
        }
        if (!lowering.isEmpty()) {
            lowering.entrySet().removeIf(entry -> {
                Link up = null;
                for (Link link : controls.keySet()) {
                    Circuits.Ramp ramp = circuits.ramp(link);
                    if (ramp != null && ramp.down.equals(entry.getKey())) {
                        up = link;
                    }
                }
                Circuits.Ramp ramp = up == null ? null : circuits.ramp(up);
                boolean done = outputsOn || ramp == null || level.getGameTime() >= entry.getValue() || ramp.next(0.0, 1) != -1;
                output(entry.getKey(), done ? 0.0 : 1.0);
                if (done && !outputsOn) {
                    com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] switched off: {} run down to the bottom{}", controlLabel(entry.getKey()),
                            level.getGameTime() >= entry.getValue() ? " (gave up waiting)" : "");
                }
                return done;
            });
        }
        if (!restoring.isEmpty()) {
            restoring.entrySet().removeIf(entry -> {
                if (level.getGameTime() < entry.getValue()) {
                    return false;
                }
                if (entry.getKey().isKey()) {
                    output(entry.getKey(), 0.0);
                } else {
                    CreateControls.release(level, entry.getKey().pos());
                }
                return true;
            });
        }
        if (level.getGameTime() % 20 == 0) {
            watchBlocks(level);
        }
        // Linked mounts keep their cannons assembled while the controller is on (after loading too). Off, they let go
        // and the cannons are blocks again, so a schematic saved then has them: an assembled cannon is an entity, and
        // schematics only keep blocks. Cheap once nothing changes.
        if (level.getGameTime() % 20 == 0) {
            boolean on = controller.brain().isOn();
            for (BlockPos pos : guns.keySet()) {
                if (level.isLoaded(pos)) {
                    CannonFiring.hold(level, pos, on);
                }
                CannonFiring.dropCasings(level, pos, !controller.spawned());
            }
        }
        subLevel = subLevel();
        // Locked, or being dragged with the staff: someone else is moving it.
        locked = subLevel != null && (PhysicsLock.isLocked(level, subLevel) || PhysicsLock.isDragged(level, subLevel));
        active = false;
    }

    /** Takes in how it's moving; before anything that drives it. */
    void sense() {
        // A control that lowers a level another raises is that one's (see Circuits.Ramp): never tried or driven itself.
        list = new ArrayList<>();
        controls.forEach((link, control) -> {
            if (!circuits.follower(link)) {
                list.add(control);
            }
        });
        motion = new Motion(subLevel.logicalPose().orientation(), velocity, spin);
        motion.onGround = onGround(level(), subLevel);
        clearanceNow = level() instanceof ServerLevel server ? clearance(server) : 0.0;
        overstressedNow = level() instanceof ServerLevel && overstressed();
        if (velocity.length() < 0.3 && spin.length() < 0.02) {
            restTicks++;
        } else {
            restTicks = 0;
        }
        if (restTicks >= 20 && clearanceNow <= REST_CLEARANCE_MAX && clearanceNow > -1.0) {
            restClearance = Double.isNaN(restClearance) ? clearanceNow : Math.min(restClearance, clearanceNow);
        }
        rayDown = groundRay();
        if (restTicks >= 20 && rayDown <= REST_RAY_MAX) {
            restRay = Double.isNaN(restRay) ? rayDown : Math.min(restRay, rayDown);
        }
        heightNow = Math.min(aboveRest(clearanceNow), rayHeight());
        motion.nearGround = !airborne();
        motion.clearance = heightNow;
        forces = level() == null ? null : ForceSensor.read(level(), subLevel, motion);
        learner.setForces(forces);
        // Flying on what it learned: every tick of it refines what each control does (see FlightTuner).
        if (forces != null && airLearned && !learner.running() && !motion.grounded() && !pilot.hovers() && !tuner.recovering()
                && !planeFlying()) {
            tuner.observe(list, forces, pilot, motion);
            if (tuner.takeChanged() && level().getGameTime() % 200 == 0) {
                controller.setChanged();
            }
        }
        double across = Math.hypot(motion.speed[0], motion.speed[2]);
        flyingTicks = airborne() && across > FLYING_SPEED && Math.abs(motion.speed[Motion.UP]) < across ? flyingTicks + 1 : 0;
        Direction forward = frontFlipped ? facing().getOpposite() : facing();
        pilot.setHint(forward.getStepX(), forward.getStepZ());
        pilot.observe(motion, list, TICK);
        if (!needsToLearn()) {
            pilot.survey(list);
            watchCeiling();
        }
        active = true;
    }

    /**
     * Finds how high it can get: everything that lifts it on full, wanting to climb, and not rising for a few seconds
     * means that's as high as it goes (a balloon too small, a burner too weak). Seen higher later (lighter, more lift), it
     * raises it again. Only for what hovers: a plane climbs by speed, not by its lift controls.
     */
    private void watchCeiling() {
        if (!pilot.hovers() || motion.onGround) {
            ceilingTicks = 0;
            return;
        }
        double y = middle(subLevel).y;
        if (y > ceiling + CEILING_RAISE) {
            ceiling = y;
            controller.setChanged();
        }
        boolean lifts = false;
        boolean full = pilot.wantedClimb() > CEILING_CLIMB;
        for (Control c : list) {
            if (Math.abs(c.effect[Motion.UP]) > CEILING_LIFT) {
                lifts = true;
                full &= c.value * Math.signum(c.effect[Motion.UP]) >= 0.95;
            }
        }
        if (!lifts || !full) {
            ceilingTicks = 0;
            return;
        }
        if (ceilingTicks == 0 || y > ceilingFrom + CEILING_RISE) {
            ceilingTicks = 0;
            ceilingFrom = y;
        }
        if (++ceilingTicks >= CEILING_TICKS) {
            ceilingTicks = 0;
            if (y < ceiling - 1.0) {
                ceiling = y;
                forgetRoute(); // the way it was going may be over something it can't get over
                controller.setChanged();
                controller.sendData();
            }
        }
    }

    /** The highest its middle gets (world Y); infinite if it hasn't found it yet. */
    double ceiling() {
        return ceiling;
    }

    /**
     * Resting on something: a block (or water) right under its lowest point, anywhere under it. The ground holds it up and
     * grips it, so what the controls do there isn't how they work in the air.
     */
    private static boolean onGround(@Nullable Level level, SubLevel subLevel) {
        if (level == null) {
            return false;
        }
        BoundingBox3ic own = subLevel.getPlot().getBoundingBox();
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (int i = 0; i < 8; i++) {
            Vector3d corner = subLevel.logicalPose().transformPosition(new Vector3d(
                    (i & 1) == 0 ? own.minX() : own.maxX() + 1, (i & 2) == 0 ? own.minY() : own.maxY() + 1,
                    (i & 4) == 0 ? own.minZ() : own.maxZ() + 1));
            minX = Math.min(minX, corner.x);
            minY = Math.min(minY, corner.y);
            minZ = Math.min(minZ, corner.z);
            maxX = Math.max(maxX, corner.x);
            maxZ = Math.max(maxZ, corner.z);
        }
        int y = Mth.floor(minY - 0.1);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = Mth.floor(minX); x < Mth.ceil(maxX); x++) {
            for (int z = Mth.floor(minZ); z < Mth.ceil(maxZ); z++) {
                pos.set(x, y, z);
                if (!level.isLoaded(pos)) {
                    continue;
                }
                var state = level.getBlockState(pos);
                if (!state.getFluidState().isEmpty()) {
                    return true;
                }
                var shape = state.getCollisionShape(level, pos);
                if (!shape.isEmpty() && y + shape.max(Direction.Axis.Y) >= minY - 0.1) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Call last every tick: passes what it decided on to the controls. */
    void output(ServerLevel level) {
        // Not flying on the autopilot this tick: no help from the assist.
        if (level.getGameTime() != assistTick) {
            assist.off();
            pilot.attitude.freeze(false);
        }
        // The autopilot flying it keeps its own limits; the older safety layer and cutter limits are for the rest.
        if (active && !planeFlying()) {
            guardFlight(level);
        }
        if (active && pilot.needsSpeed() && !learning() && !planeFlying()) {
            limitCutters();
        }
        if (active && level.getGameTime() % OUTPUT_TICKS == 0) {
            controls.forEach((link, control) -> {
                if (circuits.follower(link)) {
                    return; // driven with the control it pairs with
                }
                Circuits.Ramp ramp = circuits.ramp(link);
                if (ramp != null) {
                    // A stored level (a throttle): the raising or lowering one held down until it reads as wanted.
                    rampOf(link);
                    if (link.equals(calibrating)) {
                        // Being timed: the lowering key to the bottom, then the raising key, then the lowering key.
                        output(link, calibratePhase == 1 ? 1.0 : 0.0);
                        output(ramp.down, calibratePhase != 1 ? 1.0 : 0.0);
                        control.sent = 0.0;
                        return;
                    }
                    // Its 1 is as far as it was found worth going; not yet driven end to end, all the way.
                    double scale = ramp.calibrated() ? control.best : 1.0;
                    int press = ramp.next(control.value * scale, OUTPUT_TICKS);
                    output(link, press == 1 ? 1.0 : 0.0);
                    output(ramp.down, press == -1 ? 1.0 : 0.0);
                    Control lower = controls.get(ramp.down);
                    if (lower != null) {
                        lower.value = press == -1 ? 1.0 : 0.0;
                        lower.sent = lower.value;
                    }
                    control.sent = Math.min(1.0, ramp.fraction() / Math.max(0.05, scale));
                    return;
                }
                // Only on or off (a key, a gearshift, a clutch): on for the share of the time that's wanted.
                CreateControls.Kind kind = CreateControls.kind(level.getBlockState(link.pos()));
                boolean onOff = link.isKey() || kind == CreateControls.Kind.SWITCH || kind == CreateControls.Kind.LEVER;
                // A throttle lever clicks with every change: held at the nearest level, not dithered between two.
                // One that toggles something is pulsed until what it toggles is where the AI wants it.
                Circuits.Circuit circuit = circuits.checking() ? null : circuits.get(link);
                double out = circuit != null ? circuit.next(level, control.value)
                        : control.min < 0.0 || kind == CreateControls.Kind.THROTTLE ? control.value : onOff ? (control.pressed() ? 1.0 : 0.0) : control.power() / 15.0;
                // One that works the other way round rests on: its 0 is sent as on.
                output(link, circuit == null && control.inverted && control.min >= 0.0 ? 1.0 - out : out);
                control.sent = circuit != null ? (circuit.engaged(level) ? 1.0 : 0.0) : out;
            });
            outputsOn = true;
        }
    }

    // ---------------------------------------------------------------- things to do, one each tick

    /** Goes there, or a step closer. True if it's there and stopped. */
    boolean driveTo(ServerLevel level, Vector3dc goal, double range) {
        if (level.getGameTime() - sizeTime >= GRID_TICKS) {
            sizeTime = level.getGameTime();
            measure(level, subLevel);
        }
        Vector3d middle = middle(subLevel);
        // The goal is for the controller's height; the path is for the middle of the vehicle.
        Vector3d middleGoal = new Vector3d(goal);
        middleGoal.y += middle.y - controllerPosition().y;
        boolean flat = !pilot.canFly();
        int cell = PathSearch.cellSize(radius, halfHeight, flat);
        if (grid == null || gridCell != cell || level.getGameTime() - gridTime >= GRID_TICKS) {
            // Nothing it would have to rise above its ceiling for: kept a block under it, since it climbs slowly there.
            LevelGrid world = new LevelGrid(level, subLevel, middle, cell, ceiling - CEILING_MARGIN + halfHeight);
            grid = flat ? new GroundGrid(level, world, cell, middle.y - halfHeight, middle) : world;
            gridCell = cell;
            gridTime = level.getGameTime();
        }
        // Flying on its lift: the autopilot has it, toward wherever the goal is now, round it when there.
        // Once the autopilot has it, it keeps it until it has been on the ground a second (a bounce or a knock reads as
        // ground for a moment, and handing it to the take-off roll then spins it round).
        groundedTicks = motion.grounded() ? groundedTicks + 1 : 0;
        if (pilot.needsSpeed() && (!motion.grounded() || planeFlying() && groundedTicks < GROUNDED_HANDBACK)) {
            holdPoint = null;
            return planeFly(level, middleGoal, range);
        }
        // Something that can't stop in the air circles its goal: near it, the circle is the pilot's, not a path's (the
        // path only counts as at its end within a cell or so, so it would keep sending it back to the middle).
        if (pilot.needsSpeed() && !motion.grounded()
                && Math.hypot(middleGoal.x - middle.x, middleGoal.z - middle.z) <= pilot.loiterRadius(range) * 2.0 + range) {
            pilot.setTopSpeed(controller.topSpeed());
            pilot.setMayPark(true);
            pilot.setRunway(0.0);
            pilot.drive(motion, list, new Vector3d(middleGoal).sub(middle), range, true, false);
            return pilot.loitering();
        }
        if (pilot.needsSpeed() && motion.grounded()) {
            prepareRoute(level, middleGoal);
        }
        // Rolling fast enough to fly: the assist helps it off the ground, wings level, climbing.
        if (pilot.needsSpeed() && motion.grounded() && Math.hypot(velocity.x(), velocity.z()) > pilot.minSpeed() * 1.1) {
            assistToward(level, 0.0, 0.0, middle.y + 40.0);
        }
        PathFollower.Orders orders = navigator.update(grid, middle, velocity, middleGoal, range, radius, halfHeight, flat);
        pilot.setTopSpeed(Math.min(orders.speed(), controller.topSpeed()));
        pilot.setMayPark(orders.stop());
        pilot.setRunway(orders.runway());
        boolean brake = orders.brake();
        if (brake && pilot.needsSpeed() && motion.grounded()) {
            // On its way to flying: the route's brakes are for something that can stop and climb (not at the route's
            // height yet, or its shape sweeping along the ground it's rolling on). It brakes only for something in
            // its way.
            brake = blockedAhead();
        }
        pilot.drive(motion, list, new Vector3d(orders.point()).sub(middle), orders.range(), orders.careful(), brake);
        return pilot.parked() || pilot.loitering();
    }

    /**
     * Something solid straight ahead along the way it's going, within a second and a half of travel and its own size
     * (its own ship and joined ones not counted), from the controller and from its middle.
     */
    private boolean blockedAhead() {
        double speed = Math.hypot(velocity.x(), velocity.z());
        if (speed < 1.0 || level() == null || subLevel == null) {
            return false;
        }
        double dx = velocity.x() / speed;
        double dz = velocity.z() / speed;
        double reach = Math.min(128.0, speed * 1.5 + radius + 4.0);
        SubLevel own = subLevel;
        java.util.Collection<SubLevel> joined = SubLevelHelper.getConnectedChain(own);
        for (Vector3d from : List.of(controllerPosition(), middle(subLevel))) {
            net.minecraft.world.phys.Vec3 start = new net.minecraft.world.phys.Vec3(from.x, from.y, from.z);
            net.minecraft.world.phys.Vec3 end = new net.minecraft.world.phys.Vec3(from.x + dx * reach, from.y, from.z + dz * reach);
            if (!level().hasChunkAt(net.minecraft.core.BlockPos.containing(end))) {
                continue;
            }
            net.minecraft.world.level.ClipContext clip = new net.minecraft.world.level.ClipContext(start, end,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE,
                    net.minecraft.world.phys.shapes.CollisionContext.empty());
            var extension = (dev.ryanhcode.sable.mixinterface.clip_overwrite.ClipContextExtension) clip;
            extension.sable$setIgnoredSubLevel(own);
            extension.sable$setSubLevelIgnoring(ship -> ship == own || joined.contains(ship));
            if (level().clip(clip).getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
                return true;
            }
        }
        return false;
    }

    /** Stops where it is and stays up. */
    void holdStill() {
        if (pilot.needsSpeed() && !motion.grounded() && subLevel != null && level() instanceof ServerLevel level) {
            // It can't stop in the air: it circles where it was when told to hold.
            if (holdPoint == null) {
                holdPoint = middle(subLevel);
            }
            planeFly(level, holdPoint, HOLD_RANGE);
            return;
        }
        holdPoint = null;
        autopilot.reset();
        navigator.reset();
        pilot.setMayPark(true);
        pilot.setRunway(0.0);
        pilot.drive(motion, list, new Vector3d(), 1.0, true, true);
    }

    // ---------------------------------------------------------------- flying on its lift

    private final PlaneAutopilot autopilot = new PlaneAutopilot();
    /** Where it circles while told to hold still in the air. */
    @Nullable
    private Vector3d holdPoint;
    @Nullable
    private PlaneAutopilot.Command lastPlane;
    private static final double HOLD_RANGE = 16.0;

    /** A tick of the autopilot toward {@code goal} (world, for its middle); true once it's circling it. */
    private boolean planeFly(ServerLevel level, Vector3dc goal, double range) {
        Vector3d middle = middle(subLevel);
        planeFlyingTick = level.getGameTime();
        if (subLevel instanceof ServerSubLevel server) {
            autopilot.setLateral(assist.lateral(Math.hypot(velocity.x(), velocity.z()), AeroProbe.gravity(server)));
        }
        PlaneAutopilot.Command command = autopilot.update(middle.x, middle.y, middle.z, velocity.x(), velocity.y(), velocity.z(),
                goal.x(), goal.y(), goal.z(), range, pilot.minSpeed(), heightNow,
                (x, y, z, dx, dz, length, reach) -> highestAhead(level, x, y, z, dx, dz, length, reach),
                (x, y, z, dx, dy, dz, length) -> probe(level, x, y, z, dx, dy, dz, length),
                planner(level), TICK);
        lastPlane = command;
        pilot.fly(motion, list, command);
        assistToward(level, command.bank(), command.turnRate(), command.height());
        return command.circling();
    }

    /** Fly-by-wire on top of the physics, toward what the autopilot asks (see FlightAssist). */
    private final FlightAssist assist = new FlightAssist();
    private long assistTick = Long.MIN_VALUE;

    private void assistToward(ServerLevel level, double bank, double turnRate, double height) {
        if (!(subLevel instanceof ServerSubLevel server)) {
            return;
        }
        if (level.getGameTime() % 20 == 0) {
            assist.setLift(liftPerSpeedSquared(server));
        }
        assist.update(middle(subLevel), velocity, subLevel.logicalPose().orientation(),
                new Vector3d(pilot.forwardX(), 0.0, pilot.forwardZ()), bank, turnRate, height, pilot.minSpeed(),
                AeroProbe.gravity(server), TICK);
        assistTick = level.getGameTime();
        pilot.attitude.freeze(assist.on());
    }

    /** The best lift its wings give now (at nose angles up to 0.25), per (blocks/s)², from its blocks as they are. */
    private double liftPerSpeedSquared(ServerSubLevel server) {
        double speed = 20.0;
        double best = Double.NaN;
        for (double nose = 0.0; nose <= 0.25 + 1.0E-9; nose += 0.05) {
            double[] a = AeroProbe.at(server, motion, AeroProbe.airflow(motion, server, pilot.forwardX(), pilot.forwardZ(), speed, nose));
            if (a != null) {
                best = Double.isNaN(best) ? a[Motion.UP] : Math.max(best, a[Motion.UP]);
            }
        }
        return Double.isNaN(best) ? Double.NaN : Math.max(0.0, best) / (speed * speed);
    }

    /** From the physics thread, every sub-step: the assist's share. */
    void physicsTick(RigidBodyHandle handle, double dt) {
        Vector3d addVelocity = new Vector3d();
        Vector3d addSpin = new Vector3d();
        assist.step(handle.getLinearVelocity(new Vector3d()), handle.getAngularVelocity(new Vector3d()), dt, addVelocity, addSpin);
        if (addVelocity.lengthSquared() > 0.0 || addSpin.lengthSquared() > 0.0) {
            handle.addLinearAndAngularVelocity(addVelocity, addSpin);
        }
    }

    boolean planeFlyingNow() {
        return planeFlying();
    }

    /** The route the autopilot is flying (from the leg it's on), for {@code /shippath}. */
    List<Vector3d> planeRoute() {
        return autopilot.route();
    }

    double size() {
        return radius;
    }

    private int groundedTicks;
    private static final int GROUNDED_HANDBACK = 20;

    /** The last tick the autopilot flew it: nothing else touches the controls then. */
    private long planeFlyingTick = Long.MIN_VALUE;

    private boolean planeFlying() {
        return level() != null && level().getGameTime() - planeFlyingTick <= 1;
    }

    /** Route searches through the world as it is now, kept clear by its size. */
    private PlaneAutopilot.Planner planner(ServerLevel level) {
        SubLevel own = subLevel;
        double reach = radius + 4.0;
        return (from, to, margin) -> new PlaneRoute(new PlaneSpace(level, own, from, to), from, to, reach + margin, PlaneAutopilot.CLEARANCE,
                level.getMinBuildHeight(), level.getMaxBuildHeight() - 24.0);
    }

    /**
     * On the take-off roll: the route is planned before it's up, from a point ahead of it at a safe height, so it knows
     * where it's going the moment it flies.
     */
    private void prepareRoute(ServerLevel level, Vector3dc goal) {
        Vector3d middle = middle(subLevel);
        double speed = Math.hypot(velocity.x(), velocity.z());
        Vector3d forward = speed > 1.0 ? new Vector3d(velocity.x() / speed, 0.0, velocity.z() / speed)
                : new Vector3d(pilot.forwardX() * motion.cos - pilot.forwardZ() * motion.sin, 0.0,
                pilot.forwardX() * motion.sin + pilot.forwardZ() * motion.cos);
        autopilot.prepare(middle, forward, goal.x(), goal.y(), goal.z(), pilot.minSpeed(), planner(level));
    }

    /** How far a ray gets before it hits a block or another vehicle (its own ship and joined ones not counted). */
    private double probe(ServerLevel level, double x, double y, double z, double dx, double dy, double dz, double length) {
        SubLevel own = subLevel;
        java.util.Collection<SubLevel> joined = SubLevelHelper.getConnectedChain(own);
        net.minecraft.world.phys.Vec3 start = new net.minecraft.world.phys.Vec3(x, y, z);
        // From the front of its body, so its own size isn't in the way.
        double skip = Math.min(radius, length * 0.5);
        for (double from = skip; from < length; from += 32.0) {
            double to = Math.min(length, from + 32.0);
            net.minecraft.world.phys.Vec3 a = start.add(dx * from, dy * from, dz * from);
            net.minecraft.world.phys.Vec3 b = start.add(dx * to, dy * to, dz * to);
            if (!level.hasChunkAt(net.minecraft.core.BlockPos.containing(b))) {
                return Double.POSITIVE_INFINITY;
            }
            net.minecraft.world.level.ClipContext clip = new net.minecraft.world.level.ClipContext(a, b,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.ANY,
                    net.minecraft.world.phys.shapes.CollisionContext.empty());
            var extension = (dev.ryanhcode.sable.mixinterface.clip_overwrite.ClipContextExtension) clip;
            extension.sable$setIgnoredSubLevel(own);
            extension.sable$setSubLevelIgnoring(ship -> ship == own || joined.contains(ship));
            var hit = level.clip(clip);
            if (hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
                return hit.getLocation().distanceTo(start);
            }
        }
        return Double.POSITIVE_INFINITY;
    }

    /**
     * The top of what's solid near the height it flies along a line (see {@link PlaneAutopilot.Terrain}): each column
     * by its heightmap, unless something's higher than {@code y + reach} there (an island over it), when it looks down
     * from that height to the first solid block. Unloaded columns are skipped; NaN if none were loaded.
     */
    private double highestAhead(ServerLevel level, double x, double y, double z, double dx, double dz, double length, double reach) {
        double top = Double.NaN;
        net.minecraft.core.BlockPos.MutableBlockPos at = new net.minecraft.core.BlockPos.MutableBlockPos();
        int from = Mth.floor(y + reach);
        for (double d = TERRAIN_STEP; d <= length; d += TERRAIN_STEP) {
            int cx = Mth.floor(x + dx * d);
            int cz = Mth.floor(z + dz * d);
            at.set(cx, from, cz);
            if (!level.hasChunkAt(at)) {
                continue;
            }
            int height = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, cx, cz) - 1;
            if (height > from) {
                height = level.getMinBuildHeight();
                for (int yy = from; yy > from - TERRAIN_DEPTH && yy > level.getMinBuildHeight(); yy--) {
                    at.setY(yy);
                    if (!level.getBlockState(at).getCollisionShape(level, at).isEmpty()) {
                        height = yy;
                        break;
                    }
                }
            }
            top = Double.isNaN(top) ? height : Math.max(top, height);
        }
        return top;
    }

    /** The autopilot's look ahead samples every this many blocks, and looks this far down under an island. */
    private static final double TERRAIN_STEP = 8.0;
    private static final int TERRAIN_DEPTH = 256;

    /** Everything off. */
    void shutDown(String why) {
        ceaseFire(0);
        if (still.running()) {
            // Held still and cut short (power, switched off): let go; it starts over when it's back, which is quick.
            com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] learning held still stopped ({}), let go; it starts again when it's back", why);
            stopStill();
        }
        if (learner.running()) {
            // Kept: a moment without power (overstressed, say) used to throw away every test done so far.
            if (!interruptLogged) {
                interruptLogged = true;
                com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] testing paused ({}) at {} {} of {}: that test starts again when it's back",
                        why, learner.passName(), learner.done(), learner.total());
            }
            learner.interrupt();
            if (blackBox != null && !boxPauseNoted) {
                boxPauseNoted = true;
                blackBox.note(level() == null ? 0L : level().getGameTime(), "testing paused: " + why);
                blackBox.flush();
            }
        }
        circuits.cancelCheck();
        pilot.reset();
        forgetRoute();
        for (Control control : controls.values()) {
            control.value = 0.0;
            control.actual = 0.0;
        }
        if (outputsOn) {
            allOff(true);
        }
    }

    /** Leaves every control as it is: shutting off a burner would drop it the moment it's unlocked. */
    void leaveAlone() {
        pilot.reset();
        if (still.running()) {
            stopStill(); // someone else has it (the Physics Staff): let go, and start over afterwards
        }
        // Whatever it's doing meanwhile isn't its own doing: a test starts again afterwards, and being carried through the
        // air at speed isn't flying.
        learner.hold();
        flyingTicks = 0;
    }

    /** Where it's going has changed: look for a new way. */
    void forgetRoute() {
        navigator.reset();
        grid = null;
    }

    /** Sets all its controls to zero, now, and lets go of them as they'd be without the AI. */
    void allOff() {
        allOff(false);
    }

    /**
     * Sets all its controls to zero, now. {@code rest}: still its own (switched off, no power), so one that works the
     * other way round is left on, where it does nothing, rather than let go to off, where it would push it away.
     */
    void allOff(boolean rest) {
        outputsOn = false;
        pin.release();
        // Everything back as it would be without the AI.
        controls.keySet().forEach(link -> {
            Circuits.Ramp ramp = level() == null ? null : circuits.ramp(link);
            if (ramp != null && level().isLoaded(link.pos())) {
                // A stored level: the lowering one held until it's surely back at the bottom (in update), a whole run
                // and more whatever its count says, since the count may have drifted.
                output(link, 0.0);
                ramp.lose();
                if (ramp.up()) {
                    output(ramp.down, 1.0);
                    lowering.put(ramp.down, level().getGameTime() + LOWER_TICKS);
                }
                return;
            }
            if (circuits.follower(link) && lowering.containsKey(link)) {
                return;
            }
            Circuits.Circuit circuit = circuits.get(link);
            if (circuit != null && level() != null && level().isLoaded(link.pos()) && circuit.engaged(level())) {
                // Toggled on: one more pulse puts it back as it was (on now, off a moment later, in update).
                if (!link.isKey()) {
                    CreateControls.release(level(), link.pos()); // off, and forgets when it last switched
                }
                output(link, 1.0);
                restoring.put(link, level().getGameTime() + OUTPUT_TICKS);
            } else if (rest && controls.get(link) != null && controls.get(link).inverted && controls.get(link).min >= 0.0
                    && level() != null) {
                CreateControls.maySwitchNow(level(), link.pos());
                output(link, 1.0);
            } else if (link.isKey()) {
                output(link, 0.0);
            } else if (level() != null) {
                CreateControls.release(level(), link.pos());
            }
        });
    }

    // ---------------------------------------------------------------- learning

    boolean learning() {
        return learner.running() || still.running();
    }

    /** Which control it's learning, from 1. */
    int learned() {
        return still.running() ? still.done() : learner.done();
    }

    int learnTotal() {
        return still.running() ? still.total() : learner.total();
    }

    /** Lets go of it, if it's pinned (unloaded, broken). */
    void releasePin() {
        stopStill();
    }

    private void stopStill() {
        if (still.running()) {
            still.cancel();
            // Cut short (no power, unloaded, grabbed), what it had done so far isn't a whole picture (its speed and
            // what takes the push away come last): nothing counts as learned, so it all starts over rather than
            // flying half-learned.
            for (Control control : list) {
                control.learned = false;
            }
        }
        pin.release();
    }

    boolean needsToLearn() {
        // Only unknown controls: there's no test in the air any more (flying on what it knows, it keeps flying).
        // A lowering control paired with a raising one is driven with it and never tried on its own.
        return still.running() || controls.entrySet().stream()
                .anyMatch(entry -> !entry.getValue().learned && !circuits.follower(entry.getKey()));
    }

    /** In the air and moving along, not just falling, for a while. */
    /** Off the ground and clear of it, not just bouncing over it (see {@link #FLYING_CLEARANCE}). */
    private boolean airborne() {
        return !motion.onGround && heightNow > FLYING_CLEARANCE;
    }

    /**
     * How far straight down from the controller the first block is (its own ship and joined ones not counted), every
     * tick; infinite if nothing is within {@link #RAY_DOWN} or what's under it isn't loaded.
     */
    private double rayDown = Double.POSITIVE_INFINITY;
    /** {@link #rayDown} standing still on the ground (NaN until seen): how high the controller sits when it's down. */
    private double restRay = Double.NaN;
    /** How far it's clear of the ground now: the lower of the ray's and the heightmap's say, less what it has standing. */
    private double heightNow;
    private static final double RAY_DOWN = 256.0;
    /** Only a rest this low counts as standing (one hovering in the air at rest isn't down). */
    private static final double REST_RAY_MAX = 24.0;

    private double groundRay() {
        if (subLevel == null || level() == null) {
            return Double.POSITIVE_INFINITY;
        }
        Vector3d at = controllerPosition();
        SubLevel own = subLevel;
        java.util.Collection<SubLevel> joined = SubLevelHelper.getConnectedChain(own);
        for (double d = 0.0; d < RAY_DOWN; d += 32.0) {
            net.minecraft.world.phys.Vec3 from = new net.minecraft.world.phys.Vec3(at.x, at.y - d, at.z);
            net.minecraft.world.phys.Vec3 to = new net.minecraft.world.phys.Vec3(at.x, at.y - Math.min(RAY_DOWN, d + 32.0), at.z);
            if (to.y < level().getMinBuildHeight() || !level().hasChunkAt(net.minecraft.core.BlockPos.containing(to))) {
                return Double.POSITIVE_INFINITY;
            }
            net.minecraft.world.level.ClipContext clip = new net.minecraft.world.level.ClipContext(from, to,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.ANY,
                    net.minecraft.world.phys.shapes.CollisionContext.empty());
            var extension = (dev.ryanhcode.sable.mixinterface.clip_overwrite.ClipContextExtension) clip;
            extension.sable$setIgnoredSubLevel(own);
            extension.sable$setSubLevelIgnoring(ship -> ship == own || joined.contains(ship));
            net.minecraft.world.phys.BlockHitResult hit = level().clip(clip);
            if (hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
                return at.y - hit.getLocation().y;
            }
        }
        return Double.POSITIVE_INFINITY;
    }

    /** How far clear of where it sits standing the ray says it is (from its underside, before a rest was seen). */
    private double rayHeight() {
        if (Double.isNaN(restRay)) {
            return rayDown - Math.max(0.0, controllerPosition().y - (middle(subLevel).y - halfHeight));
        }
        return rayDown - restRay;
    }

    /** A clearance less what it has standing (its suspension). */
    private double aboveRest(double clearance) {
        return Double.isNaN(restClearance) ? clearance : clearance - Math.max(0.0, restClearance);
    }

    private boolean flying() {
        return flyingTicks >= FLYING_TICKS;
    }

    /**
     * Learns what its controls do, held still (see StillLearner); true once it has. Nothing is driven or flown to learn:
     * moving (gliding, falling, carried along) it waits, everything off, until it's on the ground or nearly still, then
     * it's pinned before anything is pressed, the wiring check included.
     */
    boolean learn() {
        if (still.running()) {
            return learnStill();
        }
        if (learner.running()) {
            learner.cancel(); // never the driving and flying tests
        }
        for (Control control : list) {
            control.value = 0.0;
        }
        if (!(subLevel instanceof dev.ryanhcode.sable.sublevel.ServerSubLevel server) || !(level() instanceof ServerLevel level)) {
            return false;
        }
        if (!pin.pinned()) {
            if (airborne() && velocity.length() >= STILL_SPEED) {
                if (!waitLogged) {
                    waitLogged = true;
                    com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] waiting for it to land or stop before learning (moving {} blocks/s)",
                            String.format(java.util.Locale.ROOT, "%.1f", velocity.length()));
                }
                return false;
            }
            if (!pin.pin(level, server)) {
                if (!waitLogged) {
                    waitLogged = true;
                    com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] can't hold it still to learn yet; trying again");
                }
                return false;
            }
            waitLogged = false;
            shownProgress = 0.0; // a new learning: the bar starts again
            airLearned = false;
            pilot.setMinSpeed(0.0);
            home = new Vector3d(controllerPosition());
            startBlackBox();
        }
        // Pinned: first what each on/off control really switches (only those not checked before).
        if (!circuits.check(level, subLevel.getPlot().getBoundingBox(), controls, this::isRedstone)) {
            return false;
        }
        // Then each stored level (a throttle on two keys) driven all the way up and back down, so its range is known.
        if (!calibrateRamps(level)) {
            return false;
        }
        for (Map.Entry<Link, Control> entry : controls.entrySet()) {
            entry.getValue().stored = circuits.ramp(entry.getKey()) != null;
        }
        com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] learning held still: {} control(s)", list.size());
        still.start(list);
        return false;
    }

    /** {@link Circuits#ramp}, with what the save said about it put back the first time. */
    @Nullable
    private Circuits.Ramp rampOf(Link link) {
        Circuits.Ramp ramp = circuits.ramp(link);
        if (ramp != null) {
            CompoundTag saved = rampSaved.remove(link);
            if (saved != null) {
                ramp.load(saved);
            }
        }
        return ramp;
    }

    private long calibrateSince = -1;
    private final Set<Link> calibrateLogged = new HashSet<>();
    /** Calibrating a stored level gives up after this long (ticks). */
    private static final int CALIBRATE_TICKS = 900;

    /**
     * True once every stored level is timed. Meanwhile the first that isn't is driven, held still: the lowering key
     * until nothing changes (the forces Sable reports and the ship's redstone), then the raising key, timed until the
     * last change, then the lowering key the same. Those are its full runs up and down (see {@link Circuits.Ramp}).
     */
    private boolean calibrateRamps(ServerLevel level) {
        for (Map.Entry<Link, Control> entry : controls.entrySet()) {
            Circuits.Ramp ramp = rampOf(entry.getKey());
            if (ramp == null) {
                continue;
            }
            if (ramp.calibrated()) {
                if (calibrateLogged.add(entry.getKey())) {
                    com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] {}: a stored level, a full run up takes {} s and down {} s",
                            controlLabel(entry.getKey()), String.format(java.util.Locale.ROOT, "%.1f", ramp.upTicks() / 20.0),
                            String.format(java.util.Locale.ROOT, "%.1f", ramp.downTicks() / 20.0));
                }
                continue;
            }
            long now = level.getGameTime();
            if (!entry.getKey().equals(calibrating)) {
                calibrating = entry.getKey();
                calibratePhase = 0;
                calibrateSince = now;
                phaseSince = now;
                lastChange = now;
                lastSignals = null;
                changeForces = forces == null ? null : forces.clone();
            }
            if (now - calibrateSince > CALIBRATE_TICKS) {
                ramp.giveUpCalibrating();
                com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] {}: its stored level never stopped changing; taking a full run as {} s",
                        controlLabel(entry.getKey()), String.format(java.util.Locale.ROOT, "%.1f", ramp.upTicks() / 20.0));
                calibrating = null;
                calibrateSince = -1;
                return false;
            }
            // Anything changing: the forces by more than the noise, or any redstone on the ship.
            if (forces != null && changeForces != null) {
                for (int a = 0; a < Motion.AXES; a++) {
                    if (Math.abs(forces[a] - changeForces[a]) > (a <= 2 ? 0.15 : 0.005)) {
                        lastChange = now;
                        changeForces = forces.clone();
                        break;
                    }
                }
            } else if (forces != null) {
                changeForces = forces.clone();
            }
            if (now % 4 == 0) {
                Map<BlockPos, Integer> shot = Circuits.signals(level, subLevel.getPlot().getBoundingBox());
                if (lastSignals != null && !shot.equals(lastSignals)) {
                    lastChange = now;
                    lastSignalChange = now;
                }
                lastSignals = shot;
            }
            if (now - lastChange >= CALIBRATE_STEADY && now - phaseSince >= CALIBRATE_STEADY) {
                // The run is timed by the redstone when it changed: the level stops when it does, while what it drives
                // (a propeller spinning up) can go on changing the forces for seconds. Only with no redstone change
                // at all are the forces the timing.
                double ran = Math.max(0.0, (lastSignalChange > phaseSince ? lastSignalChange : lastChange) - phaseSince);
                if (calibratePhase == 1) {
                    upRun = ran;
                } else if (calibratePhase == 2) {
                    if (upRun < 4.0 && ran < 4.0) {
                        ramp.giveUpCalibrating(); // nothing changed either way: a run is as good a guess as any
                    } else {
                        ramp.setTravel(Math.max(upRun, 4.0), Math.max(ran, 4.0));
                    }
                    calibrating = null;
                    calibrateSince = -1;
                    return false;
                }
                calibratePhase++;
                phaseSince = now;
                lastChange = now;
                lastSignalChange = -1;
            }
            return false;
        }
        calibrating = null;
        calibrateSince = -1;
        return true;
    }

    /** Which stored level is being timed now and how far: 0 lowering to the bottom, 1 raising (timed), 2 lowering (timed). */
    @Nullable
    private Link calibrating;
    private int calibratePhase;
    private long phaseSince;
    private long lastChange;
    private long lastSignalChange = -1;
    @Nullable
    private double[] changeForces;
    @Nullable
    private Map<BlockPos, Integer> lastSignals;
    private double upRun;
    /** Holding a key, nothing changing this long (ticks) is the end it goes to. */
    private static final int CALIBRATE_STEADY = 16;

    /** A tick of learning held still; true once everything it learns is learned. */
    private boolean learnStill() {
        if (!(subLevel instanceof dev.ryanhcode.sable.sublevel.ServerSubLevel server) || !(level() instanceof ServerLevel level)) {
            stopStill();
            return false;
        }
        if (!pin.pinned()) {
            // Let go by something else: start over once it's still again.
            com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] no longer held still: learning starts over");
            stopStill();
            return false;
        }
        double fx = pilot.hintX();
        double fz = pilot.hintZ();
        Motion now = motion;
        StillLearner.Air air = (speed, noseUp) -> AeroProbe.at(server, now, AeroProbe.airflow(now, server, fx, fz, speed, noseUp));
        // At rest only once every stored level is known to be run down to its bottom.
        boolean atRest = true;
        for (Link link : controls.keySet()) {
            Circuits.Ramp ramp = rampOf(link);
            if (ramp != null && !ramp.resting()) {
                atRest = false;
            }
        }
        still.update(list, forces, pin.reaction(level, server, now), air, AeroProbe.gravity(server), TICK, atRest);
        for (String line : still.takeLog()) {
            com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] held still: {}", line);
            if (blackBox != null) {
                blackBox.note(level.getGameTime(), "held still: " + line);
            }
        }
        recordBlackBox("held still " + still.done() + "/" + still.total());
        if (still.running()) {
            return false;
        }
        pin.release();
        for (Control control : list) {
            control.value = 0.0;
        }
        pilot.setMinSpeed(still.minSpeed());
        pilot.setLift(Double.isNaN(still.restUp()) ? 0.0 : still.restUp(), AeroProbe.gravity(server));
        for (Control c : still.fades()) {
            Link link = linkOf(c);
            if (link != null) {
                notRunning.add(link);
            }
        }
        boolean anything = false;
        for (Control c : list) {
            for (double e : c.effect) {
                anything |= Math.abs(e) > 1.0E-6;
            }
        }
        if (!anything && !list.isEmpty()) {
            // Not one control did anything: likely what drives them all isn't running (no fuel, no power).
            nothingWorked = true;
            com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] learned held still, but none of its {} controls did anything: "
                    + "are its engines running (fuel, power)?", list.size());
        }
        // Worked out, not flown: nothing needs testing in the air now.
        airLearned = true;
        com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] learned held still{}", still.lifts()
                ? String.format(java.util.Locale.ROOT, ": flies on its lift from %.1f blocks/s", still.minSpeed()) : "");
        if (blackBox != null) {
            blackBox.note(level.getGameTime(), "learned held still, let go; recording the first " + FLIGHT_RECORD / 20 + " s of driving it");
        }
        // Kept going a while: what it does with what it learned (the take-off, the first flight) is where it goes wrong.
        flightRecordUntil = level.getGameTime() + FLIGHT_RECORD;
        forgetRoute();
        controller.sendData();
        controller.setChanged();
        return true;
    }

    /** Take-off line-up: a ground map round it and its front in the world, or null if it has none. */
    @Nullable
    private Object[] groundAndFront() {
        ServerLevel level = (ServerLevel) level();
        if (radius == 0.0) {
            measure(level, subLevel);
        }
        Vector3d middle = middle(subLevel);
        int cell = PathSearch.cellSize(radius, halfHeight, true);
        LevelGrid world = new LevelGrid(level, subLevel, middle, cell, ceiling - CEILING_MARGIN + halfHeight);
        GroundGrid ground = new GroundGrid(level, world, cell, middle.y - halfHeight, middle);
        double lx = pilot.forwardX();
        double lz = pilot.forwardZ();
        double wx = lx * motion.cos - lz * motion.sin;
        double wz = lx * motion.sin + lz * motion.cos;
        double length = Math.hypot(wx, wz);
        return length < 1.0E-6 ? null : new Object[]{ground, middle, cell, wx / length, wz / length};
    }

    /** How far the ground is clear from its middle that way (world X/Z, a unit vector), up to {@code max} blocks. */
    private static double clearFor(GroundGrid ground, Vector3d middle, int cell, double wx, double wz, double max,
                                   java.util.Map<Long, Byte> seen) {
        int startX = Math.floorDiv(Mth.floor(middle.x), cell);
        int startZ = Math.floorDiv(Mth.floor(middle.z), cell);
        for (double d = 0.0; d <= max; d += cell * 0.5) {
            int cx = Math.floorDiv(Mth.floor(middle.x + wx * d), cell);
            int cz = Math.floorDiv(Mth.floor(middle.z + wz * d), cell);
            if (cx == startX && cz == startZ) {
                continue;
            }
            long key = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
            Byte got = seen.get(key);
            if (got == null) {
                got = ground.cell(cx, 0, cz);
                seen.put(key, got);
            }
            if (got != PathSearch.Grid.FREE) {
                return d;
            }
        }
        return max;
    }

    /** Clear ground ahead of and behind it now, past how far it reaches each way. */
    private void lineUpRoom() {
        Object[] g = groundAndFront();
        if (g == null) {
            learner.setRoom(0.0, 0.0);
            return;
        }
        GroundGrid ground = (GroundGrid) g[0];
        Vector3d middle = (Vector3d) g[1];
        int cell = (int) g[2];
        double wx = (double) g[3];
        double wz = (double) g[4];
        double front = Math.abs(pilot.forwardX()) * reachX + Math.abs(pilot.forwardZ()) * reachZ;
        java.util.Map<Long, Byte> seen = new java.util.HashMap<>();
        double ahead = clearFor(ground, middle, cell, wx, wz, LINE_UP_LOOK, seen);
        double blocked = climbOutBlocked(wx, wz, ahead);
        if (blocked >= 0.0) {
            // Ground to roll on but nothing open to climb into past it: no runway this way.
            if (!climbOutLogged) {
                climbOutLogged = true;
                com.reetro.lostinthesky.LostInTheSky.LOGGER.info(
                        "[Ship AI] take-off run: {} blocks of ground ahead, but no open air to climb into past it (blocked {} blocks out)",
                        Math.round(ahead), Math.round(blocked));
            }
            ahead = 0.0;
        } else {
            climbOutLogged = false;
        }
        learner.setRoom(Math.max(0.0, ahead - front),
                Math.max(0.0, clearFor(ground, middle, cell, -wx, -wz, LINE_UP_LOOK, seen) - front));
    }

    /**
     * Past {@code ground} blocks of clear ground that way (world X/Z, a unit vector), {@link #CLIMB_OUT} blocks out rising
     * at {@link #CLIMB_OUT_SLOPE}: block raycasts from its underside (plus {@link #CLIMB_OUT_CLEARANCE}) under its middle
     * and under each side, through Sable's clip so other ships count and its own doesn't. How far out the nearest hit
     * is, or -1 if all are open. Only loaded ground is looked at (it never loads chunks); past that counts as open.
     */
    private double climbOutBlocked(double wx, double wz, double ground) {
        Vector3d middle = middle(subLevel);
        double bottom = middle.y - halfHeight + CLIMB_OUT_CLEARANCE;
        double side = Math.max(1.0, radius * 0.8);
        SubLevel own = subLevel;
        java.util.Collection<SubLevel> joined = own == null ? java.util.List.of() : SubLevelHelper.getConnectedChain(own);
        double nearest = -1.0;
        for (int s = -1; s <= 1; s++) {
            // Sideways is across its way: (-wz, wx).
            double sx = middle.x + wx * ground - wz * side * s;
            double sz = middle.z + wz * ground + wx * side * s;
            for (double d = 0.0; d < CLIMB_OUT; d += CLIMB_OUT_STEP) {
                double e = Math.min(CLIMB_OUT, d + CLIMB_OUT_STEP);
                net.minecraft.world.phys.Vec3 from = new net.minecraft.world.phys.Vec3(sx + wx * d, bottom + d * CLIMB_OUT_SLOPE, sz + wz * d);
                net.minecraft.world.phys.Vec3 to = new net.minecraft.world.phys.Vec3(sx + wx * e, bottom + e * CLIMB_OUT_SLOPE, sz + wz * e);
                if (!level().hasChunkAt(net.minecraft.core.BlockPos.containing(from)) || !level().hasChunkAt(net.minecraft.core.BlockPos.containing(to))) {
                    break;
                }
                net.minecraft.world.level.ClipContext clip = new net.minecraft.world.level.ClipContext(from, to,
                        net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE,
                        net.minecraft.world.phys.shapes.CollisionContext.empty());
                if (own != null) {
                    var extension = (dev.ryanhcode.sable.mixinterface.clip_overwrite.ClipContextExtension) clip;
                    extension.sable$setIgnoredSubLevel(own);
                    extension.sable$setSubLevelIgnoring(ship -> ship == own || joined.contains(ship));
                }
                net.minecraft.world.phys.BlockHitResult hit = level().clip(clip);
                if (hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
                    double out = ground + d + hit.getLocation().distanceTo(from);
                    nearest = nearest < 0.0 ? out : Math.min(nearest, out);
                    break;
                }
            }
        }
        return nearest;
    }

    /** A world direction as a compass point (north is -Z). */
    private static String compass(double x, double z) {
        String[] names = {"E", "SE", "S", "SW", "W", "NW", "N", "NE"};
        int i = (int) Math.round(Math.atan2(z, x) / (Math.PI / 4.0));
        return names[Math.floorMod(i, 8)];
    }

    /** The longest clear line from where it is, of {@link #LINE_UP_DIRECTIONS} tried. Once a run. */
    private void lineUpLongest() {
        Object[] g = groundAndFront();
        if (g == null) {
            learner.setLongest(1.0, 0.0, 0.0);
            return;
        }
        GroundGrid ground = (GroundGrid) g[0];
        Vector3d middle = (Vector3d) g[1];
        int cell = (int) g[2];
        java.util.Map<Long, Byte> seen = new java.util.HashMap<>();
        double best = -1.0;
        double bestX = 1.0;
        double bestZ = 0.0;
        StringBuilder each = new StringBuilder();
        for (int i = 0; i < LINE_UP_DIRECTIONS; i++) {
            double angle = Math.PI * 2.0 * i / LINE_UP_DIRECTIONS;
            double x = Math.cos(angle);
            double z = Math.sin(angle);
            double clear = clearFor(ground, middle, cell, x, z, LINE_UP_LOOK, seen);
            double wall = climbOutBlocked(x, z, clear);
            each.append(String.format(java.util.Locale.ROOT, "%s%s %.0f%s", i == 0 ? "" : ", ", compass(x, z), clear,
                    wall >= 0.0 ? String.format(java.util.Locale.ROOT, " (blocked %.0f out)", wall) : " open"));
            if (wall >= 0.0) {
                clear = 0.0; // nothing open to climb into past it
            }
            if (clear > best) {
                best = clear;
                bestX = x;
                bestZ = z;
            }
        }
        double front = Math.max(reachX, reachZ);
        com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] take-off run: ground and climb-out each way: {}", each);
        com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] take-off run: longest clear line with open air past it {} blocks", Math.round(best));
        learner.setLongest(bestX, bestZ, Math.max(0.0, best - front));
    }

    /**
     * For a take-off run: open, even ground straight ahead (the way it drives, as the ground map for driving sees it),
     * far enough to stop from the speed it's going with what it brakes with, past how far its front reaches, plus a
     * little.
     */
    @Nullable
    private String runwayBlocked() {
        ServerLevel level = (ServerLevel) level();
        if (radius == 0.0) {
            measure(level, subLevel);
        }
        Vector3d middle = middle(subLevel);
        int cell = PathSearch.cellSize(radius, halfHeight, true);
        LevelGrid world = new LevelGrid(level, subLevel, middle, cell, ceiling - CEILING_MARGIN + halfHeight);
        GroundGrid ground = new GroundGrid(level, world, cell, middle.y - halfHeight, middle);
        double lx = pilot.forwardX();
        double lz = pilot.forwardZ();
        double wx = lx * motion.cos - lz * motion.sin;
        double wz = lx * motion.sin + lz * motion.cos;
        double length = Math.hypot(wx, wz);
        if (length < 1.0E-6) {
            return "no front";
        }
        wx /= length;
        wz /= length;
        // What it brakes with: what pushes it backward (a shaft both ways).
        double brake = 1.0;
        for (Control c : list) {
            if (pilot.drives(c) && (c.min < 0.0 || pilot.along(c) < 0.0)) {
                brake = Math.max(brake, Math.abs(pilot.along(c)));
            }
        }
        double speed = Math.abs(pilot.forwardSpeed(motion));
        double front = Math.abs(lx) * reachX + Math.abs(lz) * reachZ;
        double needed = speed * speed / (2.0 * brake) + front + RUNWAY_MARGIN;
        int startX = Math.floorDiv(Mth.floor(middle.x), cell);
        int startZ = Math.floorDiv(Mth.floor(middle.z), cell);
        for (double d = 0.0; d <= needed; d += cell * 0.5) {
            int cx = Math.floorDiv(Mth.floor(middle.x + wx * d), cell);
            int cz = Math.floorDiv(Mth.floor(middle.z + wz * d), cell);
            if (Math.abs(cx - startX) <= 0 && Math.abs(cz - startZ) <= 0) {
                continue; // where it is now: it's there already
            }
            byte cell2 = ground.cell(cx, 0, cz);
            if (cell2 != PathSearch.Grid.FREE) {
                return String.format(java.util.Locale.ROOT, "%s %.0f blocks ahead, needs %.0f clear",
                        cell2 == PathSearch.Grid.UNKNOWN ? "unloaded ground" : "uneven ground, a drop or something in the way", d, needed);
            }
        }
        return null;
    }

    /** Flying while learning: how far ahead it looks (s of travel, at least and at most blocks). */
    private static final double AIR_LOOK_TIME = 5.0;
    private static final double AIR_LOOK_MIN = 32.0;
    private static final double AIR_LOOK_MAX = 128.0;
    /** Ways round tried when the way it's going is blocked (radians): up, and turned either way. */
    private static final double AIR_UP = 0.45;
    private static final double AIR_TURN = 0.6;
    private boolean airDangerLogged;
    /** What the forces on it (gravity aside) accelerate it by this tick, on {@link Motion}'s axes; null if unknown. */
    @Nullable
    private double[] forces;

    @Nullable
    double[] forces() {
        return forces;
    }

    /** Keeps learning while it flies and keeps it out of trouble meanwhile (see {@link FlightTuner}). */
    private final FlightTuner tuner = new FlightTuner();

    /**
     * Before the controls go out: in the air, the safety check (recovering overrides what was decided), else, flying
     * on what it learned, maybe a nudge.
     */
    private void guardFlight(ServerLevel level) {
        if (subLevel == null || motion == null || motion.onGround || !airborne() || still.running() || !(airLearned || learner.wantsSafety())) {
            tuner.stopNudging();
            return;
        }
        boolean learning = learner.running();
        // Recovering uses what's known to tip it; nothing known about tipping yet, it can't, and the test's own
        // climbing back (with what took it off) is all there is.
        boolean canTip = false;
        for (Control c : list) {
            canTip |= Math.abs(c.effect[Motion.TILT_X]) + Math.abs(c.effect[Motion.TILT_Z]) > 0.01;
        }
        if (canTip && !pilot.hovers() && tuner.unsafe(motion, pilot, heightNow)) {
            if (!recoveryLogged) {
                recoveryLogged = true;
                com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] safety: {}, recovering", tuner.why());
                if (blackBox != null) {
                    blackBox.note(level.getGameTime(), "SAFETY: " + tuner.why() + ", recovering");
                }
            }
            tuner.stopNudging();
            tuner.recover(motion, list, pilot);
            if (learning) {
                learner.safetyTook();
            }
            return;
        }
        if (recoveryLogged) {
            recoveryLogged = false;
            com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] safety: clear again");
            if (blackBox != null) {
                blackBox.note(level.getGameTime(), "SAFETY: clear again");
            }
        }
        if (!learning && airLearned && !pilot.hovers() && !returning) {
            tuner.nudge(list, pilot, TICK);
        } else {
            tuner.stopNudging();
        }
    }

    private boolean recoveryLogged;

    /** How far its underside is above the ground under its middle (blocks); other ships aren't counted. */
    private double clearance(ServerLevel level) {
        Vector3d middle = middle(subLevel);
        double bottom = middle.y - halfHeight;
        // Under its middle and toward each side: a wide vehicle over a dip in the middle is still on the ground.
        double reach = radius * CLEARANCE_SPREAD;
        double lowest = clearanceAt(level, middle.x, middle.z, bottom);
        if (reach >= 1.0) {
            lowest = Math.min(lowest, clearanceAt(level, middle.x + reach, middle.z, bottom));
            lowest = Math.min(lowest, clearanceAt(level, middle.x - reach, middle.z, bottom));
            lowest = Math.min(lowest, clearanceAt(level, middle.x, middle.z + reach, bottom));
            lowest = Math.min(lowest, clearanceAt(level, middle.x, middle.z - reach, bottom));
        }
        return lowest;
    }

    /** How far its middle's share of the vehicle reaches out for the clearance (of its radius). */
    private static final double CLEARANCE_SPREAD = 0.6;

    private double clearanceAt(ServerLevel level, double wx, double wz, double bottom) {
        int x = Mth.floor(wx);
        int z = Mth.floor(wz);
        int top = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        if (top <= bottom + 1.0) {
            return bottom - top;
        }
        // Something over it (an island, a roof): the ground is the first solid block under its underside.
        if (!level.hasChunkAt(new net.minecraft.core.BlockPos(x, Mth.floor(bottom), z))) {
            return CLEARANCE_LOOK;
        }
        net.minecraft.core.BlockPos.MutableBlockPos at = new net.minecraft.core.BlockPos.MutableBlockPos(x, Mth.floor(bottom), z);
        for (int dy = 0; dy < CLEARANCE_LOOK; dy++) {
            at.setY(Mth.floor(bottom) - dy);
            if (at.getY() < level.getMinBuildHeight()) {
                break;
            }
            if (!level.getBlockState(at).getCollisionShape(level, at).isEmpty()) {
                return bottom - (at.getY() + 1);
            }
        }
        return CLEARANCE_LOOK;
    }

    /** How far down (blocks) the ground under it is looked for when something is over it. */
    private static final int CLEARANCE_LOOK = 256;

    /** What {@link #overstressed} said this tick, for the black box. */
    private boolean overstressedNow;

    /**
     * Flying while it learns (climbing out, the air test): whether what's ahead along the way it's going (islands,
     * builds, other vehicles, the ground) is clear, and if not, whether climbing or turning either way is.
     */
    private void watchAirAhead() {
        ServerLevel level = (ServerLevel) level();
        if (radius == 0.0) {
            measure(level, subLevel);
        }
        double speed = velocity.length();
        if (speed < 1.0) {
            learner.setAirDanger(false, false, false, 0.0, 0.0);
            return;
        }
        Vector3d middle = middle(subLevel);
        double look = Math.clamp(speed * AIR_LOOK_TIME, AIR_LOOK_MIN, AIR_LOOK_MAX);
        int cell = PathSearch.cellSize(radius, halfHeight, false);
        LevelGrid world = new LevelGrid(level, subLevel, middle, cell, ceiling - CEILING_MARGIN + halfHeight);
        PathSearch map = new PathSearch(world, middle, middle, 1.0, radius, halfHeight, false, false);
        Vector3d way = new Vector3d(velocity).normalize();
        if (map.clear(middle, new Vector3d(way).mul(look).add(middle))) {
            airDangerLogged = false;
            learner.setAirDanger(false, false, false, 0.0, 0.0);
            return;
        }
        double across = Math.hypot(way.x, way.z);
        double hx = across > 1.0E-6 ? way.x / across : 1.0;
        double hz = across > 1.0E-6 ? way.z / across : 0.0;
        Vector3d up = new Vector3d(hx * Math.cos(AIR_UP), Math.sin(AIR_UP), hz * Math.cos(AIR_UP)).mul(look).add(middle);
        boolean upClear = map.clear(middle, up);
        // Turned either way, level: the first that's clear (left, then right; either is fine).
        boolean turnClear = false;
        double tx = 0.0;
        double tz = 0.0;
        for (double side : new double[] {1.0, -1.0}) {
            double a = AIR_TURN * side;
            double x = hx * Math.cos(a) - hz * Math.sin(a);
            double z = hx * Math.sin(a) + hz * Math.cos(a);
            if (map.clear(middle, new Vector3d(x * look, 0.0, z * look).add(middle))) {
                turnClear = true;
                tx = x;
                tz = z;
                break;
            }
        }
        if (!airDangerLogged) {
            airDangerLogged = true;
            com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] flying while learning: something in the way within {} blocks ({}), avoiding it",
                    Math.round(look), upClear && turnClear ? "climbing and turning" : upClear ? "climbing" : turnClear ? "turning" : "no clear way, climbing and turning");
        }
        learner.setAirDanger(true, upClear, turnClear, tx, tz);
    }

    // ---------------------------------------------------------------- black box

    /** The flight recorder while it learns and flies back (see {@link BlackBox}); null otherwise. */
    @Nullable
    private BlackBox blackBox;
    /** The controls in the order the black box numbers them. */
    private List<Control> boxControls = List.of();
    private double boxStartY;
    private boolean boxPauseNoted;

    private void startBlackBox() {
        stopBlackBox();
        if (!(level() instanceof ServerLevel server) || subLevel == null) {
            return;
        }
        boxControls = new ArrayList<>(list);
        List<String> names = new ArrayList<>();
        for (Control c : boxControls) {
            Link link = linkOf(c);
            names.add(link == null ? "?" : server.getBlockState(link.pos()).getBlock().builtInRegistryHolder().key().location().getPath()
                    + (link.isKey() ? " key " + Typewriters.name(link.key()) : "") + " at "
                    + link.pos().subtract(controller.getBlockPos()).toShortString());
        }
        boxStartY = middle(subLevel).y;
        blackBox = BlackBox.start(server.getServer().getServerDirectory().resolve(com.reetro.lostinthesky.LostInTheSky.MODID).resolve("blackbox"),
                "controller at " + controller.getBlockPos().toShortString(), names);
    }

    private void recordBlackBox(@Nullable String step) {
        if (blackBox == null || subLevel == null || motion == null) {
            return;
        }
        Control testing = learner.running() ? learner.testing() : null;
        int index = testing == null ? -1 : boxControls.indexOf(testing);
        String crash = blackBox.record(level().getGameTime(), step != null ? step : learner.passName() + " " + learner.done() + "/" + learner.total(),
                index < 0 ? "-" : "c" + index, middle(subLevel), boxStartY, motion, velocity, pilot.forwardSpeed(motion),
                overstressedNow, boxControls, learner.running() ? learner.blackBoxState(boxControls)
                        : lastPlane != null && pilot.needsSpeed() && !motion.grounded() ? String.format(java.util.Locale.ROOT,
                        "autopilot %s; bank %+.2f nose %+.2f turn %+.3f hold y %.0f; %s; %s", lastPlane.why(), lastPlane.bank(),
                        lastPlane.noseUp(), lastPlane.turnRate(), lastPlane.height(), pilot.attitude.describe(), autopilot.routeNote() + "; assist " + assist.describe()) : "-", forces,
                heightNow);
        if (crash != null) {
            // A crash is noted (the black box has the line, and the log), and nothing is stopped for it.
            com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] black box: it crashed, see {}", blackBox.file().toAbsolutePath());
        }
    }

    /** Why learning stopped, if it crashed while learning; null otherwise. Cleared by relearning. */
    @Nullable
    private String crashed;
    private boolean crashAnnounced;

    boolean crashed() {
        return crashed != null;
    }

    /** Once, for the chat: that it crashed and learning stopped. */
    boolean takeCrashAnnouncement() {
        if (crashed == null || crashAnnounced) {
            return false;
        }
        crashAnnounced = true;
        return true;
    }

    /** Until when the black box keeps recording after learning (game time). */
    private long flightRecordUntil = -1;
    private static final int FLIGHT_RECORD = 90 * 20;
    /**
     * Needing its speed, the controls that take the push away while held are pressed in short goes only: two that undo
     * each other (A and D) aren't both pressed, only what one does more than the other, and all of them together are
     * held at most {@link #CUT_DUTY} of the time, each in proportion, so the way they're wanted to work survives.
     */
    private void limitCutters() {
        List<Control> cutters = new ArrayList<>();
        for (Control control : list) {
            if (control.cuts > CUTS_PUSH && control.min >= 0.0) {
                cutters.add(control);
            }
        }
        for (int i = 0; i < cutters.size(); i++) {
            for (int j = i + 1; j < cutters.size(); j++) {
                Control a = cutters.get(i);
                Control b = cutters.get(j);
                if (Pilot.opposes(a, b)) {
                    double both = Math.min(Math.max(0.0, a.value), Math.max(0.0, b.value));
                    a.value -= both;
                    b.value -= both;
                }
            }
        }
        double total = 0.0;
        for (Control c : cutters) {
            total += Math.max(0.0, c.value);
        }
        if (total > CUT_DUTY) {
            for (Control c : cutters) {
                c.value = Math.max(0.0, c.value) * CUT_DUTY / total;
            }
        }
    }


    /** Switched off, a push along over this (blocks/s²) means something's still running. */
    private static final double STILL_PUSHED = 2.0;
    /** Taking away more than this share of the push counts (see {@link Control#cuts}). */
    private static final double CUTS_PUSH = 0.2;
    /** Such a control is held at most this share of the time while it needs its speed. */
    private static final double CUT_DUTY = 0.3;
    /** A take-off starts a black box at most this often (ticks). */
    private static final int TAKEOFF_BOX_GAP = 60 * 20;
    private long lastTakeoffBox = -TAKEOFF_BOX_GAP;

    /** Every tick, not learning: the black box goes on through the first of driving it, then it's saved. */
    private void recordFlight() {
        // Anything still to learn (the wiring check and timing stored levels come before the held-still tests) is
        // the learning's own box.
        if (learning() || needsToLearn() || pin.pinned() || returning || level() == null) {
            return;
        }
        if (blackBox == null && crashed == null && outputsOn && pilot.rolling() && level().getGameTime() - lastTakeoffBox >= TAKEOFF_BOX_GAP) {
            // A take-off with what it learned before (loaded, not just learned): recorded too.
            lastTakeoffBox = level().getGameTime();
            startBlackBox();
            if (blackBox != null) {
                blackBox.note(level().getGameTime(), "take-off with what it knew; recording " + FLIGHT_RECORD / 20 + " s");
            }
            flightRecordUntil = level().getGameTime() + FLIGHT_RECORD;
        }
        if (blackBox == null) {
            return;
        }
        if (level().getGameTime() > flightRecordUntil) {
            if (flightRecordUntil >= 0) {
                stopBlackBox(); // only a box it's been keeping on after learning or a take-off
                flightRecordUntil = -1;
            }
            return;
        }
        recordBlackBox(!motion.grounded() ? "flying" : pilot.rolling() ? "take-off roll" : "driving, on the ground");
    }

    private void stopBlackBox() {
        if (blackBox != null) {
            blackBox.flush();
            com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] black box saved: {}", blackBox.file().toAbsolutePath());
            blackBox = null;
        }
    }

    /** Where it was when learning began (the controller's position); it flies back there after learning in the air. */
    @Nullable
    private Vector3d home;
    private boolean returning;
    private int returnTicks;
    /** Flying back: this far above where it started (blocks), close enough within this, given up after this long (ticks). */
    private static final double RETURN_HEIGHT = 30.0;
    private static final double RETURN_RANGE = 16.0;
    private static final int RETURN_TICKS = 20 * 120;

    /** Flying back to where learning began, before the graph takes over. */
    boolean returning() {
        return returning;
    }

    /** A tick of flying back. True once it's there (circling over it) or has given up. */
    boolean returnHome(ServerLevel level) {
        if (home == null || ++returnTicks > RETURN_TICKS) {
            returning = false;
            stopBlackBox();
            return true;
        }
        boolean there = driveTo(level, new Vector3d(home).add(0.0, RETURN_HEIGHT, 0.0), RETURN_RANGE);
        recordBlackBox("returning home");
        if (there) {
            returning = false;
        }
        if (!returning) {
            stopBlackBox();
        }
        return there;
    }

    /** Redstone (keys, levers, links, throttles, ...): it may go through anything, a toggle latch included. */
    private boolean isRedstone(Link link) {
        Control control = controls.get(link);
        return control != null && control.min == 0.0;
    }

    // ---------------------------------------------------------------- telling players

    /** The last thing announced, so each test is told once; and the take-off run's presses told this run. */
    private String announced = "";
    private final Set<Control> pressAnnounced = new HashSet<>();
    private double shownProgress;
    /** Of the learning bar: the wiring check, then calibrating stored levels, then the rest held still. */
    private static final double WIRING_SHARE = 0.15;
    private static final double CALIBRATE_SHARE = 0.1;
    /** About how long one run of a stored level takes, for the bar (ticks). */
    private static final double CALIBRATE_RUN_GUESS = 80.0;

    /** How far learning has got, 0 to 1: the wiring check, then the learner's stages. Never goes back within a learning. */
    double learnProgress() {
        double now;
        if (circuits.checking()) {
            now = WIRING_SHARE * circuits.progress();
        } else if (still.running()) {
            now = WIRING_SHARE + CALIBRATE_SHARE + (1.0 - WIRING_SHARE - CALIBRATE_SHARE) * still.progress();
        } else if (calibrating != null) {
            // Timing a stored level: three runs (down to the bottom, up, down), each by how long it's been at it.
            double run = Math.min(0.9, (level().getGameTime() - phaseSince) / Math.max(20.0, CALIBRATE_RUN_GUESS));
            now = WIRING_SHARE + CALIBRATE_SHARE * Math.min(1.0, (calibratePhase + run) / 3.0);
        } else {
            now = shownProgress;
        }
        shownProgress = Math.max(shownProgress, now);
        return shownProgress;
    }

    /** A control's name for players: its block, and a typewriter's key. */
    /** A control's name for the log. */
    private String controlLabel(Link link) {
        return level() == null ? link.toString() : controlName(link).getString();
    }

    private Component controlName(Link link) {
        MutableComponent name = level().getBlockState(link.pos()).getBlock().getName().copy();
        return link.isKey() ? name.append(" key " + Typewriters.name(link.key())) : name;
    }

    @Nullable
    private Link linkOf(@Nullable Control control) {
        if (control != null) {
            for (Map.Entry<Link, Control> entry : controls.entrySet()) {
                if (entry.getValue() == control) {
                    return entry.getKey();
                }
            }
        }
        return null;
    }

    /** What each throttle-like control found about its range, from the save, until it's next driven. */
    private final Map<Link, CompoundTag> rampSaved = new java.util.HashMap<>();

    /** Learning ended with no control doing anything at all, for the chat. */
    private boolean nothingWorked;

    /** Controls whose push came and went while held, for the chat. */
    private final List<Link> notRunning = new ArrayList<>();

    /** What's being tested now, for the chat, once each time it changes; null if nothing new. */
    @Nullable
    Component takeAnnouncement() {
        if (nothingWorked) {
            nothingWorked = false;
            return Component.translatable("message.lost_in_the_sky.ai.nothing_worked");
        }
        if (!notRunning.isEmpty()) {
            return Component.translatable("message.lost_in_the_sky.ai.not_running", controlName(notRunning.remove(0)));
        }
        double[] shortRunway = learner.takeShortRunway();
        if (shortRunway != null) {
            return Component.translatable("message.lost_in_the_sky.ai.short_runway", Math.round(shortRunway[0]), Math.round(shortRunway[1]));
        }
        String key;
        Component message;
        if (circuits.checking()) {
            Link link = circuits.checkingNow();
            if (link == null) {
                return null;
            }
            key = "circuit " + link;
            message = Component.translatable("message.lost_in_the_sky.ai.testing", controlName(link),
                    Component.translatable("message.lost_in_the_sky.ai.stage.circuit"));
        } else if (still.running()) {
            Link link = linkOf(still.testing());
            if (link == null) {
                return null;
            }
            key = "still " + link;
            message = Component.translatable("message.lost_in_the_sky.ai.testing", controlName(link),
                    Component.translatable("message.lost_in_the_sky.ai.stage.still"));
        } else if (learner.running()) {
            String stage = learner.stageKey();
            Link link = linkOf(learner.testing());
            if (stage.startsWith("takeoff.")) {
                if (stage.equals("takeoff.line_up")) {
                    pressAnnounced.clear();
                }
                if (stage.equals("takeoff.rest")) {
                    return null;
                }
                if (stage.equals("takeoff.press")) {
                    if (link == null || !pressAnnounced.add(learner.testing())) {
                        return null;
                    }
                    key = stage + " " + link;
                    message = Component.translatable("message.lost_in_the_sky.ai.testing", controlName(link),
                            Component.translatable("message.lost_in_the_sky.ai.stage." + stage));
                } else {
                    key = stage;
                    message = Component.translatable("message.lost_in_the_sky.ai.stage." + stage);
                }
            } else {
                if (link == null) {
                    return null;
                }
                key = stage + " " + link;
                message = Component.translatable("message.lost_in_the_sky.ai.testing", controlName(link),
                        Component.translatable("message.lost_in_the_sky.ai.stage." + stage));
            }
        } else {
            announced = "";
            return null;
        }
        if (key.equals(announced)) {
            return null;
        }
        announced = key;
        return message;
    }

    /** Logs each test as it starts: what's being tried and what every control was really sent then. */
    private void logTest() {
        String test = learner.running() ? learner.passName() + " " + learner.done() : "done";
        if (test.equals(loggedTest)) {
            return;
        }
        loggedTest = test;
        StringBuilder sent = new StringBuilder();
        controls.forEach((link, control) -> sent.append(String.format(java.util.Locale.ROOT, " | %s %s: value %.2f sent %.2f%s",
                level().getBlockState(link.pos()).getBlock().builtInRegistryHolder().key().location().getPath(),
                link.pos().subtract(controller.getBlockPos()).toShortString(), control.value, control.sent,
                learner.running() && learner.testing() == control ? " (testing)" : "")));
        com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] test {} of {}{}{}", test, learner.total(),
                motion.onGround ? " on the ground" : " in the air", sent);
    }

    // ---------------------------------------------------------------- insides

    /**
     * How far the vehicle reaches from its middle: its own blocks, its moving parts (contraptions, such as big
     * propellers, aren't blocks any more) and whatever is joined to it. Height allows for how far it has been leaning.
     */
    private void measure(ServerLevel level, SubLevel subLevel) {
        BoundingBox3ic own = subLevel.getPlot().getBoundingBox();
        Vector3d center = new Vector3d((own.minX() + own.maxX() + 1) * 0.5, (own.minY() + own.maxY() + 1) * 0.5,
                (own.minZ() + own.maxZ() + 1) * 0.5);
        Vector3d reach = new Vector3d();
        Set<SubLevel> parts = new HashSet<>(SubLevelHelper.getConnectedChain(subLevel));
        parts.add(subLevel);
        for (SubLevel part : parts) {
            BoundingBox3ic bounds = part.getPlot().getBoundingBox();
            AABB box = new AABB(bounds.minX(), bounds.minY(), bounds.minZ(), bounds.maxX() + 1, bounds.maxY() + 1, bounds.maxZ() + 1);
            stretch(reach, center, subLevel, part, box);
            for (AbstractContraptionEntity entity : level.getEntitiesOfClass(AbstractContraptionEntity.class, box.inflate(2.0),
                    entity -> Sable.HELPER.getContaining(entity) == part)) {
                stretch(reach, center, subLevel, part, entity.getBoundingBox());
            }
        }
        radius = Math.hypot(reach.x, reach.z);
        reachX = reach.x;
        reachZ = reach.z;
        // Leaning, a long vehicle reaches higher and lower. Remember it for a while: it's likely to lean again.
        Vector3d up = subLevel.logicalPose().orientation().transformInverse(new Vector3d(0.0, 1.0, 0.0));
        double leaning = Math.abs(up.x) * reach.x + Math.abs(up.y) * reach.y + Math.abs(up.z) * reach.z - reach.y;
        lean = Math.max(Math.min(leaning, radius * MAX_LEAN), lean - 0.25);
        halfHeight = reach.y + Math.max(0.0, lean);
    }

    /** Stretches {@code reach} to take in a box in a part's plot. */
    private static void stretch(Vector3d reach, Vector3dc center, SubLevel self, SubLevel part, AABB box) {
        for (int i = 0; i < 8; i++) {
            Vector3d corner = new Vector3d((i & 1) == 0 ? box.minX : box.maxX, (i & 2) == 0 ? box.minY : box.maxY,
                    (i & 4) == 0 ? box.minZ : box.maxZ);
            if (part != self) {
                self.logicalPose().transformPositionInverse(part.logicalPose().transformPosition(corner));
            }
            reach.max(corner.sub(center).absolute());
        }
    }

    /**
     * Sets a control. Returns what it was really set to (a speed controller may refuse to switch yet; a typewriter key is
     * only down or up, down from half way).
     */
    private double output(Link link, double value) {
        BlockPos pos = link.pos();
        Level level = level();
        if (level == null || !level.isLoaded(pos)) {
            return Double.NaN;
        }
        if (link.isKey()) {
            return Typewriters.set(level, pos, link.key(), value >= 0.5) ? 1.0 : 0.0;
        }
        Control control = controls.get(link);
        return CreateControls.set(level, pos, value, control == null ? new Control(0.0) : control);
    }

    // ---------------------------------------------------------------- saving and sync

    boolean frontFlipped() {
        return frontFlipped;
    }

    /**
     * Swaps its front and back. What it learned still holds, except what only works on the move: that was measured
     * against speed forward, which now has the other sign.
     */
    void flipFront() {
        frontFlipped = !frontFlipped;
        for (Control control : controls.values()) {
            control.learnedSpeed = -control.learnedSpeed;
        }
        pilot.reset();
        forgetRoute();
    }

    private Direction facing() {
        return controller.getBlockState().getValue(AiControllerBlock.HORIZONTAL_FACING);
    }

    /**
     * Links are saved as seen from the controller, along with which way it faced, so a ship that's moved, copied, or
     * saved to a file and placed again (turned, perhaps) keeps its links and what it learned.
     */
    void write(CompoundTag tag, boolean clientPacket) {
        BlockPos origin = controller.getBlockPos();
        tag.putInt("links_facing", facing().get2DDataValue());
        tag.putBoolean("front_flipped", frontFlipped);
        tag.putBoolean("air_learned", airLearned);
        tag.putDouble("min_speed", pilot.minSpeedSet());
        if (!Double.isNaN(pilot.gravity())) {
            tag.putDouble("rest_lift", pilot.restUp());
            tag.putDouble("weight", pilot.gravity());
        }
        if (Double.isFinite(ceiling)) {
            tag.putDouble("ceiling", ceiling);
        }
        ListTag list = new ListTag();
        controls.forEach((link, control) -> {
            CompoundTag entry = new CompoundTag();
            entry.putLong("offset", link.pos().subtract(origin).asLong());
            if (link.isKey()) {
                entry.putInt("key", link.key());
            }
            entry.putDouble("min", control.min);
            CompoundTag circuit = circuits.write(link, origin);
            if (circuit != null) {
                entry.put("circuit", circuit);
            }
            Circuits.Ramp ramp = circuits.ramp(link);
            CompoundTag rampTag = ramp != null ? ramp.save() : rampSaved.get(link);
            if (rampTag != null && !rampTag.isEmpty()) {
                entry.put("ramp", rampTag);
            }
            entry.putInt("speed_limit", control.speedLimit);
            // Sent to clients too: Create's Schematic and Quill saves ships from the client's copy, and a ship saved
            // with what it learned doesn't test its controls again when it's placed or spawned.
            if (control.learned) {
                for (int axis = 0; axis < Motion.AXES; axis++) {
                    entry.putDouble("effect" + axis, control.effect[axis]);
                }
                entry.putDouble("lag_seconds", control.lag);
                entry.putDouble("learned_forward_speed", control.learnedSpeed);
                entry.putDouble("slows", control.slows);
                entry.putBoolean("integrates", control.integrates);
                entry.putBoolean("inverted", control.inverted);
                entry.putBoolean("aero", control.aero);
                entry.putDouble("best", control.best);
                entry.putDouble("cuts", control.cuts);
                entry.putDouble("position", control.position);
                entry.putDouble("position_range", control.range);
                entry.putDouble("actual", control.actual);
                entry.putDouble("value", control.value);
            }
            list.add(entry);
        });
        tag.put("controls", list);
        ListTag gunList = new ListTag();
        guns.forEach((pos, number) -> {
            CompoundTag entry = new CompoundTag();
            entry.putLong("offset", pos.subtract(origin).asLong());
            entry.putInt("number", number);
            gunList.add(entry);
        });
        tag.put("cannons", gunList);
    }

    void read(CompoundTag tag, boolean clientPacket) {
        BlockPos origin = controller.getBlockPos();
        // The client may not know yet which way it faces, and is never sent anything that has been turned.
        frontFlipped = tag.getBoolean("front_flipped");
        airLearned = tag.getBoolean("air_learned");
        pilot.setMinSpeed(airLearned ? tag.getDouble("min_speed") : 0.0);
        // Learned held still before its weight was kept: forces were measured all the same, so weigh it as usual.
        pilot.setLift(tag.contains("weight") ? tag.getDouble("rest_lift") : 0.0,
                tag.contains("weight") ? tag.getDouble("weight") : (airLearned ? 11.0 : Double.NaN));
        ceiling = tag.contains("ceiling") ? tag.getDouble("ceiling") : Double.POSITIVE_INFINITY;
        int turns = clientPacket || !tag.contains("links_facing") ? 0
                : Math.floorMod(facing().get2DDataValue() - tag.getInt("links_facing"), 4);
        Rotation rotation = Rotation.values()[turns]; // in order, a quarter turn clockwise each
        controls.clear();
        circuits.clear();
        ListTag list = tag.getList("controls", Tag.TAG_COMPOUND);
        for (int i = 0; i < Math.min(list.size(), MAX_LINKS); i++) {
            CompoundTag entry = list.getCompound(i);
            Control control = new Control(entry.getDouble("min"));
            control.speedLimit = entry.contains("speed_limit") ? entry.getInt("speed_limit") : -1;
            // "lag" is what versions that misread redstone saved: learn again.
            // A nonzero "learned_speed" was measured when forward was the other way: learn again.
            // "knows_up" is from the version that learned while flying, which could learn things backwards: learn again.
            if (entry.contains("lag_seconds") && entry.getDouble("learned_speed") == 0.0 && !entry.contains("knows_up")) {
                for (int axis = 0; axis < Motion.AXES; axis++) {
                    control.effect[axis] = entry.getDouble("effect" + axis);
                }
                for (int turn = 0; turn < turns; turn++) {
                    double x = control.effect[0];
                    control.effect[0] = -control.effect[2];
                    control.effect[2] = x;
                    double tilt = control.effect[Motion.TILT_X];
                    control.effect[Motion.TILT_X] = -control.effect[Motion.TILT_Z];
                    control.effect[Motion.TILT_Z] = tilt;
                }
                control.lag = entry.getDouble("lag_seconds");
                control.learnedSpeed = entry.getDouble("learned_forward_speed");
                control.slows = entry.getDouble("slows");
                control.integrates = entry.getBoolean("integrates");
                control.inverted = entry.getBoolean("inverted");
                control.aero = entry.getBoolean("aero");
                control.best = entry.contains("best") ? Math.clamp(entry.getDouble("best"), 0.05, 1.0) : 1.0;
                control.cuts = Math.clamp(entry.getDouble("cuts"), 0.0, 1.0);
                if (!entry.contains("inverted")) {
                    control.learned = false; // learned before it could tell a control that works the other way round
                }
                control.position = entry.getDouble("position");
                control.range = entry.contains("position_range") ? entry.getDouble("position_range") : 1.0;
                control.actual = entry.getDouble("actual");
                control.value = entry.getDouble("value");
                // Saved before brakes were told from steering: learn again.
                control.learned = control.learnedSpeed == 0.0 || entry.contains("slows");
            }
            // "pos" is from before links were saved relative to the controller.
            BlockPos pos = entry.contains("offset")
                    ? origin.offset(BlockPos.of(entry.getLong("offset")).rotate(rotation)) : BlockPos.of(entry.getLong("pos"));
            Link link = new Link(pos, entry.contains("key") ? entry.getInt("key") : NO_KEY);
            controls.put(link, control);
            if (entry.contains("circuit")) {
                circuits.read(link, entry.getCompound("circuit"), origin, rotation);
            }
            if (entry.contains("ramp")) {
                rampSaved.put(link, entry.getCompound("ramp"));
            }
        }
        guns.clear();
        ListTag gunList = tag.getList("cannons", Tag.TAG_COMPOUND);
        for (int i = 0; i < Math.min(gunList.size(), MAX_LINKS); i++) {
            CompoundTag entry = gunList.getCompound(i);
            int number = entry.getInt("number");
            guns.put(origin.offset(BlockPos.of(entry.getLong("offset")).rotate(rotation)), number > 0 ? number : freeCannonNumber());
        }
        outputsOn = true; // whatever they were left at, shutDown() has to be able to clear it
    }
}
