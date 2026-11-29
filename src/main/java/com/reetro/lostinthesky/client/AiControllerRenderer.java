package com.reetro.lostinthesky.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.reetro.lostinthesky.ai.AiControllerBlock;
import com.reetro.lostinthesky.ai.AiControllerBlockEntity;
import com.simibubi.create.AllPartialModels;
import com.simibubi.create.content.kinetics.base.KineticBlockEntityRenderer;
import net.createmod.catnip.render.CachedBuffers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;

/** The half shaft turning in the controller's front. */
public class AiControllerRenderer extends KineticBlockEntityRenderer<AiControllerBlockEntity> {
    public AiControllerRenderer(BlockEntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    protected void renderSafe(AiControllerBlockEntity controller, float partialTicks, PoseStack pose, MultiBufferSource buffer,
                              int light, int overlay) {
        Direction front = controller.getBlockState().getValue(AiControllerBlock.HORIZONTAL_FACING);
        renderRotatingBuffer(controller, CachedBuffers.partialFacing(AllPartialModels.SHAFT_HALF, controller.getBlockState(), front),
                pose, buffer.getBuffer(RenderType.solid()), light);
    }
}
