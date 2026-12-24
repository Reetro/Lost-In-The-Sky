package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.ai.graph.AiContext;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import rbasamoyai.createbigcannons.cannon_control.cannon_mount.CannonMountBlockEntity;
import rbasamoyai.createbigcannons.cannon_control.contraption.AbstractMountedCannonContraption;
import rbasamoyai.createbigcannons.cannon_control.contraption.PitchOrientedContraptionEntity;
import rbasamoyai.createbigcannons.cannon_control.fixed_cannon_mount.FixedCannonMountBlock;
import rbasamoyai.createbigcannons.cannon_control.fixed_cannon_mount.FixedCannonMountBlockEntity;

/**
 * Where Create Big Cannons' guns point, and turning a cannon mount's barrel toward something. The barrel's direction is
 * read from CBC's own contraption (from the cannon's first block to the next one along it), so it's whatever CBC draws
 * and shoots along. Everything here works in the frame the mount's blocks are in (a ship's plot on a Sable ship) and
 * turns world positions into it, so it keeps working while the ship moves and leans. Aims straight at the target:
 * shells drop, so far targets may need a higher aim, which isn't done yet. Never aims where the shot would hit its own
 * vehicle ({@link #hitsOwnShip}), and the vehicle holds fire while a barrel points into it.
 */
final class GunAiming {
    /** How far a mount turns each way in a tick, in degrees. */
    static final float STEP = 3.0F;
    /**
     * Which way CBC's mount angles turn the barrel. cannonYaw is Minecraft's yRot (more turns it from +X toward +Z, i.e.
     * the angle atan2(z, x) grows); cannonPitch more is barrel up. Checked in a headless server.
     */
    static final double YAW_SIGN = 1.0;
    static final double PITCH_SIGN = 1.0;

    private GunAiming() {
    }

    /** The ship the block is on, or null. */
    @Nullable
    private static SubLevel ship(Level level, BlockPos pos) {
        return Sable.HELPER.getContaining(level, pos);
    }

    /** The assembled cannon on this mount, or null. */
    @Nullable
    private static PitchOrientedContraptionEntity cannon(Level level, BlockPos mount) {
        Object be = level.getBlockEntity(mount);
        PitchOrientedContraptionEntity entity = be instanceof CannonMountBlockEntity m ? m.getContraption()
                : be instanceof FixedCannonMountBlockEntity f ? f.getContraption() : null;
        return entity != null && entity.isAlive() && entity.getContraption() instanceof AbstractMountedCannonContraption
                ? entity : null;
    }

    /**
     * Where the barrel points, as a unit vector in the mount's own frame (the ship's plot on a ship), or null if the
     * mount has no assembled cannon. A fixed mount without one points where it faces.
     */
    @Nullable
    static Vector3d barrelLocal(Level level, BlockPos mount) {
        PitchOrientedContraptionEntity entity = cannon(level, mount);
        if (entity != null) {
            AbstractMountedCannonContraption cannon = (AbstractMountedCannonContraption) entity.getContraption();
            BlockPos start = cannon.getStartPos();
            Vec3 from = entity.toGlobalVector(Vec3.atCenterOf(start), 0.0F);
            Vec3 to = entity.toGlobalVector(Vec3.atCenterOf(start.relative(cannon.initialOrientation())), 0.0F);
            Vector3d along = new Vector3d(to.x - from.x, to.y - from.y, to.z - from.z);
            if (along.lengthSquared() > 1.0E-8) {
                return along.normalize();
            }
        }
        BlockState state = level.getBlockState(mount);
        if (entity == null && state.getBlock() instanceof FixedCannonMountBlock) {
            Direction facing = state.getValue(DirectionalBlock.FACING);
            return new Vector3d(facing.getStepX(), facing.getStepY(), facing.getStepZ());
        }
        return null;
    }

    /**
     * The way the cannon was built to point, level, in the mount's frame: the side of the vehicle it fires from, whatever
     * way it's turned now. Null without an assembled cannon (a fixed mount without one: where it faces).
     */
    @Nullable
    static Vector3d builtDirectionLocal(Level level, BlockPos mount) {
        PitchOrientedContraptionEntity entity = cannon(level, mount);
        if (entity != null) {
            Direction built = ((AbstractMountedCannonContraption) entity.getContraption()).initialOrientation();
            if (built.getAxis().isHorizontal()) {
                return new Vector3d(built.getStepX(), 0.0, built.getStepZ());
            }
        }
        return barrelLocal(level, mount);
    }

    /** Where the barrel points in the world, or null (see {@link #barrelLocal}). */
    @Nullable
    static Vector3d barrel(Level level, BlockPos mount) {
        Vector3d local = barrelLocal(level, mount);
        SubLevel ship = ship(level, mount);
        return local == null || ship == null ? local : ship.logicalPose().orientation().transform(local);
    }

    /** How much wider than its blocks' shapes a shot is taken to be, each way, in blocks. */
    private static final double SHOT_MARGIN = 0.3;
    /** Steps along a line of fire, in blocks. */
    private static final double SHOT_STEP = 0.2;

    /**
     * Where shots from this mount start and which way they go, in the mount's frame (the plot on a ship): from the
     * cannon's first block along the barrel. Null without an assembled cannon (a fixed mount without one: from the mount).
     */
    @Nullable
    private static Vector3d[] lineOfFire(Level level, BlockPos mount) {
        Vector3d barrel = barrelLocal(level, mount);
        if (barrel == null) {
            return null;
        }
        PitchOrientedContraptionEntity entity = cannon(level, mount);
        Vector3d from;
        if (entity != null) {
            Vec3 start = entity.toGlobalVector(
                    Vec3.atCenterOf(((AbstractMountedCannonContraption) entity.getContraption()).getStartPos()), 0.0F);
            from = new Vector3d(start.x, start.y, start.z);
        } else {
            from = new Vector3d(mount.getX() + 0.5, mount.getY() + 0.5, mount.getZ() + 0.5);
        }
        return new Vector3d[] {from, barrel};
    }

    /**
     * Whether a shot from {@code from} along {@code direction} (both in the mount's frame) would hit the vehicle the
     * mount is on, within {@code distance} blocks: one of its own blocks (by their collision shapes, a little wider since
     * shells have a size) or a contraption on it, such as propeller blades. Looks until the line leaves the vehicle.
     * Never true off a ship. Only this vehicle: anything joined to it isn't checked.
     */
    static boolean hitsOwnShip(Level level, BlockPos mount, Vector3dc from, Vector3dc direction, double distance) {
        return ownShipInTheWay(level, mount, from, direction, distance) != null;
    }

    /** What of its own vehicle a shot that way would hit first (for {@code /shipai}), or null if nothing. */
    @org.jetbrains.annotations.Nullable
    static String ownShipInTheWay(Level level, BlockPos mount, Vector3dc from, Vector3dc direction, double distance) {
        SubLevel ship = ship(level, mount);
        if (ship == null || direction.lengthSquared() < 1.0E-8) {
            return null;
        }
        Vector3d dir = new Vector3d(direction).normalize();
        var bounds = ship.getPlot().getBoundingBox();
        net.minecraft.world.phys.AABB plot = new net.minecraft.world.phys.AABB(bounds.minX() - 1, bounds.minY() - 1,
                bounds.minZ() - 1, bounds.maxX() + 2, bounds.maxY() + 2, bounds.maxZ() + 2);
        Vec3 start = new Vec3(from.x(), from.y(), from.z());
        // Leave the cannon's own first block (it isn't in the plot once assembled, but its mount is right under it).
        double length = Math.min(distance, 512.0);
        Vec3 end = start.add(dir.x * length, dir.y * length, dir.z * length);
        var leaves = plot.clip(end, start); // where the line, coming back, enters the plot: as far as it needs looking
        if (!plot.contains(start)) {
            return null;
        }
        double inside = leaves.map(exit -> exit.distanceTo(start)).orElse(length);
        for (double along = 0.5; along <= inside; along += SHOT_STEP) {
            Vec3 point = start.add(dir.x * along, dir.y * along, dir.z * along);
            BlockPos pos = BlockPos.containing(point);
            if (pos.equals(mount)) {
                continue;
            }
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) {
                continue;
            }
            // Every block the line crosses gets looked at, so testing the step's points is enough (clip() would miss a
            // box the step starts inside of).
            for (var box : state.getCollisionShape(level, pos).toAabbs()) {
                var wide = box.move(pos).inflate(SHOT_MARGIN);
                if (wide.contains(point) || wide.clip(point, point.add(dir.x * SHOT_STEP, dir.y * SHOT_STEP,
                        dir.z * SHOT_STEP)).isPresent()) {
                    return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath()
                            + " at " + pos.subtract(mount).toShortString() + " from the mount, " + Math.round(along) + " blocks along";
                }
            }
        }
        // Contraptions on it (propeller blades, other guns), which aren't blocks: by their own blocks, not their
        // bounding box, which covers all the room they swing through (2026-12-21: two cannons side by side each
        // counted the other's box as in the way, and neither ever fired).
        Vec3 stop = start.add(dir.x * inside, dir.y * inside, dir.z * inside);
        PitchOrientedContraptionEntity own = cannon(level, mount);
        Vec3 first = start.add(dir.x * 0.5, dir.y * 0.5, dir.z * 0.5);
        for (var entity : level.getEntitiesOfClass(com.simibubi.create.content.contraptions.AbstractContraptionEntity.class,
                new net.minecraft.world.phys.AABB(start, stop).inflate(1.0))) {
            if (entity == own || entity.getContraption() == null
                    || entity.getBoundingBox().inflate(SHOT_MARGIN).clip(first, stop).isEmpty()) {
                continue;
            }
            for (BlockPos local : entity.getContraption().getBlocks().keySet()) {
                Vec3 at = entity.toGlobalVector(Vec3.atCenterOf(local), 0.0F);
                if (new net.minecraft.world.phys.AABB(at, at).inflate(0.5 + SHOT_MARGIN).clip(first, stop).isPresent()) {
                    return "moving part " + entity.getType().builtInRegistryHolder().key().location().getPath()
                            + " (" + entity.getContraption().getBlocks().get(local).state().getBlock().getName().getString() + ")";
                }
            }
        }
        return null;
    }

    /** Whether the cannon on this mount, pointing where it does now, would hit its own vehicle. */
    static boolean pointsAtOwnShip(Level level, BlockPos mount) {
        return whatBlocksFire(level, mount) != null;
    }

    /** What of its own vehicle the cannon on this mount would hit, pointing where it does now, or null if nothing. */
    @org.jetbrains.annotations.Nullable
    static String whatBlocksFire(Level level, BlockPos mount) {
        Vector3d[] line = lineOfFire(level, mount);
        return line == null ? null : ownShipInTheWay(level, mount, line[0], line[1], 512.0);
    }

    /** The middle of the mount in the world. */
    static Vector3d mountPosition(Level level, BlockPos mount) {
        Vector3d middle = new Vector3d(mount.getX() + 0.5, mount.getY() + 0.5, mount.getZ() + 0.5);
        SubLevel ship = ship(level, mount);
        return ship == null ? middle : ship.logicalPose().transformPosition(middle);
    }

    /**
     * Turns the mount's barrel a step (at most {@link #STEP} degrees each way) toward pointing straight at
     * {@code target} (a world position). FAILED without an assembled cannon on a turning mount (fixed mounts can't
     * turn: turn the vehicle with Align instead). AIMED once it's within {@code tolerance} degrees, or as close as the
     * mount's elevation and depression limits let it get.
     */
    static AiContext.Aim aim(Level level, BlockPos mount, Vector3dc target, double tolerance) {
        if (!(level.getBlockEntity(mount) instanceof CannonMountBlockEntity mountEntity) || !mountEntity.isRunning()) {
            return AiContext.Aim.FAILED;
        }
        PitchOrientedContraptionEntity entity = cannon(level, mount);
        Vector3d barrel = barrelLocal(level, mount);
        if (entity == null || barrel == null) {
            return AiContext.Aim.FAILED;
        }
        AbstractMountedCannonContraption cannon = (AbstractMountedCannonContraption) entity.getContraption();
        // From the cannon's first block, in the mount's frame.
        Vec3 pivot = entity.toGlobalVector(Vec3.atCenterOf(cannon.getStartPos()), 0.0F);
        Vector3d goal = new Vector3d(target);
        SubLevel ship = ship(level, mount);
        if (ship != null) {
            ship.logicalPose().transformPositionInverse(goal);
        }
        Vector3d to = goal.sub(pivot.x, pivot.y, pivot.z);
        if (to.lengthSquared() < 1.0E-6) {
            return AiContext.Aim.AIMED;
        }
        // A shot that way would hit the vehicle itself: the vehicle has to move or turn first.
        if (hitsOwnShip(level, mount, new Vector3d(pivot.x, pivot.y, pivot.z), to, to.length())) {
            return AiContext.Aim.BLOCKED;
        }
        to.normalize();

        double yawError = Mth.wrapDegrees(Math.toDegrees(Math.atan2(to.z, to.x) - Math.atan2(barrel.z, barrel.x)));
        double pitchError = Math.toDegrees(Math.asin(Mth.clamp(to.y, -1.0, 1.0)) - Math.asin(Mth.clamp(barrel.y, -1.0, 1.0)));
        float yaw = entity.yaw;
        float pitch = mountEntity.getDisplayPitch();
        float newYaw = (float) (yaw + YAW_SIGN * Mth.clamp(yawError, -STEP, STEP));
        float wantedPitch = (float) (pitch + PITCH_SIGN * Mth.clamp(pitchError, -STEP, STEP));
        float newPitch = Mth.clamp(wantedPitch, -entity.maximumDepression(), entity.maximumElevation());
        boolean pitchDone = Math.abs(pitchError) < tolerance || newPitch != wantedPitch && newPitch == pitch;
        if (Math.abs(yawError) < tolerance && pitchDone) {
            return AiContext.Aim.AIMED;
        }
        mountEntity.setYaw(newYaw);
        mountEntity.setPitch(newPitch);
        mountEntity.sendData();
        return AiContext.Aim.TURNING;
    }
}
