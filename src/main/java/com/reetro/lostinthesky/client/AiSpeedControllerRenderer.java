package com.reetro.lostinthesky.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.reetro.lostinthesky.ai.AiSpeedControllerBlockEntity;
import com.simibubi.create.AllPartialModels;
import com.simibubi.create.content.kinetics.base.IRotate;
import com.simibubi.create.content.kinetics.base.KineticBlockEntityRenderer;
import net.createmod.catnip.animation.AnimationTickHolder;
import net.createmod.catnip.render.CachedBuffers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;

/** A half shaft at each end, each turning at its own speed. */
public class AiSpeedControllerRenderer extends KineticBlockEntityRenderer<AiSpeedControllerBlockEntity> {
    public AiSpeedControllerRenderer(BlockEntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    protected void renderSafe(AiSpeedControllerBlockEntity controller, float partialTicks, PoseStack pose, MultiBufferSource buffer,
                              int light, int overlay) {
        Direction.Axis axis = ((IRotate) controller.getBlockState().getBlock()).getRotationAxis(controller.getBlockState());
        float time = AnimationTickHolder.getRenderTime(controller.getLevel());
        for (Direction.AxisDirection end : Direction.AxisDirection.values()) {
            Direction face = Direction.fromAxisAndDirection(axis, end);
            float degrees = time * controller.getSpeed() * 3.0F / 10.0F % 360.0F * controller.getRotationSpeedModifier(face)
                    + getRotationOffsetForPosition(controller, controller.getBlockPos(), axis);
            kineticRotationTransform(CachedBuffers.partialFacing(AllPartialModels.SHAFT_HALF, controller.getBlockState(), face),
                    controller, axis, (float) Math.toRadians(degrees), light).renderInto(pose, buffer.getBuffer(RenderType.solid()));
        }
    }
}
