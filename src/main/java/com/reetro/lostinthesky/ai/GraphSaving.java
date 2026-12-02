package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.network.SaveGraphPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Server: takes the graph a player's editor was closed with. Only from whoever has that controller's editor open, or, if
 * the server closed it first (they walked off), from someone still near it while nobody else is editing.
 */
final class GraphSaving {
    private GraphSaving() {
    }

    static void handle(SaveGraphPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        if (!level.isLoaded(payload.controller())
                || !(level.getBlockEntity(payload.controller()) instanceof AiControllerBlockEntity controller)) {
            return;
        }
        boolean editing = player.containerMenu instanceof AiControllerMenu menu && menu.isFor(controller);
        ServerPlayer editor = controller.editor();
        boolean allowed = editing || editor == null && player.isAlive() && !player.isSpectator() && player.mayBuild()
                && AiControllerMenu.inReach(player, payload.controller(), AiControllerMenu.SAVE_REACH);
        if (!allowed) {
            LostInTheSky.LOGGER.debug("{} may not save the graph of the AI controller at {}", player.getName().getString(),
                    payload.controller());
            return;
        }
        if (!controller.setGraph(payload.graph())) {
            LostInTheSky.LOGGER.warn("{} sent a graph that can't be read for the AI controller at {}",
                    player.getName().getString(), payload.controller());
        }
    }
}
