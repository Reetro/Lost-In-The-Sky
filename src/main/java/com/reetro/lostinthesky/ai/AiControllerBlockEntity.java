package com.reetro.lostinthesky.ai;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.SubLevelHelper;
import dev.ryanhcode.sable.api.block.BlockEntitySubLevelActor;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.PlotChunkHolder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Drives whatever it's built into. It knows nothing about engines, balloons or wheels: it has a set of controls
 * ({@link AiRedstoneEmitterBlock}s and {@link AiSpeedControllerBlockEntity}s linked with a wrench), finds out by trying
 * them how each moves the vehicle ({@link ControlLearner}), and uses them to do its task ({@link Pilot}), going round
 * obstacles ({@link PathFollower}). Needs rotation at its front to run; without it, or off, its controls go to zero.
 */
public class AiControllerBlockEntity extends KineticBlockEntity implements BlockEntitySubLevelActor, MenuProvider {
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
    public static final int MAX_LINKS = 64;

    // Menu button ids (see AiControllerMenu#clickMenuButton).
    public static final int BUTTON_OFF = 0;
    public static final int BUTTON_FOLLOW = 1;
    public static final int BUTTON_STAY = 2;
    public static final int BUTTON_DISTANCE_DOWN = 3;
    public static final int BUTTON_DISTANCE_UP = 4;
    public static final int BUTTON_LEARN = 5;

    /** Controllers loaded on the client, for drawing link lines. */
    public static final Set<AiControllerBlockEntity> CLIENT_CONTROLLERS = Collections.newSetFromMap(new WeakHashMap<>());

    private static final double TICK = 0.05;
    /** Game ticks between changes to the controls. */
    private static final int OUTPUT_TICKS = 4;
    /** How often to look again where other vehicles are. */
    private static final int GRID_TICKS = 20;
    /** Share of its radius a vehicle's height can grow by for leaning. */
    private static final double MAX_LEAN = 0.35;
    /** How close, horizontally, counts as staying at the spot. */
    private static final double STAY_RANGE = 3.0;

    private Mode mode = Mode.OFF;
    private int followDistance = DEFAULT_DISTANCE;
    @Nullable
    private UUID followPlayer;
    @Nullable
    private Vector3d stayPos;
    /** By where they are (plot coordinates, so they move with the vehicle). */
    private final Map<BlockPos, Control> controls = new LinkedHashMap<>();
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
    private boolean outputsOn;
    private volatile Vector3dc velocity = new Vector3d();
    private volatile Vector3dc spin = new Vector3d();

    /** Synced to an open menu. */
    private final ContainerData data = new ContainerData() {
        @Override
        public int get(int index) {
            return switch (index) {
                case 0 -> mode.ordinal();
                case 1 -> followDistance;
                case 2 -> isOnShip() ? 1 : 0;
                case 3 -> controls.size();
                case 4 -> locked ? 1 : 0;
                case 5 -> pilot.canTurn() ? 1 : 0;
                case 6 -> mode != Mode.OFF && navigator.noWay() ? 1 : 0;
                case 7 -> isPowered() ? 1 : 0;
                case 8 -> learner.running() ? learner.done() : 0;
                case 9 -> learner.total();
                case 10 -> pilot.canMove() || pilot.canFly() ? 1 : 0;
                default -> 0;
            };
        }

        @Override
        public void set(int index, int value) {
        }

        @Override
        public int getCount() {
            return AiControllerMenu.DATA_COUNT;
        }
    };

    public AiControllerBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    /** True if this block sits on a Sable physics object. */
    public boolean isOnShip() {
        return getSubLevel() != null;
    }

    /** The shaft at its front is turning (and not overstressed). */
    public boolean isPowered() {
        return getSpeed() != 0.0F;
    }

    @Nullable
    private SubLevel getSubLevel() {
        return level == null ? null : Sable.HELPER.getContaining(this);
    }

    public List<BlockPos> links() {
        return List.copyOf(controls.keySet());
    }

    /** This block's centre in world space (moved with the vehicle). */
    private Vector3d worldCenter(SubLevel subLevel) {
        return subLevel.logicalPose().transformPosition(
                new Vector3d(worldPosition.getX() + 0.5, worldPosition.getY() + 0.5, worldPosition.getZ() + 0.5));
    }

    private static Vector3d middle(SubLevel subLevel) {
        BoundingBox3ic bounds = subLevel.getPlot().getBoundingBox();
        return subLevel.logicalPose().transformPosition(new Vector3d((bounds.minX() + bounds.maxX() + 1) * 0.5,
                (bounds.minY() + bounds.maxY() + 1) * 0.5, (bounds.minZ() + bounds.maxZ() + 1) * 0.5));
    }

    // ---------------------------------------------------------------- linking

    private boolean isControl(BlockPos pos) {
        return level != null && (level.getBlockState(pos).getBlock() instanceof AiRedstoneEmitterBlock
                || level.getBlockEntity(pos) instanceof AiSpeedControllerBlockEntity);
    }

    /** Blocks on this vehicle that can be linked. */
    public List<BlockPos> linkCandidates() {
        List<BlockPos> found = new ArrayList<>();
        SubLevel subLevel = getSubLevel();
        if (subLevel == null) {
            return found;
        }
        for (PlotChunkHolder holder : subLevel.getPlot().getLoadedChunks()) {
            var chunk = holder.getChunk();
            for (int index = 0; index < chunk.getSectionsCount(); index++) {
                LevelChunkSection section = chunk.getSection(index);
                if (section.hasOnlyAir() || !section.maybeHas(state -> state.getBlock() instanceof AiRedstoneEmitterBlock
                        || state.getBlock() instanceof AiSpeedControllerBlock)) {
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

    public boolean isLinkCandidate(BlockPos pos) {
        return isControl(pos) && level != null && Sable.HELPER.getContaining(level, pos) == getSubLevel();
    }

    /** Links or unlinks a control. Returns true if it's linked now; false if unlinked or the controller is full. */
    public boolean toggleLink(BlockPos pos) {
        boolean linked = false;
        if (controls.containsKey(pos)) {
            output(pos, 0.0);
            controls.remove(pos);
        } else if (controls.size() < MAX_LINKS) {
            controls.put(pos.immutable(), newControl(pos));
            linked = true;
        } else {
            return false;
        }
        learner.cancel();
        sendData();
        setChanged();
        return linked;
    }

    private Control newControl(BlockPos pos) {
        return new Control(level != null && level.getBlockEntity(pos) instanceof AiSpeedControllerBlockEntity ? -1.0 : 0.0);
    }

    // ---------------------------------------------------------------- orders

    void handleButton(ServerPlayer player, int id) {
        SubLevel subLevel = getSubLevel();
        if (subLevel == null) {
            return;
        }
        switch (id) {
            case BUTTON_OFF -> {
                mode = Mode.OFF;
                learner.cancel();
            }
            case BUTTON_FOLLOW -> {
                mode = Mode.FOLLOW;
                followPlayer = player.getUUID();
            }
            case BUTTON_STAY -> {
                mode = Mode.STAY;
                stayPos = worldCenter(subLevel);
            }
            case BUTTON_DISTANCE_DOWN -> followDistance = Math.max(MIN_DISTANCE, followDistance - DISTANCE_STEP);
            case BUTTON_DISTANCE_UP -> followDistance = Math.min(MAX_DISTANCE, followDistance + DISTANCE_STEP);
            case BUTTON_LEARN -> learner.start(new ArrayList<>(controls.values()));
            default -> {
                return;
            }
        }
        if (mode != Mode.FOLLOW) {
            followPlayer = null;
        }
        if (mode != Mode.STAY) {
            stayPos = null;
        }
        grid = null;
        navigator.reset();
        setChanged();
    }

    // ---------------------------------------------------------------- running

    @Override
    public void sable$physicsTick(ServerSubLevel subLevel, RigidBodyHandle handle, double dt) {
        if (handle != null && handle.isValid()) {
            velocity = handle.getLinearVelocity(new Vector3d());
            spin = handle.getAngularVelocity(new Vector3d());
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (level instanceof ServerLevel serverLevel) {
            run(serverLevel, getSubLevel());
        }
    }

    private void run(ServerLevel level, @Nullable SubLevel subLevel) {
        if (level.getGameTime() % 20 == 0 && controls.keySet().removeIf(pos -> level.isLoaded(pos) && !isControl(pos))) {
            learner.cancel();
            sendData();
            setChanged();
        }
        locked = subLevel != null && PhysicsLock.isLocked(level, subLevel);
        if (subLevel == null || !isPowered() || mode == Mode.OFF && !learner.running()) {
            if (subLevel != null && mode != Mode.OFF) {
                AiPathDebug.explain(level, "no_power");
            }
            stop();
            return;
        }
        if (locked) {
            AiPathDebug.explain(level, "locked");
            // Leave everything as it is: shutting off a burner would drop it the moment it's unlocked.
            pilot.reset();
            return;
        }
        List<Control> list = new ArrayList<>(controls.values());
        Motion motion = new Motion(subLevel.logicalPose().orientation(), velocity, spin);
        Direction forward = getBlockState().getValue(AiControllerBlock.HORIZONTAL_FACING);
        pilot.setHint(forward.getStepX(), forward.getStepZ());
        pilot.observe(motion, list, TICK);
        if (!learner.running() && !list.isEmpty() && list.stream().anyMatch(control -> !control.learned)) {
            learner.start(list);
        }
        if (learner.running()) {
            AiPathDebug.explain(level, "learning", learner.done(), learner.total());
            learner.update(motion, list, pilot, TICK);
            if (!learner.running()) {
                navigator.reset();
                grid = null;
                if (mode == Mode.STAY) {
                    stayPos = worldCenter(subLevel); // learning will have moved it
                }
                setChanged();
            }
        } else {
            pilot.survey(list);
            drive(level, subLevel, motion, list);
        }
        if (level.getGameTime() % OUTPUT_TICKS == 0) {
            controls.forEach((pos, control) -> output(pos, control.min < 0.0 ? control.value : control.power() / 15.0));
            outputsOn = true;
        }
    }

    private void drive(ServerLevel level, SubLevel subLevel, Motion motion, List<Control> list) {
        Vector3d goal = switch (mode) {
            case OFF -> null;
            case STAY -> stayPos;
            case FOLLOW -> followGoal(level, subLevel);
        };
        if (goal == null || list.isEmpty()) {
            if (list.isEmpty()) {
                AiPathDebug.explain(level, "no_controls");
            } else if (!targetAboard(level, subLevel)) {
                AiPathDebug.explain(level, "no_target");
            }
            navigator.reset();
            pilot.setMayPark(true);
            pilot.drive(motion, list, new Vector3d(), 1.0, true, true);
            return;
        }
        if (level.getGameTime() - sizeTime >= GRID_TICKS) {
            sizeTime = level.getGameTime();
            measure(level, subLevel);
        }
        Vector3d middle = middle(subLevel);
        // The goal is for this block's height; the path is for the middle of the vehicle.
        Vector3d middleGoal = new Vector3d(goal);
        middleGoal.y += middle.y - worldCenter(subLevel).y;
        boolean flat = !pilot.canFly();
        int cell = PathSearch.cellSize(radius, halfHeight, flat);
        if (grid == null || gridCell != cell || level.getGameTime() - gridTime >= GRID_TICKS) {
            LevelGrid world = new LevelGrid(level, subLevel, middle, cell);
            grid = flat ? new GroundGrid(level, world, cell, middle.y - halfHeight, middle) : world;
            gridCell = cell;
            gridTime = level.getGameTime();
        }
        double range = mode == Mode.FOLLOW ? followDistance : STAY_RANGE;
        PathFollower.Orders orders = navigator.update(grid, middle, velocity, middleGoal, range, radius, halfHeight, flat);
        Vector3d toPoint = new Vector3d(orders.point()).sub(middle);
        pilot.setTopSpeed(orders.speed());
        pilot.setMayPark(orders.stop());
        pilot.drive(motion, list, toPoint, orders.range(), orders.careful(), orders.brake());

        Player followed = mode == Mode.FOLLOW && followPlayer != null ? level.getPlayerByUUID(followPlayer) : null;
        Vector3d end = followed == null ? new Vector3d(goal)
                : new Vector3d(followed.getX(), followed.getY() + followed.getBbHeight() * 0.5, followed.getZ());
        AiPathDebug.send(level, worldPosition, navigator, end);
    }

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
     * Over the player's head, half the follow distance up (at least 4); the vehicle stops {@link #followDistance} short
     * of it. Null (stay put) if the player is gone or riding this vehicle.
     */
    @Nullable
    private Vector3d followGoal(ServerLevel level, SubLevel subLevel) {
        Player player = followPlayer == null ? null : level.getPlayerByUUID(followPlayer);
        if (player == null || player.isSpectator() || Sable.HELPER.getTrackingOrVehicleSubLevel(player) == subLevel) {
            return null;
        }
        return new Vector3d(player.getX(), player.getY() + Math.max(4.0, followDistance * 0.5), player.getZ());
    }

    /** Whoever it's following is standing on or riding this vehicle. */
    private boolean targetAboard(ServerLevel level, SubLevel subLevel) {
        Player player = followPlayer == null ? null : level.getPlayerByUUID(followPlayer);
        return player != null && Sable.HELPER.getTrackingOrVehicleSubLevel(player) == subLevel;
    }

    private void stop() {
        learner.cancel();
        pilot.reset();
        navigator.reset();
        grid = null;
        for (Control control : controls.values()) {
            control.value = 0.0;
            control.actual = 0.0;
        }
        if (outputsOn) {
            outputsOn = false;
            controls.keySet().forEach(pos -> output(pos, 0.0));
        }
    }

    private void output(BlockPos pos, double value) {
        if (level == null || !level.isLoaded(pos)) {
            return;
        }
        if (level.getBlockEntity(pos) instanceof AiSpeedControllerBlockEntity speed) {
            if (value == 0.0) {
                speed.stop();
            } else {
                speed.setSpeedShare(value);
            }
        } else {
            AiRedstoneEmitterBlock.set(level, pos, (int) Math.round(Mth.clamp(value, 0.0, 1.0) * 15.0));
        }
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    public void initialize() {
        super.initialize();
        if (level != null && level.isClientSide()) {
            CLIENT_CONTROLLERS.add(this);
        }
    }

    @Override
    public void invalidate() {
        super.invalidate();
        CLIENT_CONTROLLERS.remove(this);
    }

    @Override
    public void destroy() {
        super.destroy();
        if (level != null && !level.isClientSide()) {
            controls.keySet().forEach(pos -> output(pos, 0.0));
        }
    }

    // ---------------------------------------------------------------- menu

    @Override
    public Component getDisplayName() {
        return Component.translatable("block.lost_in_the_sky.ai_controller");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory inventory, Player player) {
        return new AiControllerMenu(containerId, inventory, this, data);
    }

    // ---------------------------------------------------------------- saving and sync

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        ListTag list = new ListTag();
        controls.forEach((pos, control) -> {
            CompoundTag entry = new CompoundTag();
            entry.putLong("pos", pos.asLong());
            entry.putDouble("min", control.min);
            if (!clientPacket && control.learned) {
                for (int axis = 0; axis < Motion.AXES; axis++) {
                    entry.putDouble("effect" + axis, control.effect[axis]);
                }
                entry.putDouble("lag_seconds", control.lag);
                entry.putDouble("learned_forward_speed", control.learnedSpeed);
                entry.putDouble("actual", control.actual);
                entry.putDouble("value", control.value);
            }
            list.add(entry);
        });
        tag.put("controls", list);
        if (clientPacket) {
            return;
        }
        tag.putString("mode", mode.name());
        tag.putInt("follow_distance", followDistance);
        if (followPlayer != null) {
            tag.putUUID("follow_player", followPlayer);
        }
        if (stayPos != null) {
            tag.putDouble("stay_x", stayPos.x);
            tag.putDouble("stay_y", stayPos.y);
            tag.putDouble("stay_z", stayPos.z);
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        controls.clear();
        ListTag list = tag.getList("controls", Tag.TAG_COMPOUND);
        for (int i = 0; i < Math.min(list.size(), MAX_LINKS); i++) {
            CompoundTag entry = list.getCompound(i);
            Control control = new Control(entry.getDouble("min"));
            // "lag" is what versions that misread redstone saved: learn again.
            // A nonzero "learned_speed" was measured when forward was the other way: learn again.
            if (entry.contains("lag_seconds") && entry.getDouble("learned_speed") == 0.0) {
                for (int axis = 0; axis < Motion.AXES; axis++) {
                    control.effect[axis] = entry.getDouble("effect" + axis);
                }
                control.lag = entry.getDouble("lag_seconds");
                control.learnedSpeed = entry.getDouble("learned_forward_speed");
                control.actual = entry.getDouble("actual");
                control.value = entry.getDouble("value");
                control.learned = true;
            }
            controls.put(BlockPos.of(entry.getLong("pos")), control);
        }
        if (clientPacket) {
            return;
        }
        try {
            mode = Mode.valueOf(tag.getString("mode"));
        } catch (IllegalArgumentException e) {
            mode = Mode.OFF;
        }
        followDistance = tag.contains("follow_distance")
                ? Mth.clamp(tag.getInt("follow_distance"), MIN_DISTANCE, MAX_DISTANCE) : DEFAULT_DISTANCE;
        followPlayer = tag.hasUUID("follow_player") ? tag.getUUID("follow_player") : null;
        stayPos = tag.contains("stay_x")
                ? new Vector3d(tag.getDouble("stay_x"), tag.getDouble("stay_y"), tag.getDouble("stay_z")) : null;
        if (mode == Mode.STAY && stayPos == null || mode == Mode.FOLLOW && followPlayer == null) {
            mode = Mode.OFF;
        }
        outputsOn = true; // whatever they were left at, stop() has to be able to clear it
    }
}
