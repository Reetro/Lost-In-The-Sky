package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.mixin.AnalogLeverAccessor;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.redstone.analogLever.AnalogLeverBlock;
import com.simibubi.create.content.redstone.analogLever.AnalogLeverBlockEntity;
import com.simibubi.create.content.kinetics.speedController.SpeedControllerBlock;
import com.simibubi.create.content.kinetics.speedController.SpeedControllerBlockEntity;
import com.simibubi.create.content.kinetics.transmission.GearshiftBlock;
import com.simibubi.create.content.redstone.link.RedstoneLinkBlock;
import com.simibubi.create.content.redstone.link.RedstoneLinkBlockEntity;
import com.simibubi.create.infrastructure.config.AllConfigs;
import dev.simulated_team.simulated.content.blocks.throttle_lever.ThrottleLeverBlock;
import dev.simulated_team.simulated.content.blocks.throttle_lever.ThrottleLeverBlockEntity;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Create's own parts as AI controls, linked straight to the controller with the wrench (2026-12-20, Justin: no AI blocks
 * in between):
 * <ul>
 * <li>a Rotation Speed Controller is a shaft control: the AI sets its target speed, either way round;</li>
 * <li>a Redstone Link set to transmit is a redstone control: the AI sets the signal it sends (0-15), so whatever its
 * receivers power (a burner, say) is driven;</li>
 * <li>a Gearshift or Clutch is an on/off control: while the AI has it on, it reads as powered (see
 * {@code mixin/GearshiftPoweredMixin});</li>
 * <li>Create's Adjustable (Analog) Lever is a redstone control: the AI sets its level (0-15);</li>
 * <li>Simulated's Throttle Lever is a redstone control: the AI sets the signal it gives (0-15; an inverted one's handle is turned round);</li>
 * <li>a vanilla Lever is an on/off control: the AI flips it, as a player would, so whatever it powers is driven.</li>
 * </ul>
 * Create breaks blocks whose rotation starts, stops or reverses too often, so speed controllers change speed in place
 * when they can, and gearshifts, clutches and levers switch at most once a second.
 */
public final class CreateControls {
    enum Kind {
        NONE,
        SPEED,
        LINK,
        ANALOG_LEVER,
        THROTTLE,
        SWITCH,
        LEVER
    }

    /** Ticks between starts, stops and reversals of what one control turns. */
    private static final int SWITCH_TICKS = 20;
    /** Speeds go in steps of this many RPM. */
    private static final int STEP = 2;
    /** Overstressing its source, a speed controller's top speed is lowered, never below this. */
    private static final int MIN_LIMIT = 8;

    /** Gearshifts and clutches the AI has on. */
    private static final Map<Level, Set<BlockPos>> ON = Collections.synchronizedMap(new WeakHashMap<>());
    /** When each control last started, stopped, reversed or switched (game time). */
    private static final Map<Level, Map<BlockPos, Long>> SWITCHED = Collections.synchronizedMap(new WeakHashMap<>());

    private CreateControls() {
    }

    /** By the block alone: just after loading, a block can be there before its block entity. */
    static Kind kind(BlockState state) {
        if (state.getBlock() instanceof SpeedControllerBlock) {
            return Kind.SPEED;
        }
        if (state.getBlock() instanceof RedstoneLinkBlock) {
            return state.getValue(RedstoneLinkBlock.RECEIVER) ? Kind.NONE : Kind.LINK;
        }
        if (state.getBlock() instanceof AnalogLeverBlock) {
            return Kind.ANALOG_LEVER;
        }
        if (state.getBlock() instanceof ThrottleLeverBlock) {
            return Kind.THROTTLE;
        }
        if (state.getBlock() instanceof GearshiftBlock) { // a clutch is one too
            return Kind.SWITCH;
        }
        if (state.getBlock() instanceof LeverBlock) {
            return Kind.LEVER;
        }
        return Kind.NONE;
    }

    static boolean isControl(BlockState state) {
        return kind(state) != Kind.NONE;
    }

    /** The AI has this gearshift or clutch on. */
    public static boolean isOn(Level level, BlockPos pos) {
        Set<BlockPos> on = ON.get(level);
        return on != null && on.contains(pos);
    }

    /**
     * Sets a control there. {@code value} is -1..1 for a speed controller (a share of its top speed), 0..1 for the rest.
     * Returns what it's really set to now in the same terms, or NaN if there's nothing to set.
     */
    static double set(Level level, BlockPos pos, double value, Control control) {
        BlockState state = level.getBlockState(pos);
        switch (kind(state)) {
            case SPEED -> {
                if (level.getBlockEntity(pos) instanceof SpeedControllerBlockEntity speed) {
                    return setSpeed(level, pos, speed, value, control);
                }
            }
            case LINK -> {
                if (level.getBlockEntity(pos) instanceof RedstoneLinkBlockEntity link) {
                    int power = (int) Math.round(Math.clamp(value, 0.0, 1.0) * 15.0);
                    if (link.getSignal() != power) {
                        link.transmit(power);
                    }
                    return power / 15.0;
                }
            }
            case ANALOG_LEVER -> {
                if (level.getBlockEntity(pos) instanceof AnalogLeverBlockEntity lever) {
                    int power = (int) Math.round(Math.clamp(value, 0.0, 1.0) * 15.0);
                    if (lever.getState() != power) {
                        ((AnalogLeverAccessor) lever).lostinthesky$setState(power);
                        ((AnalogLeverAccessor) lever).lostinthesky$setLastChange(1); // tells its neighbours next tick
                        lever.sendData();
                        lever.setChanged();
                    }
                    return power / 15.0;
                }
            }
            case THROTTLE -> {
                if (level.getBlockEntity(pos) instanceof ThrottleLeverBlockEntity throttle) {
                    int power = (int) Math.round(Math.clamp(value, 0.0, 1.0) * 15.0);
                    // It gives out its state as it is; setSignal takes where the handle goes, and an inverted lever's
                    // handle is the other way round, so turn it round first.
                    boolean inverted = state.getValue(ThrottleLeverBlock.INVERTED);
                    if (throttle.getState() != power) {
                        throttle.setSignal(inverted ? 15 - power : power); // clicks, tells its neighbours
                        throttle.sendData();
                        throttle.setChanged();
                    }
                    return power / 15.0;
                }
            }
            case SWITCH -> {
                return setSwitch(level, pos, state, value >= 0.5) ? 1.0 : 0.0;
            }
            case LEVER -> {
                boolean on = state.getValue(LeverBlock.POWERED);
                // Off is never held back: only switching on is limited (a test moving on must leave the last one off).
                if (on != value >= 0.5 && (on || maySwitch(level, pos)) && state.getBlock() instanceof LeverBlock lever) {
                    pullLever(lever, state, level, pos, "set");
                    switched(level, pos);
                    on = !on;
                }
                return on ? 1.0 : 0.0;
            }
            default -> {
            }
        }
        return Double.NaN;
    }

    /**
     * Lets go of it, back as it would be without the AI (switched off, unlinked, the controller broken), whenever it was
     * last changed: a Redstone Link sends what's wired into it again, a gearshift or clutch goes by its real power,
     * levers go off, adjustable and throttle levers to 0, a speed controller stops.
     */
    static void release(Level level, BlockPos pos) {
        Map<BlockPos, Long> switched = SWITCHED.get(level);
        if (switched != null) {
            switched.remove(pos);
        }
        Set<BlockPos> on = ON.get(level);
        boolean wasOn = on != null && on.remove(pos);
        if (!level.isLoaded(pos)) {
            return;
        }
        BlockState state = level.getBlockState(pos);
        switch (kind(state)) {
            case SPEED -> {
                if (level.getBlockEntity(pos) instanceof SpeedControllerBlockEntity speed && speed.targetSpeed.getValue() != 0) {
                    speed.targetSpeed.setValue(0);
                    speed.setChanged();
                    speed.sendData();
                }
            }
            case LINK -> {
                if (state.getBlock() instanceof RedstoneLinkBlock link) {
                    link.updateTransmittedSignal(state, level, pos);
                }
            }
            case ANALOG_LEVER, THROTTLE -> set(level, pos, 0.0, new Control(0.0));
            case SWITCH -> {
                if (wasOn || state.getValue(GearshiftBlock.POWERED) != level.hasNeighborSignal(pos)) {
                    level.neighborChanged(pos, state.getBlock(), pos);
                }
            }
            case LEVER -> {
                if (state.getValue(LeverBlock.POWERED) && state.getBlock() instanceof LeverBlock lever) {
                    pullLever(lever, state, level, pos, "release");
                }
            }
            default -> {
            }
        }
    }

    /** Pulls a lever as a player would, and logs what it gives out afterwards (2026-12-20, debugging a lever that
     * flipped while its propeller kept going). */
    private static void pullLever(LeverBlock lever, BlockState state, Level level, BlockPos pos, String why) {
        lever.pull(state, level, pos, null);
        BlockState now = level.getBlockState(pos);
        StringBuilder around = new StringBuilder();
        for (net.minecraft.core.Direction side : net.minecraft.core.Direction.values()) {
            BlockPos next = pos.relative(side);
            BlockState there = level.getBlockState(next);
            if (!there.isAir()) {
                around.append(String.format(" | %s %s: powered %d", side.getName(),
                        there.getBlock().builtInRegistryHolder().key().location(), level.getBestNeighborSignal(next)));
            }
        }
        com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] lever {} ({}): now {}, tick {}{}", pos.toShortString(), why,
                now.hasProperty(LeverBlock.POWERED) ? (now.getValue(LeverBlock.POWERED) ? "on" : "off") : now, level.getGameTime(), around);
    }

    // ---------------------------------------------------------------- gearshifts and clutches

    private static boolean setSwitch(Level level, BlockPos pos, BlockState state, boolean wanted) {
        Set<BlockPos> on = ON.computeIfAbsent(level, l -> Collections.synchronizedSet(new HashSet<>()));
        boolean now = on.contains(pos);
        if (now != wanted && (now || maySwitch(level, pos))) {
            if (wanted) {
                on.add(pos.immutable());
            } else {
                on.remove(pos);
            }
            now = wanted;
            switched(level, pos);
        }
        // It looks at its power only when a neighbour changes: make it look (also after loading, when what it was left
        // at may not be what the AI wants).
        boolean powered = state.getValue(GearshiftBlock.POWERED);
        if (powered != (now || level.hasNeighborSignal(pos))) {
            level.neighborChanged(pos, state.getBlock(), pos);
        }
        return now;
    }

    /** Forgets when it last switched, so the next switch isn't held back. */
    static void maySwitchNow(Level level, BlockPos pos) {
        Map<BlockPos, Long> switched = SWITCHED.get(level);
        if (switched != null) {
            switched.remove(pos);
        }
    }

    private static boolean maySwitch(Level level, BlockPos pos) {
        Map<BlockPos, Long> switched = SWITCHED.get(level);
        Long last = switched == null ? null : switched.get(pos);
        return last == null || level.getGameTime() - last >= SWITCH_TICKS || level.getGameTime() < last;
    }

    private static void switched(Level level, BlockPos pos) {
        SWITCHED.computeIfAbsent(level, l -> Collections.synchronizedMap(new HashMap<>())).put(pos.immutable(), level.getGameTime());
    }

    // ---------------------------------------------------------------- speed controllers

    /** Its top speed: Create's maximum, less if that has been stalling the machinery. */
    private static int limit(Control control) {
        int max = AllConfigs.server().kinetics.maxRotationSpeed.get();
        return control.speedLimit < 0 ? max : Math.min(control.speedLimit, max);
    }

    private static double setSpeed(Level level, BlockPos pos, SpeedControllerBlockEntity speed, double share, Control control) {
        // Asking for more than its power source can give stops everything on it, so learn not to.
        int target = speed.targetSpeed.getValue();
        if (speed.isOverStressed() && target != 0 && maySwitch(level, pos)) {
            control.speedLimit = Math.max(MIN_LIMIT, Math.min(limit(control), Math.abs(target)) * 3 / 4);
            switched(level, pos);
        }
        int limit = limit(control);
        int wanted = (int) Math.round(Math.clamp(share, -1.0, 1.0) * limit / STEP) * STEP;
        // Stopping is never held back: it's how it's switched off.
        if (Integer.signum(wanted) != Integer.signum(target)) {
            if (wanted != 0 && !maySwitch(level, pos)) {
                // Not yet: as slow as it goes the way it's going.
                wanted = Integer.signum(target) * STEP;
            } else {
                switched(level, pos);
            }
        }
        if (wanted != target) {
            if (target != 0 && wanted != 0 && Integer.signum(target) == Integer.signum(wanted) && speed.hasNetwork()
                    && speed.hasSource()) {
                changeInPlace(speed, wanted);
            } else {
                speed.targetSpeed.setValue(wanted); // Create takes it out of its network and puts it back
            }
            speed.setChanged();
            speed.sendData();
        }
        return (double) speed.targetSpeed.getValue() / Math.max(1, limit);
    }

    /**
     * Speeds up or slows down everything after it by the same factor. Setting the target the usual way takes it out of
     * the network and puts it back, which stops it all for a moment, and Create breaks what does that too often. (Create
     * only ever speeds up what's after it when propagating, so slowing down has to be done by hand anyway.)
     */
    private static void changeInPlace(SpeedControllerBlockEntity speed, int rpm) {
        int target = speed.targetSpeed.getValue();
        Map<BlockPos, List<KineticBlockEntity>> bySource = new HashMap<>();
        for (KineticBlockEntity member : speed.getOrCreateNetwork().members.keySet()) {
            if (member.source != null && member != speed) {
                bySource.computeIfAbsent(member.source, p -> new ArrayList<>()).add(member);
            }
        }
        List<KineticBlockEntity> after = new ArrayList<>(bySource.getOrDefault(speed.getBlockPos(), List.of()));
        double factor = (double) rpm / target;
        float fastest = 0.0F;
        for (int i = 0; i < after.size(); i++) {
            KineticBlockEntity member = after.get(i);
            fastest = Math.max(fastest, Math.abs(member.getTheoreticalSpeed()));
            // Another speed controller sets its own speed for what comes after it.
            if (!(member instanceof SpeedControllerBlockEntity)) {
                after.addAll(bySource.getOrDefault(member.getBlockPos(), List.of()));
            }
        }
        // Gearing further on may already have it at the most Create allows.
        int max = AllConfigs.server().kinetics.maxRotationSpeed.get();
        if (fastest * factor > max) {
            factor = max / fastest;
            rpm = (int) (target * factor);
            if (rpm == target || rpm == 0) {
                return;
            }
            factor = (double) rpm / target;
        }
        speed.targetSpeed.value = rpm; // not setValue: that would take it out of the network
        for (KineticBlockEntity member : after) {
            float before = member.getSpeed();
            member.setSpeed((float) (member.getTheoreticalSpeed() * factor));
            member.onSpeedChanged(before);
            member.sendData();
            // Saved with its new speed, or the world keeps the old one and Create breaks blocks for the clash on loading.
            member.setChanged();
        }
        speed.networkDirty = true; // work out the stress again
    }
}
