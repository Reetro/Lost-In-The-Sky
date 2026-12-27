package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.LostInTheSky;
import dev.ryanhcode.sable.api.physics.force.ForceGroup;
import dev.ryanhcode.sable.api.physics.force.ForceGroups;
import dev.ryanhcode.sable.api.physics.force.QueuedForceGroup;
import dev.ryanhcode.sable.api.physics.mass.MassData;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.lang.reflect.Field;
import java.util.Map;

/**
 * Reads the forces acting on a vehicle straight from Sable, rather than guessing them from how it moves: every force a
 * propeller, sail, balloon or anything else queues on the ship (Sable records each one with where it acts, the way
 * Simulated's force diagram shows them), gravity left out, and contact with the ground not included (Sable's solver
 * does that). Summed into the acceleration they cause on each of {@link Motion}'s axes, so they compare directly with
 * the learned effects: the change when a control is switched is what that control does, measured at once and even
 * while the ground holds the vehicle still (a tail surface at speed pushes the tail down long before the plane rotates).
 *
 * <p>Sable keeps only the last physics sub-step's forces, as impulses over that sub-step, so they're divided by the
 * sub-step's length (a tick over {@code substepsPerTick}).
 */
final class ForceSensor {
    private static int substeps = -1;
    private static boolean warned;

    private ForceSensor() {
    }

    /**
     * The acceleration all non-gravity forces give it now, on {@link Motion}'s axes (blocks/s² along X, up, Z in its
     * level heading frame; rad/s² turning; tipping per s²), or null if Sable can't say (client side, no mass yet).
     */
    @Nullable
    static double[] read(Level level, SubLevel subLevel, Motion motion) {
        if (!(subLevel instanceof ServerSubLevel server)) {
            return null;
        }
        if (!server.isTrackingIndividualQueuedForces()) {
            // From now on Sable records each force, not just their total; starts showing next tick.
            server.enableIndividualQueuedForcesTracking(true);
            return null;
        }
        Map<ForceGroup, QueuedForceGroup> groups = server.getQueuedForceGroups();
        MassData mass = server.getMassTracker();
        if (groups == null || mass == null || mass.isInvalid() || mass.getMass() <= 0.0) {
            return null;
        }
        Vector3dc com = mass.getCenterOfMass();
        Vector3d force = new Vector3d();
        Vector3d torque = new Vector3d();
        Vector3d arm = new Vector3d();
        for (Map.Entry<ForceGroup, QueuedForceGroup> entry : groups.entrySet()) {
            if (isGravity(entry.getKey())) {
                continue;
            }
            for (QueuedForceGroup.PointForce f : entry.getValue().getRecordedPointForces()) {
                force.add(f.force());
                f.point().sub(com, arm);
                torque.add(arm.cross(f.force()));
            }
        }
        double step = 0.05 / Math.max(1, substeps(level));
        force.div(step);
        torque.div(step);
        // Ship-local to world: Sable's forces and points are in the plot's frame.
        Quaterniondc orientation = subLevel.logicalPose().orientation();
        Vector3d accel = orientation.transform(force.div(mass.getMass()));
        Vector3d spin = orientation.transform(mass.getInverseInertiaTensor().transform(torque, new Vector3d()));
        Vector3d up = orientation.transform(new Vector3d(0.0, 1.0, 0.0));
        Vector3d tipping = new Vector3d(spin).cross(up);
        return new double[] {motion.localX(accel.x, accel.z), accel.y, motion.localZ(accel.x, accel.z), spin.y,
                motion.localX(tipping.x, tipping.z), motion.localZ(tipping.x, tipping.z)};
    }

    @Nullable
    private static ForceGroup gravity;

    /** Sable's gravity group, found by its registry name (its holder class isn't on the compile classpath). */
    private static boolean isGravity(ForceGroup group) {
        if (gravity == null) {
            var key = ForceGroups.REGISTRY.getKey(group);
            boolean named = group.name().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t
                    && t.getKey().endsWith(".gravity");
            if (named || key != null && key.getPath().equals("gravity")) {
                gravity = group;
            }
        }
        return group == gravity;
    }

    /** How long one physics sub-step is (s): what Sable's impulses are over. */
    static double stepSeconds(Level level) {
        return 0.05 / Math.max(1, substeps(level));
    }

    /** Sable's physics sub-steps per tick (its config is private; 1 if it can't be read). */
    private static int substeps(Level level) {
        if (substeps > 0) {
            return substeps;
        }
        try {
            if (SubLevelContainer.getContainer(level) instanceof ServerSubLevelContainer container) {
                Object system = container.physicsSystem();
                Field config = system.getClass().getDeclaredField("config");
                config.setAccessible(true);
                Object data = config.get(system);
                substeps = Math.max(1, data.getClass().getField("substepsPerTick").getInt(data));
                return substeps;
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            if (!warned) {
                warned = true;
                LostInTheSky.LOGGER.warn("[Ship AI] can't read Sable's physics sub-steps, taking 1: {}", e.toString());
            }
        }
        return 1;
    }
}
