package com.reetro.lostinthesky.ai;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

/**
 * The AI Remote: right-click an AI Controller with it to link it ({@link AiControllerBlock#useItemOn}), then right-click
 * anywhere to open that controller's graph editor, however far away, as long as it's loaded and in the same dimension.
 * The link is the controller's position (in its ship's plot, which doesn't change as the ship moves) and dimension.
 */
public class AiRemoteItem extends Item {
    public AiRemoteItem(Properties properties) {
        super(properties);
    }

    /** Links it to the controller at that position. */
    static void link(ItemStack stack, Level level, net.minecraft.core.BlockPos controller) {
        stack.set(AiBlocks.REMOTE_LINK.get(), GlobalPos.of(level.dimension(), controller.immutable()));
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide()) {
            return InteractionResultHolder.success(stack);
        }
        GlobalPos link = stack.get(AiBlocks.REMOTE_LINK.get());
        if (link == null) {
            player.displayClientMessage(Component.translatable("message.lost_in_the_sky.ai_remote.not_linked"), true);
            return InteractionResultHolder.fail(stack);
        }
        if (link.dimension() != level.dimension() || !(level instanceof ServerLevel server) || !server.isLoaded(link.pos())
                || !(server.getBlockEntity(link.pos()) instanceof AiControllerBlockEntity controller)) {
            player.displayClientMessage(Component.translatable("message.lost_in_the_sky.ai_remote.unreachable"), true);
            return InteractionResultHolder.fail(stack);
        }
        controller.openEditor((ServerPlayer) player, true);
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        GlobalPos link = stack.get(AiBlocks.REMOTE_LINK.get());
        tooltip.add(Component.translatable(link == null ? "item.lost_in_the_sky.ai_remote.unlinked"
                : "item.lost_in_the_sky.ai_remote.linked").withStyle(ChatFormatting.GRAY));
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return stack.has(AiBlocks.REMOTE_LINK.get());
    }
}
