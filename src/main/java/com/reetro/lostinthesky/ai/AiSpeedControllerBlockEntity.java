package com.reetro.lostinthesky.ai;

import com.simibubi.create.content.kinetics.RotationPropagator;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.kinetics.speedController.SpeedControllerBlockEntity;
import com.simibubi.create.content.kinetics.transmission.SplitShaftBlockEntity;
import com.simibubi.create.infrastructure.config.AllConfigs;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/** Sends on the rotation it's given at the speed an {@link AiControllerBlockEntity} sets, either way round. */
public class AiSpeedControllerBlockEntity extends SplitShaftBlockEntity {
    /** Create breaks blocks whose rotation starts, stops or reverses too often, so leave this long between (ticks). */
    private static final int SWITCH_TICKS = 20;
    private static final int STEP = 2;
    private static final int MIN_LIMIT = 8;

    private int target;
    private int limit = -1;
    private int sinceSwitch = SWITCH_TICKS;
    private int sinceStress;

    public AiSpeedControllerBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    /** The end the rotation comes in turns as it does; the other turns at the speed the AI wants. */
    @Override
    public float getRotationSpeedModifier(Direction face) {
        if (!hasSource() || face == getSourceFacing()) {
            return 1.0F;
        }
        float in = getTheoreticalSpeed();
        return in == 0.0F ? 0.0F : target / in;
    }

    /** RPM going out. */
    int target() {
        return target;
    }

    private void setTarget(int rpm) {
        if (target == rpm || level == null) {
            return;
        }
        if (target != 0 && rpm != 0 && Integer.signum(target) == Integer.signum(rpm) && hasNetwork() && hasSource()) {
            changeInPlace(rpm);
            return;
        }
        target = rpm;
        // As Create's own speed controller does: take it out of its network and put it back in.
        if (hasNetwork()) {
            getOrCreateNetwork().remove(this);
        }
        RotationPropagator.handleRemoved(level, worldPosition, this);
        removeSource();
        attachKinetics();
        setChanged();
        sendData();
    }

    /**
     * Speeds up or slows down everything after this by the same factor. Taking it out of the network and putting it back,
     * as for a start, stop or reversal, stops it all for a moment, and Create breaks shafts that do that too often.
     */
    private void changeInPlace(int rpm) {
        Map<BlockPos, List<KineticBlockEntity>> bySource = new HashMap<>();
        for (KineticBlockEntity member : getOrCreateNetwork().members.keySet()) {
            if (member.source != null && member != this) {
                bySource.computeIfAbsent(member.source, pos -> new ArrayList<>()).add(member);
            }
        }
        List<KineticBlockEntity> after = new ArrayList<>(bySource.getOrDefault(worldPosition, List.of()));
        double factor = (double) rpm / target;
        float fastest = 0.0F;
        for (int i = 0; i < after.size(); i++) {
            KineticBlockEntity member = after.get(i);
            fastest = Math.max(fastest, Math.abs(member.getTheoreticalSpeed()));
            // These set their own speed for what comes after them.
            if (!(member instanceof AiSpeedControllerBlockEntity) && !(member instanceof SpeedControllerBlockEntity)) {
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
        target = rpm;
        for (KineticBlockEntity member : after) {
            float before = member.getSpeed();
            member.setSpeed((float) (member.getTheoreticalSpeed() * factor));
            member.onSpeedChanged(before);
            member.sendData();
            // Saved with its new speed, or the world keeps the old one: loaded again, the controller says one speed and
            // the shafts after it another, and Create breaks the controller for the clash (Justin's, 2026-12-06).
            member.setChanged();
        }
        networkDirty = true; // work out the stress again
        setChanged();
        sendData();
    }

    /** Full speed: Create's maximum, less if that has been stalling the machinery. */
    int limit() {
        int max = AllConfigs.server().kinetics.maxRotationSpeed.get();
        return limit < 0 ? max : Math.min(limit, max);
    }

    void setSpeedShare(double share) {
        int wanted = (int) Math.round(share * limit() / STEP) * STEP;
        int now = target;
        if (Integer.signum(wanted) != Integer.signum(now)) {
            if (sinceSwitch < SWITCH_TICKS) {
                wanted = Integer.signum(now) * STEP;
            } else {
                sinceSwitch = 0;
            }
        }
        setTarget(wanted);
    }

    /** What it's really been set to, as a share of full speed (-1..1). */
    double speedShare() {
        return (double) target / Math.max(1, limit());
    }

    void stop() {
        if (target != 0) {
            sinceSwitch = 0;
            setTarget(0);
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (level == null || level.isClientSide()) {
            return;
        }
        sinceSwitch = Math.min(sinceSwitch + 1, SWITCH_TICKS);
        sinceStress++;
        // Asking for more than its power source can give stops everything on it, so learn not to.
        if (isOverStressed() && target != 0 && sinceStress >= SWITCH_TICKS) {
            sinceStress = 0;
            int asked = Math.abs(target);
            limit = Math.max(MIN_LIMIT, Math.min(limit(), asked) * 3 / 4);
            setTarget(Integer.signum(target) * Math.min(asked, limit));
            setChanged();
        }
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putInt("AiSpeed", target);
        tag.putInt("AiLimit", limit);
    }

    /** What Create's schematics keep: the AI sets the speed, but the limit it had to learn. */
    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        tag.putInt("AiLimit", limit);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        target = tag.getInt("AiSpeed");
        limit = tag.contains("AiLimit") ? tag.getInt("AiLimit") : -1;
    }
}
