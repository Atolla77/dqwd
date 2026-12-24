package com.pvpbot.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.pvpbot.BotEntity;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;

public class BotRenderer extends HumanoidMobRenderer<BotEntity, HumanoidModel<BotEntity>> {
    public BotRenderer(EntityRendererProvider.Context context) {
        super(context, new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER)), 0.5F);
        this.addLayer(new HumanoidArmorLayer<>(this,
                new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)),
                context.getModelManager()));
    }

    @Override
    public void render(BotEntity entity, float entityYaw, float partialTicks, PoseStack poseStack,
                       MultiBufferSource buffer, int packedLight) {
        // Raise the left arm when the bot is blocking with its shield.
        boolean blocking = entity.isUsingItem() && entity.getUsedItemHand() == InteractionHand.OFF_HAND;
        this.getModel().leftArmPose = blocking ? HumanoidModel.ArmPose.BLOCK : HumanoidModel.ArmPose.EMPTY;
        // Aim the bow like a skeleton does.
        boolean aiming = entity.isAggressive() && entity.getMainHandItem().is(Items.BOW);
        boolean crossbow = entity.getMainHandItem().is(Items.CROSSBOW);
        this.getModel().rightArmPose = aiming ? HumanoidModel.ArmPose.BOW_AND_ARROW
                : (crossbow ? HumanoidModel.ArmPose.CROSSBOW_HOLD : HumanoidModel.ArmPose.EMPTY);
        if (entity.isFallFlying()) {
            // Lie flat in the direction of flight like a gliding player (rotation around the body's own X axis).
            float yaw = Mth.rotLerp(partialTicks, entity.yBodyRotO, entity.yBodyRot);
            float ticks = entity.getFallFlyingTicks() + partialTicks;
            float amount = Mth.clamp(ticks * ticks / 100.0F, 0.0F, 1.0F);
            float facing = 180.0F - yaw;
            poseStack.pushPose();
            poseStack.mulPose(Axis.YP.rotationDegrees(facing));
            poseStack.mulPose(Axis.XP.rotationDegrees(amount * (-90.0F - entity.getXRot())));
            poseStack.mulPose(Axis.YP.rotationDegrees(-facing));
            super.render(entity, entityYaw, partialTicks, poseStack, buffer, packedLight);
            poseStack.popPose();
            return;
        }
        super.render(entity, entityYaw, partialTicks, poseStack, buffer, packedLight);
    }

    @Override
    public ResourceLocation getTextureLocation(BotEntity entity) {
        return BotSkins.resolve(entity.getSkinName());
    }
}
