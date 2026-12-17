package com.reetro.lostinthesky.ai;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.SubLevelHelper;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import com.reetro.lostinthesky.ai.graph.AiContext;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.PlotChunkHolder;
import java.util.ArrayList;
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
    /** Share of its radius a vehicle's height can grow by for leaning. */
    private static final double MAX_LEAN = 0.35;

    private final AiControllerBlockEntity controller;
    /** By where they are (plot coordinates, so they move with the vehicle). */
    private final Map<Link, Control> controls = new LinkedHashMap<>();

    /** No key: a control that's a whole block (an emitter or a speed controller). */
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
    private final Pilot pilot = new Pilot();
    private final PathFollower navigator = new PathFollower();
    @Nullable
    private PathSearch.Grid grid;
    private long gridTime;
    private int gridCell;
    private long sizeTime = Long.MIN_VALUE / 2;
    private double radius;
    private double halfHeight;
    private double lean;
    private boolean locked;
    /** Its front is the side away from the controller's shaft, not the shaft side (the editor's Front button). */
    private boolean frontFlipped;
    /** Its controls are being worked, and have to be set; otherwise they're left as they are. */
    private boolean active;
    private boolean outputsOn;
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
        for (Control control : controls.values()) {
            control.forget();
        }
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
                pilot.canMove(), pilot.canFly(), pilot.canTurn(), pilot.parked(), motion.onGround,
                motion.speed[0], motion.speed[1], motion.speed[2], motion.speed[Motion.YAW]));
        guns.forEach((pos, number) -> lines.add("cannon " + number + " at " + pos.subtract(controller.getBlockPos()).toShortString()
                + ": " + (level() == null ? "?" : CannonFiring.describe(level(), pos))));
        controls.forEach((link, c) -> lines.add(String.format(java.util.Locale.ROOT,
                "%s %s: value %.2f actual %.2f | %s%s | effect (%.1f, up %.1f, %.1f, turn %.2f)%s lag %.1f",
                link.isKey() ? "typewriter key " + Typewriters.name(link.key())
                        + (level() != null && Typewriters.isDown(level(), link.pos(), link.key()) ? " (down)" : " (up)")
                        : c.min < 0.0 ? "shaft" : "redstone",
                link.pos().subtract(controller.getBlockPos()).toShortString(), c.value, c.actual,
                c.learned ? "known" : "unknown", c.brakes() ? ", brakes" : "", c.effect[0], c.effect[1], c.effect[2], c.effect[3],
                c.learnedSpeed != 0.0 ? String.format(java.util.Locale.ROOT, " on the move at %.1f", c.learnedSpeed) : "", c.lag)));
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
        var block = level().getBlockState(pos).getBlock();
        return block instanceof AiRedstoneEmitterBlock || block instanceof AiSpeedControllerBlock
                || CannonFiring.isMount(level().getBlockState(pos)) || Typewriters.isTypewriter(level().getBlockState(pos));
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
                if (section.hasOnlyAir() || !section.maybeHas(state -> state.getBlock() instanceof AiRedstoneEmitterBlock
                        || state.getBlock() instanceof AiSpeedControllerBlock || CannonFiring.isMount(state)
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
            output(block, 0.0);
            controls.remove(block);
        } else if (controls.size() < MAX_LINKS) {
            boolean shaft = level() != null && level().getBlockEntity(pos) instanceof AiSpeedControllerBlockEntity;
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
        controller.sendData();
        controller.setChanged();
    }

    // ---------------------------------------------------------------- every tick

    /** Call first every tick. */
    void update(ServerLevel level) {
        // Off a ship it may still be being built, controller first.
        if (isOnShip() && level.getGameTime() % 20 == 0 && controls.keySet().removeIf(link -> level.isLoaded(link.pos())
                && (!isControl(link.pos()) || isGun(link.pos())
                || link.isKey() != Typewriters.isTypewriter(level.getBlockState(link.pos()))
                || link.isKey() && !Typewriters.hasKey(level, link.pos(), link.key())))) {
            linksChanged();
        }
        if (isOnShip() && level.getGameTime() % 20 == 0 && syncTypewriters(level)) {
            linksChanged();
        }
        if (isOnShip() && level.getGameTime() % 20 == 0 && guns.keySet().removeIf(pos -> level.isLoaded(pos) && !isGun(pos))) {
            controller.sendData();
            controller.setChanged();
        }
        tickFiring(level);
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
        locked = subLevel != null && PhysicsLock.isLocked(level, subLevel);
        active = false;
    }

    /** Takes in how it's moving; before anything that drives it. */
    void sense() {
        list = new ArrayList<>(controls.values());
        motion = new Motion(subLevel.logicalPose().orientation(), velocity, spin);
        motion.onGround = onGround(level(), subLevel);
        Direction forward = frontFlipped ? facing().getOpposite() : facing();
        pilot.setHint(forward.getStepX(), forward.getStepZ());
        pilot.observe(motion, list, TICK);
        if (!needsToLearn()) {
            pilot.survey(list);
        }
        active = true;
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
        if (active && level.getGameTime() % OUTPUT_TICKS == 0) {
            controls.forEach((link, control) -> output(link, control.min < 0.0 ? control.value : control.power() / 15.0));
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
            LevelGrid world = new LevelGrid(level, subLevel, middle, cell);
            grid = flat ? new GroundGrid(level, world, cell, middle.y - halfHeight, middle) : world;
            gridCell = cell;
            gridTime = level.getGameTime();
        }
        PathFollower.Orders orders = navigator.update(grid, middle, velocity, middleGoal, range, radius, halfHeight, flat);
        pilot.setTopSpeed(Math.min(orders.speed(), controller.topSpeed()));
        pilot.setMayPark(orders.stop());
        pilot.setRunway(orders.runway());
        pilot.drive(motion, list, new Vector3d(orders.point()).sub(middle), orders.range(), orders.careful(), orders.brake());
        return pilot.parked();
    }

    /** Stops where it is and stays up. */
    void holdStill() {
        navigator.reset();
        pilot.setMayPark(true);
        pilot.setRunway(0.0);
        pilot.drive(motion, list, new Vector3d(), 1.0, true, true);
    }

    /** Everything off. */
    void shutDown() {
        ceaseFire(0);
        learner.cancel();
        pilot.reset();
        forgetRoute();
        for (Control control : controls.values()) {
            control.value = 0.0;
            control.actual = 0.0;
        }
        if (outputsOn) {
            allOff();
        }
    }

    /** Leaves every control as it is: shutting off a burner would drop it the moment it's unlocked. */
    void leaveAlone() {
        pilot.reset();
    }

    /** Where it's going has changed: look for a new way. */
    void forgetRoute() {
        navigator.reset();
        grid = null;
    }

    /** Sets all its controls to zero, now. */
    void allOff() {
        outputsOn = false;
        controls.keySet().forEach(link -> output(link, 0.0));
    }

    // ---------------------------------------------------------------- learning

    boolean learning() {
        return learner.running();
    }

    /** Which control it's learning, from 1. */
    int learned() {
        return learner.done();
    }

    int learnTotal() {
        return learner.total();
    }

    boolean needsToLearn() {
        return learner.running() || controls.values().stream().anyMatch(control -> !control.learned);
    }

    /** Tries out its controls. True if that was the last of it. */
    boolean learn() {
        if (!learner.running()) {
            learner.start(list);
        }
        learner.update(motion, list, pilot, TICK);
        if (!learner.running()) {
            forgetRoute();
            controller.sendData(); // clients get what it learned (see write)
            controller.setChanged();
            return true;
        }
        return false;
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
        if (level.getBlockEntity(pos) instanceof AiSpeedControllerBlockEntity speed) {
            if (value == 0.0) {
                speed.stop();
            } else {
                speed.setSpeedShare(value);
            }
            return speed.speedShare();
        }
        int power = (int) Math.round(Mth.clamp(value, 0.0, 1.0) * 15.0);
        AiRedstoneEmitterBlock.set(level, pos, power);
        return power / 15.0;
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
        ListTag list = new ListTag();
        controls.forEach((link, control) -> {
            CompoundTag entry = new CompoundTag();
            entry.putLong("offset", link.pos().subtract(origin).asLong());
            if (link.isKey()) {
                entry.putInt("key", link.key());
            }
            entry.putDouble("min", control.min);
            // Sent to clients too: Create's Schematic and Quill saves ships from the client's copy, and a ship saved
            // with what it learned doesn't test its controls again when it's placed or spawned.
            if (control.learned) {
                for (int axis = 0; axis < Motion.AXES; axis++) {
                    entry.putDouble("effect" + axis, control.effect[axis]);
                }
                entry.putDouble("lag_seconds", control.lag);
                entry.putDouble("learned_forward_speed", control.learnedSpeed);
                entry.putDouble("slows", control.slows);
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
        int turns = clientPacket || !tag.contains("links_facing") ? 0
                : Math.floorMod(facing().get2DDataValue() - tag.getInt("links_facing"), 4);
        Rotation rotation = Rotation.values()[turns]; // in order, a quarter turn clockwise each
        controls.clear();
        ListTag list = tag.getList("controls", Tag.TAG_COMPOUND);
        for (int i = 0; i < Math.min(list.size(), MAX_LINKS); i++) {
            CompoundTag entry = list.getCompound(i);
            Control control = new Control(entry.getDouble("min"));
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
                }
                control.lag = entry.getDouble("lag_seconds");
                control.learnedSpeed = entry.getDouble("learned_forward_speed");
                control.slows = entry.getDouble("slows");
                control.actual = entry.getDouble("actual");
                control.value = entry.getDouble("value");
                // Saved before brakes were told from steering: learn again.
                control.learned = control.learnedSpeed == 0.0 || entry.contains("slows");
            }
            // "pos" is from before links were saved relative to the controller.
            BlockPos pos = entry.contains("offset")
                    ? origin.offset(BlockPos.of(entry.getLong("offset")).rotate(rotation)) : BlockPos.of(entry.getLong("pos"));
            controls.put(new Link(pos, entry.contains("key") ? entry.getInt("key") : NO_KEY), control);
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
