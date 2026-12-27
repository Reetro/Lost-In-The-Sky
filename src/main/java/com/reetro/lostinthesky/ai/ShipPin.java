package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.LostInTheSky;
import dev.ryanhcode.sable.api.physics.PhysicsPipeline;
import dev.ryanhcode.sable.api.physics.constraint.FixedConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.FixedConstraintHandle;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

/**
 * Holds a vehicle still in the world while it learns, the way the Physics Staff's lock does: a fixed constraint between
 * the world and the ship where it is now. Nothing it does can move it meanwhile, so every control can be tried and held
 * for as long as it takes without it rolling, drifting, falling or hitting anything. Sable keeps queuing the forces on
 * it (only the solver holds it), so {@link ForceSensor} still reads them.
 *
 * <p>Sable doesn't save constraints, so after a reload nothing is pinned. It must be let go on every other way out
 * ({@link #release}); the owner also lets go whenever it's pinned and not learning.
 */
final class ShipPin {
    @Nullable
    private FixedConstraintHandle handle;
    @Nullable
    private ServerSubLevel pinned;
    private boolean warned;

    boolean pinned() {
        return handle != null && handle.isValid();
    }

    /** Pins it where it is now and stops it; true if it's pinned. Already pinned (the same ship), nothing changes. */
    boolean pin(ServerLevel level, ServerSubLevel subLevel) {
        if (pinned() && pinned == subLevel) {
            return true;
        }
        release();
        try {
            if (!(SubLevelContainer.getContainer(level) instanceof ServerSubLevelContainer container)) {
                return false;
            }
            PhysicsPipeline pipeline = container.physicsSystem().getPipeline();
            Pose3d pose = subLevel.logicalPose();
            handle = pipeline.addConstraint(null, subLevel,
                    new FixedConstraintConfiguration(pose.position(), pose.rotationPoint(), pose.orientation()));
            pipeline.resetVelocity(subLevel);
            pinned = subLevel;
            return pinned();
        } catch (RuntimeException e) {
            if (!warned) {
                warned = true;
                LostInTheSky.LOGGER.warn("[Ship AI] can't hold the vehicle still to learn: {}", e.toString());
            }
            handle = null;
            pinned = null;
            return false;
        }
    }

    /**
     * What it takes to hold it still now, as the push it cancels: the acceleration everything on it (wheels, propellers,
     * anything, contact with the ground included) would give it without the pin, on {@link Motion}'s axes, or null.
     * Sable reports the joint's impulse over a sub-step in the ship's frame; {@link StillLearner} checks the scale and
     * sign against what {@link ForceSensor} reads where both see a control.
     */
    @Nullable
    double[] reaction(ServerLevel level, ServerSubLevel subLevel, Motion motion) {
        if (!pinned()) {
            return null;
        }
        dev.ryanhcode.sable.api.physics.mass.MassData mass = subLevel.getMassTracker();
        if (mass == null || mass.isInvalid() || mass.getMass() <= 0.0) {
            return null;
        }
        org.joml.Vector3d linear = new org.joml.Vector3d();
        org.joml.Vector3d angular = new org.joml.Vector3d();
        try {
            handle.getJointImpulses(linear, angular);
        } catch (RuntimeException e) {
            return null;
        }
        double step = ForceSensor.stepSeconds(level);
        org.joml.Quaterniondc orientation = subLevel.logicalPose().orientation();
        // The pin pushes back: what it cancels is the other way.
        org.joml.Vector3d accel = orientation.transform(linear.div(-step * mass.getMass()));
        org.joml.Vector3d spin = orientation.transform(mass.getInverseInertiaTensor().transform(angular.div(-step), new org.joml.Vector3d()));
        org.joml.Vector3d up = orientation.transform(new org.joml.Vector3d(0.0, 1.0, 0.0));
        org.joml.Vector3d tipping = new org.joml.Vector3d(spin).cross(up);
        return new double[] {motion.localX(accel.x, accel.z), accel.y, motion.localZ(accel.x, accel.z), spin.y,
                motion.localX(tipping.x, tipping.z), motion.localZ(tipping.x, tipping.z)};
    }

    /** Lets it go (nothing if it isn't pinned). */
    void release() {
        if (handle != null) {
            try {
                if (handle.isValid()) {
                    handle.remove();
                }
            } catch (RuntimeException e) {
                LostInTheSky.LOGGER.warn("[Ship AI] letting the vehicle go: {}", e.toString());
            }
        }
        handle = null;
        pinned = null;
    }
}
