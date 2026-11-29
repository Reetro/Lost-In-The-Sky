package com.reetro.lostinthesky.ship;

import dev.eriksonn.aeronautics.content.blocks.hot_air.BlockEntityLiftingGasProvider;
import dev.eriksonn.aeronautics.content.blocks.hot_air.balloon.ServerBalloon;
import dev.eriksonn.aeronautics.content.blocks.hot_air.hot_air_burner.HotAirBurnerBlockEntity;
import dev.eriksonn.aeronautics.content.blocks.hot_air.steam_vent.SteamVentBlockEntity;
import dev.ryanhcode.sable.physics.config.dimension_physics.DimensionPhysicsData;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import org.joml.Vector3d;

/** Reads the balloons behind a ship brain's linked burners and steam vents, and works out how hard they should burn. */
final class BalloonLift {
    private BalloonLift() {
    }

    static boolean isGasSource(Object block) {
        return block instanceof BlockEntityLiftingGasProvider;
    }

    /** Throttle 0..1 for the linked burners and vents. See {@link AltitudeController#throttle} for the numbers. */
    static double throttle(AltitudeController altitude, ServerSubLevel ship, Object[] linked, double mass, double height,
                           double speed, double unpowered, double dt) {
        Set<Object> ours = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<ServerBalloon> balloons = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Object block : linked) {
            if (block instanceof BlockEntityLiftingGasProvider source) {
                ours.add(source);
                if (source.getBalloon() instanceof ServerBalloon balloon) {
                    balloons.add(balloon);
                }
            }
        }
        double lift = 0.0;
        double fixed = 0.0;
        double full = 0.0;
        for (ServerBalloon balloon : balloons) {
            // Aeronautics' lift formula: gas x strength x air pressure x gravity.
            var center = balloon.getCenter();
            Vector3d world = ship.logicalPose().transformPosition(new Vector3d(center.x, center.y, center.z));
            double scale = DimensionPhysicsData.getAirPressure(ship.getLevel(), world)
                    * DimensionPhysicsData.getGravity(ship.getLevel(), world).length() / mass;
            lift += balloon.getTotalLift() * scale;
            for (BlockEntityLiftingGasProvider source : balloon.getHeaters()) {
                if (source.canOutputGas()) {
                    double amount = source.getGasOutput() * source.getLiftingGasType().getLiftStrength() * scale;
                    if (ours.contains(source)) {
                        full += amount * 15.0 / signal(source); // what it would give at signal 15
                    } else {
                        fixed += amount;
                    }
                }
            }
        }
        return altitude.throttle(height, speed, unpowered, lift, fixed, full, dt);
    }

    static int currentSignal(Object block) {
        return block instanceof HotAirBurnerBlockEntity burner ? burner.getSignalStrength()
                : block instanceof SteamVentBlockEntity vent ? vent.signalStrength : 0;
    }

    private static int signal(BlockEntityLiftingGasProvider source) {
        int signal = source instanceof HotAirBurnerBlockEntity burner ? burner.getSignalStrength()
                : source instanceof SteamVentBlockEntity vent ? vent.signalStrength : 15;
        return Math.max(1, signal);
    }
}
