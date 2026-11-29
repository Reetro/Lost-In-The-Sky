package com.reetro.lostinthesky.ship;

import dev.eriksonn.aeronautics.content.blocks.propeller.small.BasePropellerBlockEntity;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.block.BlockEntitySubLevelActor;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.physics.mass.MassData;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.physics.config.dimension_physics.DimensionPhysicsData;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.PlotChunkHolder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * The ship brain flies its ship with the thrusters it's linked to (propellers, propeller bearings, fans: anything
 * {@link ThrustControl} sees pushing the ship). It adds no force of its own: it only sets each linked thruster's
 * throttle, so the ship can do no more than its thrusters allow, and falls if they can't hold it up.
 *
 * <p>Each game tick ({@link #serverTick}) it works out a goal (follow a player / stay put), finds its linked
 * thrusters and checks the Physics Staff lock. Each physics step ({@link #sable$physicsTick})
 * it hands each thruster's measured full-power force and torque to {@link FlightController}, which picks the throttles.
 *
 * <p>Off: the brain lets go, thrusters run as if it weren't there. Locked with the Physics Staff, or off a ship:
 * linked thrusters idle (burners and vents hold their last setting).
 */
public class ShipBrainBlockEntity extends BlockEntity implements BlockEntitySubLevelActor, MenuProvider {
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
    /** How close, horizontally, counts as staying at the spot. */
    private static final double STAY_RANGE = 3.0;
    /** How often to look again where other ships are. */
    private static final int GRID_TICKS = 20;

    // Menu button ids (see ShipBrainMenu#clickMenuButton).
    public static final int BUTTON_OFF = 0;
    public static final int BUTTON_FOLLOW = 1;
    public static final int BUTTON_STAY = 2;
    public static final int BUTTON_DISTANCE_DOWN = 3;
    public static final int BUTTON_DISTANCE_UP = 4;

    /** Brains loaded on the client, for drawing link lines. */
    public static final Set<ShipBrainBlockEntity> CLIENT_BRAINS = Collections.newSetFromMap(new WeakHashMap<>());

    private Mode mode = Mode.OFF;
    private int followDistance = DEFAULT_DISTANCE;
    @Nullable
    private UUID followPlayer;
    @Nullable
    private Vector3d stayPos;
    /** Linked thruster positions (plot coordinates, so they move with the ship). Replaced, never mutated. */
    private volatile List<BlockPos> links = List.of();

    // Set each game tick for the physics step.
    @Nullable
    private volatile Vector3dc goal;
    private volatile Object[] thrusters = new Object[0];
    private volatile boolean locked;
    private volatile boolean released = true;
    private final AltitudeController altitude = new AltitudeController();
    private final PathFollower pilot = new PathFollower();
    /** Where to head next, or null to stay put. */
    @Nullable
    private volatile PathFollower.Orders orders;
    private volatile Vector3dc shipVelocity = new Vector3d();
    @Nullable
    private LevelGrid grid;
    private int gridCell;
    private long gridTime;
    /** 0..1 for the linked burners and vents, or -1 until the first physics step has worked it out. */
    private volatile double gasThrottle = -1.0;
    private final SignalStepper stepper = new SignalStepper();
    /** Redstone signal the brain gives out, 0-15. */
    private int signal;
    private final FlightController controller = new FlightController();

    /** Synced to an open menu. */
    private final ContainerData data = new ContainerData() {
        @Override
        public int get(int index) {
            return switch (index) {
                case 0 -> mode.ordinal();
                case 1 -> followDistance;
                case 2 -> isOnShip() ? 1 : 0;
                case 3 -> links.size();
                case 4 -> locked ? 1 : 0;
                case 5 -> controller.canTurn() ? 1 : 0;
                case 6 -> mode != Mode.OFF && pilot.noWay() ? 1 : 0;
                default -> 0;
            };
        }

        @Override
        public void set(int index, int value) {
        }

        @Override
        public int getCount() {
            return ShipBrainMenu.DATA_COUNT;
        }
    };

    public ShipBrainBlockEntity(BlockPos pos, BlockState state) {
        super(ShipBrains.SHIP_BRAIN_BE.get(), pos, state);
    }

    /** True if this block sits on a Sable physics object (an assembled ship). */
    public boolean isOnShip() {
        return getSubLevel() != null;
    }

    @Nullable
    private SubLevel getSubLevel() {
        return level == null ? null : Sable.HELPER.getContaining(this);
    }

    public List<BlockPos> links() {
        return links;
    }

    /** The brain block's centre in world space (moved with the ship). */
    private Vector3d worldCenter(SubLevel subLevel, Vector3d out) {
        out.set(worldPosition.getX() + 0.5, worldPosition.getY() + 0.5, worldPosition.getZ() + 0.5);
        return subLevel.logicalPose().transformPosition(out);
    }

    // ---------------------------------------------------------------- linking

    /** Blocks on this ship that can move it: the ones the wrench can link. */
    public List<BlockPos> linkCandidates() {
        SubLevel subLevel = getSubLevel();
        List<BlockPos> candidates = new ArrayList<>();
        if (subLevel == null) {
            return candidates;
        }
        for (BlockEntitySubLevelActor actor : subLevel.getPlot().getBlockEntityActors()) {
            if (actor != this && actor instanceof BlockEntity be && !be.isRemoved() && ThrustControl.canMoveShip(actor)) {
                candidates.add(be.getBlockPos().immutable());
            }
        }
        for (PlotChunkHolder holder : subLevel.getPlot().getLoadedChunks()) {
            for (BlockEntity be : holder.getChunk().getBlockEntities().values()) {
                if (!be.isRemoved() && BalloonLift.isGasSource(be) && !candidates.contains(be.getBlockPos())) {
                    candidates.add(be.getBlockPos().immutable());
                }
            }
        }
        return candidates;
    }

    public boolean isLinkCandidate(BlockPos pos) {
        return linkCandidates().contains(pos);
    }

    /** Links or unlinks a thruster. Returns true if it's linked now; false if unlinked or the brain is full. */
    public boolean toggleLink(BlockPos pos) {
        List<BlockPos> next = new ArrayList<>(links);
        boolean linked;
        if (next.remove(pos)) {
            linked = false;
            if (level != null && level.getBlockEntity(pos) instanceof BlockEntity be) {
                ThrustControl.clearThrottle(be);
                BrainSignal.release(be);
            }
        } else if (next.size() < MAX_LINKS) {
            next.add(pos.immutable());
            linked = true;
        } else {
            return false;
        }
        links = List.copyOf(next);
        syncToClient();
        return linked;
    }

    private void syncToClient() {
        setChanged();
        if (level != null && !level.isClientSide()) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    // ---------------------------------------------------------------- orders

    void handleButton(ServerPlayer player, int id) {
        switch (id) {
            case BUTTON_OFF -> {
                mode = Mode.OFF;
                followPlayer = null;
                stayPos = null;
            }
            case BUTTON_FOLLOW -> {
                mode = Mode.FOLLOW;
                followPlayer = player.getUUID();
                stayPos = null;
            }
            case BUTTON_STAY -> {
                SubLevel subLevel = getSubLevel();
                if (subLevel == null) {
                    return;
                }
                mode = Mode.STAY;
                followPlayer = null;
                stayPos = worldCenter(subLevel, new Vector3d());
            }
            case BUTTON_DISTANCE_DOWN -> followDistance = Math.max(MIN_DISTANCE, followDistance - DISTANCE_STEP);
            case BUTTON_DISTANCE_UP -> followDistance = Math.min(MAX_DISTANCE, followDistance + DISTANCE_STEP);
            default -> {
                return;
            }
        }
        goal = null;
        stopNavigating();
        setChanged();
    }

    // ---------------------------------------------------------------- game tick

    public static void serverTick(Level level, BlockPos pos, BlockState state, ShipBrainBlockEntity brain) {
        brain.updateServer((ServerLevel) level);
    }

    private void updateServer(ServerLevel level) {
        SubLevel subLevel = getSubLevel();
        List<BlockPos> currentLinks = links;
        Object[] found = new Object[currentLinks.size()];
        for (int i = 0; i < found.length; i++) {
            BlockEntity be = level.getBlockEntity(currentLinks.get(i));
            found[i] = be != this && (be instanceof BlockEntitySubLevelActor || BalloonLift.isGasSource(be)) ? be : null;
        }
        thrusters = found;
        locked = subLevel != null && PhysicsLock.isLocked(level, subLevel);

        if (mode == Mode.OFF) {
            goal = null;
            controller.reset();
            stopNavigating();
            releaseThrottles(found);
            stopSignal();
            return;
        }
        released = false;
        if (subLevel == null) {
            goal = null;
            stopNavigating();
            idleThrottles(found);
            stopSignal();
            return;
        }
        goal = switch (mode) {
            case OFF -> null;
            case STAY -> stayPos;
            case FOLLOW -> followGoal(level, subLevel);
        };
        orders = locked || goal == null ? null : navigate(level, subLevel);
        updateSignal(level);
        if (orders != null && goal != null) {
            Player followed = mode == Mode.FOLLOW && followPlayer != null ? level.getPlayerByUUID(followPlayer) : null;
            Vector3d end = followed == null ? new Vector3d(goal)
                    : new Vector3d(followed.getX(), followed.getY() + followed.getBbHeight() * 0.5, followed.getZ());
            ShipPathDebug.send(level, worldPosition, pilot, end);
        }
    }

    /** Plans the way round obstacles for the middle of the ship, and says where to head next. */
    @Nullable
    private PathFollower.Orders navigate(ServerLevel level, SubLevel subLevel) {
        Vector3dc target = goal;
        if (target == null || thrusters.length == 0) {
            return null;
        }
        BoundingBox3ic bounds = subLevel.getPlot().getBoundingBox();
        double sizeX = bounds.maxX() - bounds.minX() + 1.0;
        double sizeY = bounds.maxY() - bounds.minY() + 1.0;
        double sizeZ = bounds.maxZ() - bounds.minZ() + 1.0;
        double radius = Math.hypot(sizeX, sizeZ) * 0.5;
        Vector3d middle = shipMiddle(subLevel);
        // The goal is for the brain's height; the path is for the middle of the ship.
        Vector3d middleGoal = new Vector3d(target);
        middleGoal.y += middle.y - worldCenter(subLevel, new Vector3d()).y;
        int cell = PathSearch.cellSize(radius, sizeY * 0.5);
        if (grid == null || gridCell != cell || level.getGameTime() - gridTime >= GRID_TICKS) {
            grid = new LevelGrid(level, subLevel, middle, cell);
            gridCell = cell;
            gridTime = level.getGameTime();
        }
        double range = mode == Mode.FOLLOW ? followDistance : STAY_RANGE;
        return pilot.update(grid, middle, new Vector3d(shipVelocity), middleGoal, range, radius, sizeY * 0.5);
    }

    private static Vector3d shipMiddle(SubLevel subLevel) {
        BoundingBox3ic bounds = subLevel.getPlot().getBoundingBox();
        return subLevel.logicalPose().transformPosition(new Vector3d((bounds.minX() + bounds.maxX() + 1) * 0.5,
                (bounds.minY() + bounds.maxY() + 1) * 0.5, (bounds.minZ() + bounds.maxZ() + 1) * 0.5));
    }

    /** Drops the current path; it looks for a new one when it's next under way. */
    private void stopNavigating() {
        orders = null;
        grid = null;
        pilot.reset();
    }

    /** Sends the burners and vents their redstone signal. A locked ship keeps the one it has. */
    private void updateSignal(ServerLevel level) {
        boolean anyGas = false;
        for (Object thruster : thrusters) {
            anyGas |= BalloonLift.isGasSource(thruster);
        }
        if (!anyGas) {
            stopSignal();
            return;
        }
        if (!locked && gasThrottle >= 0.0 && level.getGameTime() % SignalStepper.INTERVAL == 0) {
            int from = signal;
            if (from == 0) {
                // Taking over: start from what they already have, so the ship doesn't lurch.
                for (Object thruster : thrusters) {
                    from = Math.max(from, BalloonLift.currentSignal(thruster));
                }
            }
            setSignal(stepper.next(from, gasThrottle));
        }
        // Also when unchanged: a burner may have just loaded, or been linked.
        for (Object thruster : thrusters) {
            if (signal > 0 && BalloonLift.isGasSource(thruster)) {
                BrainSignal.send((BlockEntity) thruster, signal);
            }
        }
    }

    private void setSignal(int next) {
        if (signal != next && level != null) {
            signal = next;
            level.updateNeighborsAt(worldPosition, getBlockState().getBlock());
            setChanged();
        }
    }

    /** The brain stops giving out redstone; burners and vents go back to whatever else powers them. */
    void stopSignal() {
        gasThrottle = -1.0;
        altitude.reset();
        setSignal(0);
        for (Object thruster : thrusters) {
            if (BalloonLift.isGasSource(thruster)) {
                BrainSignal.release((BlockEntity) thruster);
            }
        }
    }

    public int signal() {
        return signal;
    }

    /**
     * Over the player's head, half the follow distance up (at least 4); the ship stops {@link #followDistance} short of
     * it. Null (idle, holding height) if the player is gone or riding this ship.
     */
    @Nullable
    private Vector3dc followGoal(ServerLevel level, SubLevel subLevel) {
        Player player = followPlayer == null ? null : level.getPlayerByUUID(followPlayer);
        if (player == null || player.isSpectator() || Sable.HELPER.getTrackingOrVehicleSubLevel(player) == subLevel) {
            return null;
        }
        return new Vector3d(player.getX(), player.getY() + Math.max(4.0, followDistance * 0.5), player.getZ());
    }

    private void releaseThrottles(Object[] actors) {
        if (!released) {
            for (Object actor : actors) {
                if (actor != null) {
                    ThrustControl.clearThrottle(actor);
                }
            }
            released = true;
        }
    }

    /** Burners and vents keep their last setting: emptying the balloon would drop the ship once it's unlocked. */
    private static void idleThrottles(Object[] actors) {
        for (Object actor : actors) {
            if (actor != null && !BalloonLift.isGasSource(actor)) {
                ThrustControl.setThrottle(actor, 0.0);
            }
        }
    }

    // ---------------------------------------------------------------- physics step

    @Override
    public void sable$physicsTick(ServerSubLevel subLevel, RigidBodyHandle handle, double dt) {
        Object[] actors = thrusters;
        if (mode == Mode.OFF || actors.length == 0) {
            return;
        }
        if (locked || handle == null || !handle.isValid() || dt <= 0.0) {
            controller.reset();
            idleThrottles(actors);
            return;
        }
        MassData mass = subLevel.getMassTracker();
        if (mass == null || mass.isInvalid() || mass.getMass() <= 0.0) {
            controller.reset();
            idleThrottles(actors);
            return;
        }
        long gameTime = subLevel.getLevel().getGameTime();
        Quaterniondc orientation = subLevel.logicalPose().orientation();
        Vector3dc centerOfMass = mass.getCenterOfMass();
        int n = actors.length;
        Vector3d[] forces = new Vector3d[n];
        Vector3d[] torques = new Vector3d[n];
        Vector3d[] offsets = new Vector3d[n];
        boolean[] reversible = new boolean[n];
        for (int i = 0; i < n; i++) {
            ThrustControl.Sample sample = actors[i] == null ? null : ThrustControl.freshSample(actors[i], gameTime);
            forces[i] = new Vector3d();
            torques[i] = new Vector3d();
            offsets[i] = new Vector3d();
            // Aeronautics propellers have a reverse setting, so they can push either way.
            reversible[i] = actors[i] instanceof BasePropellerBlockEntity;
            if (actors[i] instanceof BlockEntity be) {
                BlockPos pos = be.getBlockPos();
                offsets[i].set(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5).sub(centerOfMass);
            }
            if (sample != null) {
                forces[i].set(sample.force);
                // Torque about the centre of mass: sum(p x f) - c x sum(f).
                torques[i].set(sample.moment).sub(centerOfMass.cross(sample.force, new Vector3d()));
            }
        }
        PathFollower.Orders heading = orders;
        Vector3d toGoal = heading == null ? null : shipMiddle(subLevel).negate().add(heading.point());
        Vector3d velocity = handle.getLinearVelocity(new Vector3d());
        shipVelocity = velocity;
        double[] throttles = controller.step(forces, torques, offsets, reversible, mass.getMass(), mass.getInverseInertiaTensor(), orientation,
                velocity, handle.getAngularVelocity(new Vector3d()), DimensionPhysicsData.getGravity(subLevel.getLevel()),
                toGoal, heading == null ? 0.0 : heading.range(), heading != null && heading.careful(),
                heading != null && heading.brake(), dt);
        for (int i = 0; i < n; i++) {
            if (actors[i] != null && !BalloonLift.isGasSource(actors[i])) {
                ThrustControl.setThrottle(actors[i], throttles[i]);
            }
        }
        gasThrottle = BalloonLift.throttle(altitude, subLevel, actors, mass.getMass(), toGoal == null ? 0.0 : toGoal.y,
                velocity.y, controller.unpoweredClimb(), dt);
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null && level.isClientSide()) {
            CLIENT_BRAINS.add(this);
        }
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        if (level != null && level.isClientSide()) {
            CLIENT_BRAINS.remove(this);
        } else {
            released = false;
            releaseThrottles(thrusters);
            for (Object thruster : thrusters) {
                BrainSignal.forget(thruster);
            }
        }
    }

    // ---------------------------------------------------------------- menu

    @Override
    public Component getDisplayName() {
        return Component.translatable("block.lost_in_the_sky.ship_brain");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory inventory, Player player) {
        return new ShipBrainMenu(containerId, inventory, this, data);
    }

    // ---------------------------------------------------------------- saving and sync

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putString("mode", mode.name());
        tag.putInt("follow_distance", followDistance);
        tag.putInt("signal", signal);
        if (followPlayer != null) {
            tag.putUUID("follow_player", followPlayer);
        }
        if (stayPos != null) {
            tag.putDouble("stay_x", stayPos.x);
            tag.putDouble("stay_y", stayPos.y);
            tag.putDouble("stay_z", stayPos.z);
        }
        writeLinks(tag);
    }

    private void writeLinks(CompoundTag tag) {
        ListTag list = new ListTag();
        for (BlockPos pos : links) {
            list.add(NbtUtils.writeBlockPos(pos));
        }
        tag.put("links", list);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains("mode")) {
            try {
                mode = Mode.valueOf(tag.getString("mode"));
            } catch (IllegalArgumentException e) {
                mode = Mode.OFF;
            }
            followDistance = tag.contains("follow_distance")
                    ? Mth.clamp(tag.getInt("follow_distance"), MIN_DISTANCE, MAX_DISTANCE)
                    : DEFAULT_DISTANCE;
            signal = Mth.clamp(tag.getInt("signal"), 0, 15);
            followPlayer = tag.hasUUID("follow_player") ? tag.getUUID("follow_player") : null;
            stayPos = tag.contains("stay_x")
                    ? new Vector3d(tag.getDouble("stay_x"), tag.getDouble("stay_y"), tag.getDouble("stay_z"))
                    : null;
            if (mode == Mode.STAY && stayPos == null || mode == Mode.FOLLOW && followPlayer == null) {
                mode = Mode.OFF;
            }
        }
        List<BlockPos> loaded = new ArrayList<>();
        ListTag list = tag.getList("links", Tag.TAG_INT_ARRAY);
        for (int i = 0; i < list.size() && loaded.size() < MAX_LINKS; i++) {
            if (list.get(i) instanceof IntArrayTag array && array.size() == 3) {
                int[] xyz = array.getAsIntArray();
                loaded.add(new BlockPos(xyz[0], xyz[1], xyz[2]));
            }
        }
        links = List.copyOf(loaded);
        goal = null;
    }

    /** Clients only need the links (for the wrench lines). */
    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        writeLinks(tag);
        return tag;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
