package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.LostInTheSky;
import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider;
import dev.ryanhcode.sable.api.physics.mass.MassData;
import dev.ryanhcode.sable.api.sublevel.KinematicContraption;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.physics.config.dimension_physics.DimensionPhysicsData;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * What the air would do to a vehicle if it were moving: asks Sable's own lift and drag code (every block that gives
 * lift, sails among them, on the ship and on its contraptions, a swivelled surface at the angle it's at now) for the
 * force and turning it would give with the air coming at it at a made-up velocity. Nothing is applied: it's only the
 * sum of what each would contribute, so it can be asked while the vehicle is held still, before it has ever flown.
 *
 * <p>Sable's lift code reads the vehicle's real pose and position (for the air pressure there) and takes the velocity
 * it's given, so angle of attack comes from turning that velocity, not the vehicle.
 */
final class AeroProbe {
    private static boolean warned;
    private static final Vector3d NO_SPIN = new Vector3d();

    private AeroProbe() {
    }

    /** Sable's gravity here (blocks/s², downward positive). */
    static double gravity(ServerSubLevel subLevel) {
        try {
            return DimensionPhysicsData.getGravity(subLevel.getLevel()).length();
        } catch (RuntimeException e) {
            return 11.0;
        }
    }

    /**
     * The acceleration the air gives it on {@link Motion}'s axes moving at {@code velocity} (world, blocks/s), or null
     * if Sable can't say.
     */
    @Nullable
    static double[] at(ServerSubLevel subLevel, Motion motion, Vector3dc velocity) {
        MassData mass = subLevel.getMassTracker();
        if (mass == null || mass.isInvalid() || mass.getMass() <= 0.0) {
            return null;
        }
        Vector3d force = new Vector3d();
        Vector3d torque = new Vector3d();
        try {
            for (BlockSubLevelLiftProvider.LiftProviderContext context : subLevel.getPlot().getLiftProviders()) {
                if (context.state().getBlock() instanceof BlockSubLevelLiftProvider provider) {
                    provider.sable$contributeLiftAndDrag(context, subLevel, null, 1.0, velocity, NO_SPIN, force, torque, null);
                }
            }
            for (KinematicContraption contraption : subLevel.getPlot().getContraptions()) {
                Pose3d local = contraption.sable$getLocalPose(new Pose3d(), 1.0);
                for (BlockSubLevelLiftProvider.LiftProviderContext context : contraption.sable$liftProviders().values()) {
                    if (context.state().getBlock() instanceof BlockSubLevelLiftProvider provider) {
                        provider.sable$contributeLiftAndDrag(context, subLevel, local, 1.0, velocity, NO_SPIN, force, torque, null);
                    }
                }
            }
        } catch (RuntimeException e) {
            if (!warned) {
                warned = true;
                LostInTheSky.LOGGER.warn("[Ship AI] can't ask Sable what the air does to the vehicle: {}", e.toString());
            }
            return null;
        }
        // Sable sums these in the ship's own frame. Drag never pushes the way the air goes past: if the sum does, it's
        // the other sign (checked rather than assumed).
        Quaterniondc orientation = subLevel.logicalPose().orientation();
        Vector3d localVelocity = orientation.transformInverse(new Vector3d(velocity));
        if (force.dot(localVelocity) > 0.0) {
            force.negate();
            torque.negate();
        }
        Vector3d accel = orientation.transform(new Vector3d(force).div(mass.getMass()));
        Vector3d spin = orientation.transform(mass.getInverseInertiaTensor().transform(new Vector3d(torque), new Vector3d()));
        Vector3d up = orientation.transform(new Vector3d(0.0, 1.0, 0.0));
        Vector3d tipping = new Vector3d(spin).cross(up);
        return new double[] {motion.localX(accel.x, accel.z), accel.y, motion.localZ(accel.x, accel.z), spin.y,
                motion.localX(tipping.x, tipping.z), motion.localZ(tipping.x, tipping.z)};
    }

    /**
     * The air coming at it from its front ({@code fx}, {@code fz}: its front in its level frame) at {@code speed}, with
     * the nose {@code noseUp} radians above where it's going: the velocity to pass to {@link #at}.
     */
    static Vector3d airflow(Motion motion, ServerSubLevel subLevel, double fx, double fz, double speed, double noseUp) {
        Quaterniondc orientation = subLevel.logicalPose().orientation();
        // Its front and up in the world, as it sits now.
        double wx = fx * motion.cos - fz * motion.sin;
        double wz = fx * motion.sin + fz * motion.cos;
        Vector3d front = new Vector3d(wx, 0.0, wz);
        Vector3d up = orientation.transform(new Vector3d(0.0, 1.0, 0.0));
        front.fma(-front.dot(up), up).normalize();
        // Flying nose up: it moves a little below where the nose points.
        return new Vector3d(front).mul(Math.cos(noseUp) * speed).fma(-Math.sin(noseUp) * speed, up);
    }
}
