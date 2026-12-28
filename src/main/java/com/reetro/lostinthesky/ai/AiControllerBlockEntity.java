package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.ai.graph.GraphFormat;
import com.reetro.lostinthesky.ai.graph.GraphFormatException;
import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.GraphModel;
import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.network.LiveGraphPayload;
import net.minecraft.world.SimpleMenuProvider;
import java.util.List;
import java.util.Map;
import com.reetro.lostinthesky.ai.graph.GraphRunner;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.infrastructure.config.AllConfigs;
import dev.ryanhcode.sable.api.block.BlockEntitySubLevelActor;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * Drives whatever it's built into. This is only the block: {@link AiBrain} runs it, by its graph, and {@link AiVehicle}
 * does it, with the controls linked to it (Create parts, see {@link CreateControls}).
 * Needs rotation at its front to run; without it, or off, its controls go to zero.
 */
public class AiControllerBlockEntity extends KineticBlockEntity implements BlockEntitySubLevelActor, MenuProvider {
    // Menu button ids (see AiControllerMenu#clickMenuButton).
    public static final int BUTTON_ON_OFF = 0;
    public static final int BUTTON_FRONT = 1;
    /** Forgets what its controls do, so it tests them again (as {@code /shipai relearn}). */
    public static final int BUTTON_RELEARN = 2;

    /** However slowly its shaft turns. Any slower and it would hardly get anywhere. */
    private static final double MIN_TOP_SPEED = 0.5;

    /** Controllers loaded on the client, for drawing link lines. */
    public static final Set<AiControllerBlockEntity> CLIENT_CONTROLLERS = Collections.newSetFromMap(new WeakHashMap<>());
    /** Controllers loaded on the server, for {@code /shipai}. */
    static final Set<AiControllerBlockEntity> SERVER_CONTROLLERS = Collections.newSetFromMap(new WeakHashMap<>());

    private final AiVehicle vehicle = new AiVehicle(this);
    private final AiBrain brain = new AiBrain(this, vehicle);

    /** Synced to an open menu. */
    private final ContainerData data = new ContainerData() {
        @Override
        public int get(int index) {
            return switch (index) {
                case 0 -> brain.isOn() ? 1 : 0;
                case 1 -> isOnShip() ? 1 : 0;
                case 2 -> vehicle.controlCount();
                case 3 -> vehicle.locked() ? 1 : 0;
                case 4 -> vehicle.canTurn() ? 1 : 0;
                case 5 -> brain.isOn() && vehicle.noWay() ? 1 : 0;
                case 6 -> isPowered() ? 1 : 0;
                case 7 -> vehicle.canMove() ? 1 : 0;
                case 8 -> vehicle.learning() ? vehicle.learned() : 0;
                case 9 -> vehicle.learnTotal();
                case 10 -> vehicle.frontFlipped() ? 1 : 0;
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

    /** Its graph, as {@link GraphFormat} bytes (world refs kept); empty if it has none. Only the server has it. */
    private byte[] graph = new byte[0];
    /** The execution engine, running {@link #graph}. Only the server's runs. */
    private final GraphRunner runner = new GraphRunner();
    /** {@link #graph} has changed since it was loaded into {@link #runner}. */
    private boolean graphChanged = true;

    public AiControllerBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    /** True if this block sits on a Sable physics object. */
    public boolean isOnShip() {
        return vehicle.isOnShip();
    }

    /** The shaft at its front is turning (and not overstressed). */
    public boolean isPowered() {
        return getSpeed() != 0.0F;
    }

    /** How fast it may drive, in blocks a second: the faster its shaft turns, the faster. */
    double topSpeed() {
        double share = Math.abs(getSpeed()) / AllConfigs.server().kinetics.maxRotationSpeed.get();
        return Math.max(MIN_TOP_SPEED, Pilot.MAX_SPEED * Math.min(1.0, share));
    }

    // ---------------------------------------------------------------- linking

    public List<BlockPos> links() {
        return vehicle.links();
    }

    /** Blocks on this vehicle that can be linked. */
    public List<BlockPos> linkCandidates() {
        return vehicle.linkCandidates();
    }

    public boolean isLinkCandidate(BlockPos pos) {
        return vehicle.isLinkCandidate(pos);
    }

    /** Links or unlinks a control. Returns true if it's linked now; false if unlinked or the controller is full. */
    /** The linked cannons' numbers, by where they are. */
    public java.util.Map<BlockPos, Integer> cannons() {
        return vehicle.cannons();
    }

    public boolean toggleLink(BlockPos pos) {
        return vehicle.toggleLink(pos);
    }

    /** A Linked Typewriter with no keys bound yet, so nothing to link. */
    public boolean isTypewriterWithoutKeys(BlockPos pos) {
        return level != null && Typewriters.isTypewriter(level.getBlockState(pos)) && Typewriters.keys(level, pos).isEmpty();
    }

    // ---------------------------------------------------------------- the graph

    /** Its graph as {@link GraphFormat} bytes, empty if it has none. */
    byte[] graph() {
        return graph.clone();
    }

    /** False, and nothing changed, if these can't be read as a graph. */
    boolean setGraph(byte[] bytes) {
        try {
            GraphFormat.read(bytes);
        } catch (GraphFormatException e) {
            return false;
        }
        graph = bytes.clone();
        graphChanged = true;
        setChanged();
        return true;
    }

    /**
     * The execution engine, with the latest graph loaded. A new graph (saved from the editor, or read from the world or a
     * ship file) starts from its root; whatever the last one was doing is stopped.
     */
    GraphRunner runner() {
        if (graphChanged) {
            graphChanged = false;
            GraphModel model = null;
            if (graph.length > 0) {
                try {
                    model = GraphFormat.read(graph);
                } catch (GraphFormatException e) {
                    // From a mod that's gone, perhaps: it keeps the bytes and holds still.
                    LostInTheSky.LOGGER.warn("AI controller at {} has a graph it can't read: {}", worldPosition, e.getMessage());
                }
            }
            runner.load(model, brain);
        }
        return runner;
    }

    // ---------------------------------------------------------------- the editor's buttons

    void handleButton(ServerPlayer player, int id) {
        if (!isOnShip()) {
            return;
        }
        switch (id) {
            case BUTTON_ON_OFF -> {
                brain.setEnabled(!brain.isOn());
                sendData(); // clients keep players off its controls only while it's on
            }
            case BUTTON_FRONT -> vehicle.flipFront();
            case BUTTON_RELEARN -> {
                vehicle.forgetControls();
                sendData();
            }
            default -> {
                return;
            }
        }
        vehicle.forgetRoute();
        setChanged();
    }

    // ---------------------------------------------------------------- running

    @Override
    public void sable$physicsTick(ServerSubLevel subLevel, RigidBodyHandle handle, double dt) {
        if (handle != null && handle.isValid()) {
            vehicle.setVelocity(handle);
            vehicle.physicsTick(handle, dt);
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (level != null && !level.isClientSide()) {
            brain.tick();
            if (level.getGameTime() % LIVE_TICKS == 0) {
                sendLive();
            }
        }
    }


    /** How many times each node had run at the last update, to see which ran since. */
    private java.util.Map<AiNode, Integer> liveRuns = new java.util.IdentityHashMap<>();

    /** Game ticks between telling the open editor what's running. */
    private static final int LIVE_TICKS = 5;

    /** Tells whoever has the editor open which nodes are running and what the variables are now. */
    private void sendLive() {
        ServerPlayer player = editor();
        if (player == null) {
            return;
        }
        GraphModel running = runner().graph();
        List<LiveGraphPayload.Node> nodes = new java.util.ArrayList<>();
        List<GraphVariable> values = List.of();
        if (running != null) {
            // Running now, or run since the last update: a node done within a tick (Print, Set, a Follow that's already
            // there) is never caught running between ticks. One that hasn't run isn't lit.
            java.util.Map<AiNode, Integer> runs = new java.util.IdentityHashMap<>();
            for (AiNode node : running.nodes()) {
                runs.put(node, node.runs());
                Integer before = liveRuns.get(node);
                if (node.isRunning() || before != null && before != node.runs()) {
                    nodes.add(new LiveGraphPayload.Node(node.type(), node.x(), node.y()));
                }
            }
            liveRuns = runs;
            // A Custom Event is lit while its nodes run (a Call runs them, not the event).
            java.util.Set<String> lit = new java.util.HashSet<>();
            nodes.forEach(node -> lit.add(node.type() + " " + node.x() + " " + node.y()));
            for (AiNode node : running.nodes()) {
                if (node instanceof com.reetro.lostinthesky.ai.graph.nodes.CustomEventNode
                        && running.children(node).stream().anyMatch(child -> lit.contains(child.type() + " " + child.x() + " " + child.y()))) {
                    nodes.add(new LiveGraphPayload.Node(node.type(), node.x(), node.y()));
                }
            }
            // An event node is lit while what's under it runs.
            for (GraphRunner.RunningEvent event : runner().runningEvents()) {
                nodes.add(new LiveGraphPayload.Node(event.node().type(), event.node().x(), event.node().y()));
            }
            values = running.variables();
        }
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                new LiveGraphPayload(getBlockPos(), nodes, values));
    }

    @Override
    public void initialize() {
        super.initialize();
        if (level != null && level.isClientSide()) {
            CLIENT_CONTROLLERS.add(this);
        } else if (level != null) {
            SERVER_CONTROLLERS.add(this);
        }
    }

    @Override
    public void invalidate() {
        super.invalidate();
        if (level != null && !level.isClientSide()) {
            vehicle.releasePin(); // unloaded or broken: never left holding its ship still
        }
        CLIENT_CONTROLLERS.remove(this);
        SERVER_CONTROLLERS.remove(this);
    }

    AiBrain brain() {
        return brain;
    }

    AiVehicle vehicle() {
        return vehicle;
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null && !level.isClientSide()) {
            vehicle.watchBlocks(level); // from the first tick, for losses on loading
            vehicle.holdCannons(level); // before the mounts first look at their redstone, so they don't let go of their cannons
        }
    }

    @Override
    public void destroy() {
        super.destroy();
        if (level != null && !level.isClientSide()) {
            BlockLossWatch.forget(level, vehicle);
            vehicle.allOff();
            vehicle.releaseCannons(); // broken: its cannons are let go
        }
    }

    // ---------------------------------------------------------------- menu

    /**
     * Server: whoever has its screen open, as only one player may at a time. Worked out from the open menus rather than
     * remembered, so it can't stay locked after a crash or a lost connection.
     */
    @Nullable
    ServerPlayer editor() {
        if (level == null || level.getServer() == null) {
            return null;
        }
        for (ServerPlayer player : level.getServer().getPlayerList().getPlayers()) {
            if (player.containerMenu instanceof AiControllerMenu menu && menu.isFor(this) && menu.stillValid(player)) {
                return player;
            }
        }
        return null;
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("block.lost_in_the_sky.ai_controller");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory inventory, Player player) {
        return new AiControllerMenu(containerId, inventory, this, data, false);
    }

    /**
     * Opens its graph editor for a player: from the block, or from far away with an AI Remote ({@code remote}, which
     * keeps it open however far they go). Not if it isn't on a ship, or someone else has it open.
     */
    void openEditor(ServerPlayer player, boolean remote) {
        if (!isOnShip()) {
            player.displayClientMessage(Component.translatable("message.lost_in_the_sky.ai_controller.not_on_ship"), true);
            return;
        }
        ServerPlayer editor = editor();
        if (editor != null && editor != player) {
            player.displayClientMessage(
                    Component.translatable("message.lost_in_the_sky.ai_controller.in_use", editor.getDisplayName()), true);
            return;
        }
        MenuProvider provider = remote
                ? new SimpleMenuProvider((id, inventory, opener) -> new AiControllerMenu(id, inventory, this, data, true),
                getDisplayName())
                : this;
        player.openMenu(provider, buf -> {
            buf.writeBlockPos(getBlockPos());
            buf.writeByteArray(graph());
        });
    }

    // ---------------------------------------------------------------- saving and sync

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        vehicle.write(tag, clientPacket);
        if (clientPacket) {
            tag.putBoolean("ai_on", brain.isOn()); // so the client can keep players off its controls (ControlGuard)
        }
        if (!clientPacket) {
            writeBrain(tag);
            if (spawned) {
                tag.putBoolean("spawned", true); // not in schematics (writeSafe): ships copied from it are players'
            }
        }
    }

    /** On the client: whether it's switched on, from its sync packet. */
    private boolean clientOn;

    /** Switched on, so its linked controls are its own (see {@link ControlGuard}); either side. */
    public boolean aiRunning() {
        return level != null && level.isClientSide() ? clientOn : brain.isOn();
    }

    /** Spawned by {@code /spawnship}: an enemy ship, whose autocannons drop no spent casings. */
    private boolean spawned;

    boolean spawned() {
        return spawned;
    }

    void setSpawned(boolean spawned) {
        this.spawned = spawned;
        setChanged();
    }

    /** What Create's schematics keep when they print it. */
    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        vehicle.write(tag, false);
        writeBrain(tag);
    }

    private void writeBrain(CompoundTag tag) {
        tag.putBoolean("enabled", brain.isOn());
        if (graph.length > 0) {
            tag.putByteArray("graph", graph);
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        vehicle.read(tag, clientPacket);
        if (clientPacket) {
            clientOn = tag.getBoolean("ai_on");
        }
        if (!clientPacket) {
            byte[] saved = tag.getByteArray("graph");
            graph = saved.length <= GraphFormat.MAX_BYTES ? saved : new byte[0];
            graphChanged = true;
            spawned = tag.getBoolean("spawned");
            // Before graphs it had orders, and was on unless it was told Off.
            brain.setEnabled(tag.contains("enabled") ? tag.getBoolean("enabled")
                    : tag.contains("mode") && !tag.getString("mode").equals("OFF"));
        }
    }
}
