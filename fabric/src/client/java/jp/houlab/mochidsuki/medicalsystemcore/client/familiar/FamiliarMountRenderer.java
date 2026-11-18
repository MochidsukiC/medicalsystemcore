package jp.houlab.mochidsuki.medicalsystemcore.client.familiar;

import com.mojang.blaze3d.vertex.PoseStack;
import jp.houlab.mochidsuki.medicalsystemcore.entity.FamiliarMountEntity;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;

/**
 * 使い魔の乗り物(FamiliarMountEntity)の描画。エンティティの位置に使い魔のモデル(anchor のスケールのまま)を idle クリップで描き、
 * 顔をエンティティの向き(yRot)へ向ける。描画そのものは追従する使い魔(FamiliarRenderer)と共通。
 */
public class FamiliarMountRenderer extends EntityRenderer<FamiliarMountEntity, FamiliarMountRenderer.State> {
    /** 描画に必要な値の抽出先。 */
    public static class State extends EntityRenderState {
        /** 前 tick からの補間済みの yRot(度)。 */
        public float yRot;
    }

    public FamiliarMountRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(FamiliarMountEntity entity, State state, float partialTicks) {
        super.extractRenderState(entity, state, partialTicks);
        state.yRot = entity.getYRot(partialTicks);
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        FamiliarModel model = FamiliarClient.model();
        if (model != null) {
            // idle クリップの経過時間はエンティティの年齢(tick + 補間)から
            float[] pose = FamiliarAnimator.sample(model, model.clip("idle"), state.ageInTicks / 20.0);
            // FamiliarPose は RotY(theta) · R_anchor · S_anchor。顔の向き -yaw が theta + φ0(φ0 = anchor の向く角)になるように
            float theta = -(float) Math.toRadians(state.yRot) - model.anchorFacing();
            Matrix4f[] groups = FamiliarPose.groupMatrices(model, pose, theta);
            FamiliarRenderer.submitGeometry(poseStack, collector, model, groups, state.lightCoords);
        }
        super.submit(state, poseStack, collector, camera);
    }
}
