package com.reetro.lostinthesky.ship;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.client.ShipBrainLinkClient;
import com.reetro.lostinthesky.network.BrainLinkModePayload;
import dev.ryanhcode.sable.Sable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Linking thrusters with a wrench: right-click a brain to start or stop, crouch + right-click a highlighted block to
 * link or unlink it.
 *
 * <p>The click packet reaches the server even if the client cancels the click, so the server has to cancel it itself:
 * crouch + wrench is Create's dismantle. HIGHEST because Create's own wrench handler runs at HIGH.
 */
@EventBusSubscriber(modid = LostInTheSky.MODID)
public final class ShipBrainLinking {
    private static final double LINK_REACH_SQR = 10.0 * 10.0;
    /** Server: the brain each player is linking to. */
    private static final Map<UUID, BlockPos> SESSIONS = new HashMap<>();

    private ShipBrainLinking() {
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        Player player = event.getEntity();
        if (event.getHand() != InteractionHand.MAIN_HAND || !ShipBrains.isWrench(event.getItemStack())
                || player.isSpectator() || !player.mayBuild()) {
            return;
        }
        BlockPos pos = event.getPos();
        boolean handled;
        if (event.getLevel().getBlockEntity(pos) instanceof ShipBrainBlockEntity brain) {
            handled = true;
            if (player instanceof ServerPlayer serverPlayer) {
                toggleSession(serverPlayer, brain);
            }
        } else if (!player.isSecondaryUseActive()) {
            return;
        } else if (player instanceof ServerPlayer serverPlayer) {
            handled = toggleLink(serverPlayer, pos);
        } else {
            handled = event.getLevel().isClientSide() && ShipBrainLinkClient.isLinkable(pos);
        }
        if (handled) {
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
        }
    }

    private static void toggleSession(ServerPlayer player, ShipBrainBlockEntity brain) {
        if (brain.getBlockPos().equals(SESSIONS.get(player.getUUID()))) {
            stop(player);
        } else if (!brain.isOnShip()) {
            player.displayClientMessage(Component.translatable("message.lost_in_the_sky.ship_brain.not_on_ship"), true);
        } else {
            BlockPos pos = brain.getBlockPos().immutable();
            SESSIONS.put(player.getUUID(), pos);
            PacketDistributor.sendToPlayer(player, new BrainLinkModePayload(true, pos, brain.linkCandidates()));
        }
    }

    private static boolean toggleLink(ServerPlayer player, BlockPos target) {
        BlockPos brainPos = SESSIONS.get(player.getUUID());
        if (brainPos == null || !(player.level().getBlockEntity(brainPos) instanceof ShipBrainBlockEntity brain)) {
            return false;
        }
        boolean wasLinked = brain.links().contains(target);
        if (!wasLinked && !brain.isLinkCandidate(target)) {
            return false;
        }
        // From here the click is ours, even if refused: it must not fall through to dismantling the block.
        if (Sable.HELPER.distanceSquaredWithSubLevels(player.level(), player.getEyePosition(), Vec3.atCenterOf(target)) <= LINK_REACH_SQR) {
            boolean linked = brain.toggleLink(target);
            player.displayClientMessage(Component.translatable("message.lost_in_the_sky.ship_brain."
                    + (linked ? "linked" : wasLinked ? "unlinked" : "full"), brain.links().size()), true);
        }
        return true;
    }

    private static void stop(ServerPlayer player) {
        BlockPos brain = SESSIONS.remove(player.getUUID());
        if (brain != null) {
            PacketDistributor.sendToPlayer(player, new BrainLinkModePayload(false, brain, List.of()));
        }
    }

    /** Stops when the wrench is put away or the brain is gone. */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            BlockPos brain = SESSIONS.get(player.getUUID());
            if (brain != null && (!ShipBrains.isWrench(player.getMainHandItem())
                    || !(player.level().getBlockEntity(brain) instanceof ShipBrainBlockEntity))) {
                stop(player);
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        SESSIONS.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        SESSIONS.clear();
    }
}
