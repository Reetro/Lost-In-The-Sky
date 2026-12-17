package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.client.AiLinkClient;
import com.reetro.lostinthesky.network.AiLinkModePayload;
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
 * Linking controls with a wrench: right-click a controller to start or stop, crouch + right-click a highlighted block to
 * link or unlink it.
 *
 * <p>The click packet reaches the server even if the client cancels the click, so the server has to cancel it itself:
 * crouch + wrench is Create's dismantle. HIGHEST because Create's own wrench handler runs at HIGH.
 */
@EventBusSubscriber(modid = LostInTheSky.MODID)
public final class AiLinking {
    private static final double LINK_REACH_SQR = 10.0 * 10.0;
    /** Server: the controller each player is linking to. */
    private static final Map<UUID, BlockPos> SESSIONS = new HashMap<>();

    private AiLinking() {
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        Player player = event.getEntity();
        if (event.getHand() != InteractionHand.MAIN_HAND || !AiBlocks.isWrench(event.getItemStack())
                || player.isSpectator() || !player.mayBuild()) {
            return;
        }
        BlockPos pos = event.getPos();
        boolean handled;
        if (event.getLevel().getBlockEntity(pos) instanceof AiControllerBlockEntity controller) {
            handled = true;
            if (player instanceof ServerPlayer serverPlayer) {
                toggleSession(serverPlayer, controller);
            }
        } else if (!player.isSecondaryUseActive()) {
            return;
        } else if (player instanceof ServerPlayer serverPlayer) {
            handled = toggleLink(serverPlayer, pos);
        } else {
            handled = event.getLevel().isClientSide() && AiLinkClient.isLinkable(pos);
        }
        if (handled) {
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
        }
    }

    private static void toggleSession(ServerPlayer player, AiControllerBlockEntity controller) {
        if (controller.getBlockPos().equals(SESSIONS.get(player.getUUID()))) {
            stop(player);
        } else if (!controller.isOnShip()) {
            player.displayClientMessage(Component.translatable("message.lost_in_the_sky.ai_controller.not_on_ship"), true);
        } else {
            BlockPos pos = controller.getBlockPos().immutable();
            SESSIONS.put(player.getUUID(), pos);
            PacketDistributor.sendToPlayer(player, new AiLinkModePayload(true, pos, controller.linkCandidates()));
        }
    }

    private static boolean toggleLink(ServerPlayer player, BlockPos target) {
        BlockPos brainPos = SESSIONS.get(player.getUUID());
        if (brainPos == null || !(player.level().getBlockEntity(brainPos) instanceof AiControllerBlockEntity controller)) {
            return false;
        }
        boolean wasLinked = controller.links().contains(target);
        if (!wasLinked && !controller.isLinkCandidate(target)) {
            return false;
        }
        // From here the click is ours, even if refused: it must not fall through to dismantling the block.
        if (Sable.HELPER.distanceSquaredWithSubLevels(player.level(), player.getEyePosition(), Vec3.atCenterOf(target)) <= LINK_REACH_SQR) {
            Integer cannonBefore = controller.cannons().get(target);
            boolean linked = controller.toggleLink(target);
            Integer cannon = linked ? controller.cannons().get(target) : cannonBefore;
            if (cannon != null && (linked || wasLinked)) {
                // A cannon: its number is what Fire nodes use.
                // Linked to a mount with nothing on it, firing does nothing: say so straight away.
                boolean empty = linked && !CannonFiring.hasCannon(player.level(), target);
                player.displayClientMessage(Component.translatable("message.lost_in_the_sky.ai_controller."
                        + (empty ? "linked_cannon_empty" : linked ? "linked_cannon" : "unlinked_cannon"), cannon), true);
            } else if (!linked && !wasLinked && controller.isTypewriterWithoutKeys(target)) {
                player.displayClientMessage(Component.translatable(
                        "message.lost_in_the_sky.ai_controller.typewriter_no_keys"), true);
            } else {
                player.displayClientMessage(Component.translatable("message.lost_in_the_sky.ai_controller."
                        + (linked ? "linked" : wasLinked ? "unlinked" : "full"), controller.links().size()), true);
            }
        }
        return true;
    }

    private static void stop(ServerPlayer player) {
        BlockPos controller = SESSIONS.remove(player.getUUID());
        if (controller != null) {
            PacketDistributor.sendToPlayer(player, new AiLinkModePayload(false, controller, List.of()));
        }
    }

    /** Stops when the wrench is put away or the controller is gone. */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            BlockPos controller = SESSIONS.get(player.getUUID());
            if (controller != null && (!AiBlocks.isWrench(player.getMainHandItem())
                    || !(player.level().getBlockEntity(controller) instanceof AiControllerBlockEntity))) {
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
