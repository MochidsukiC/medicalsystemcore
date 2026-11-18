package jp.houlab.mochidsuki.medicalsystemcore.client.familiar;

import org.joml.Matrix4f;

/** 使い魔の各 group の行列の計算。 */
final class FamiliarPose {
    private FamiliarPose() {
    }

    /**
     * 各 group の行列(使い魔のワールド位置を原点とする空間)。
     * {@code RotY(theta) · R_anchor · S_anchor · root の T·R·S · ... · 親から順にたどった T·R·S}。
     *
     * @param pose group ごとの TRS(group × 10 個の float)
     * @param thetaRadians 使い魔のモデルの yaw(ラジアン。Y 軸まわり、JOML の rotateY の向き)
     */
    static Matrix4f[] groupMatrices(FamiliarModel model, float[] pose, float thetaRadians) {
        Matrix4f base = new Matrix4f().rotateY(thetaRadians).mul(model.anchorRotationScale());
        Matrix4f[] matrices = new Matrix4f[model.groupCount()];
        for (int g = 0; g < matrices.length; g++) {
            int o = g * FamiliarModel.TRS_SIZE;
            Matrix4f parent = model.parentOf(g) < 0 ? base : matrices[model.parentOf(g)];
            matrices[g] = new Matrix4f(parent).mul(new Matrix4f().translationRotateScale(
                    pose[o], pose[o + 1], pose[o + 2],
                    pose[o + 3], pose[o + 4], pose[o + 5], pose[o + 6],
                    pose[o + 7], pose[o + 8], pose[o + 9]));
        }
        return matrices;
    }
}
