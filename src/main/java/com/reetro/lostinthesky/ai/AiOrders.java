package com.reetro.lostinthesky.ai;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** What a controller has been told to do. */
public final class AiOrders {
    public enum Mode {
        OFF, FOLLOW, STAY;

        public static Mode byId(int id) {
            return id >= 0 && id < values().length ? values()[id] : OFF;
        }
    }

    public static final int MIN_DISTANCE = 4;
    public static final int MAX_DISTANCE = 64;
    public static final int DISTANCE_STEP = 4;
    public static final int DEFAULT_DISTANCE = 16;

    private Mode mode = Mode.OFF;
    private int followDistance = DEFAULT_DISTANCE;
    @Nullable
    private UUID followPlayer;
    @Nullable
    private Vector3d stayPosition;

    Mode mode() {
        return mode;
    }

    int followDistance() {
        return followDistance;
    }

    /** Whoever it's to follow, if they're in this dimension. */
    @Nullable
    Player player(ServerLevel level) {
        return followPlayer == null ? null : level.getPlayerByUUID(followPlayer);
    }

    @Nullable
    Vector3d stayPosition() {
        return stayPosition == null ? null : new Vector3d(stayPosition);
    }

    void off() {
        mode = Mode.OFF;
        followPlayer = null;
        stayPosition = null;
    }

    void follow(UUID player) {
        mode = Mode.FOLLOW;
        followPlayer = player;
        stayPosition = null;
    }

    void stay(Vector3dc position) {
        mode = Mode.STAY;
        followPlayer = null;
        stayPosition = new Vector3d(position);
    }

    /** It's been moved, and that's all right: if it was to stay, it's to stay here. */
    void moved(Vector3dc position) {
        if (mode == Mode.STAY) {
            stay(position);
        }
    }

    void changeDistance(int by) {
        followDistance = Mth.clamp(followDistance + by, MIN_DISTANCE, MAX_DISTANCE);
    }

    void write(CompoundTag tag) {
        tag.putString("mode", mode.name());
        tag.putInt("follow_distance", followDistance);
        if (followPlayer != null) {
            tag.putUUID("follow_player", followPlayer);
        }
        if (stayPosition != null) {
            tag.putDouble("stay_x", stayPosition.x);
            tag.putDouble("stay_y", stayPosition.y);
            tag.putDouble("stay_z", stayPosition.z);
        }
    }

    void read(CompoundTag tag) {
        try {
            mode = Mode.valueOf(tag.getString("mode"));
        } catch (IllegalArgumentException e) {
            mode = Mode.OFF;
        }
        followDistance = tag.contains("follow_distance")
                ? Mth.clamp(tag.getInt("follow_distance"), MIN_DISTANCE, MAX_DISTANCE) : DEFAULT_DISTANCE;
        followPlayer = tag.hasUUID("follow_player") ? tag.getUUID("follow_player") : null;
        stayPosition = tag.contains("stay_x")
                ? new Vector3d(tag.getDouble("stay_x"), tag.getDouble("stay_y"), tag.getDouble("stay_z")) : null;
        if (mode == Mode.STAY && stayPosition == null || mode == Mode.FOLLOW && followPlayer == null) {
            mode = Mode.OFF;
        }
    }
}
