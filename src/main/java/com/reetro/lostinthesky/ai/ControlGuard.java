package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.LostInTheSky;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import org.jetbrains.annotations.Nullable;

/**
 * While an AI controller is switched on, the controls linked to it are its own: players can't use them (pull a linked
 * lever, sit at a linked typewriter or press its keys), or the two fight over the vehicle. The wrench still works on
 * them, for linking and unlinking. Switched off, they're the players' again. Both sides check, so nothing happens on
 * the client either; the client knows which controllers are on from their sync packet.
 */
@EventBusSubscriber(modid = LostInTheSky.MODID)
public final class ControlGuard {
    /** How far from a control (chunks) its controller is looked for; both sit in the same ship plot. */
    private static final int SEARCH_CHUNKS = 4;

    private ControlGuard() {
    }

    /** The switched-on controller that has the block at {@code pos} linked, or null. */
    @Nullable
    public static AiControllerBlockEntity owner(@Nullable Level level, BlockPos pos) {
        if (level == null) {
            return null;
        }
        int cx = SectionPos.blockToSectionCoord(pos.getX());
        int cz = SectionPos.blockToSectionCoord(pos.getZ());
        for (int x = cx - SEARCH_CHUNKS; x <= cx + SEARCH_CHUNKS; x++) {
            for (int z = cz - SEARCH_CHUNKS; z <= cz + SEARCH_CHUNKS; z++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) {
                    continue;
                }
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    if (be instanceof AiControllerBlockEntity controller && controller.aiRunning()
                            && controller.links().contains(pos)) {
                        return controller;
                    }
                }
            }
        }
        return null;
    }

    public static boolean guarded(@Nullable Level level, BlockPos pos) {
        return owner(level, pos) != null;
    }

    /** After linking (HIGHEST), which takes wrench clicks first. */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        Player player = event.getEntity();
        if (event.isCanceled() || AiBlocks.isWrench(event.getItemStack())) {
            return;
        }
        if (!guarded(event.getLevel(), event.getPos())) {
            return;
        }
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.FAIL);
        if (!event.getLevel().isClientSide() && event.getHand() == InteractionHand.MAIN_HAND) {
            player.displayClientMessage(Component.translatable("message.lost_in_the_sky.ai_controller.control_in_use"), true);
        }
    }
}
