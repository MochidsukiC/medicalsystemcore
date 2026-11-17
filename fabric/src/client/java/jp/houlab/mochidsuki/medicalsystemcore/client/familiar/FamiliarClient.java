package jp.houlab.mochidsuki.medicalsystemcore.client.familiar;

import jp.houlab.mochidsuki.medicalsystemcore.capability.ModAttachments;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * 使い魔のクライアント側の状態(モデル・持ち主ごとのアニメーション)と、姿勢の計算。
 * 描画(FamiliarRenderer)と右クリック判定(FamiliarInteraction)は、同じ {@link #place} の結果を使う。
 */
public final class FamiliarClient {
    private static final FamiliarAnimator ANIMATOR = new FamiliarAnimator();
    private static @Nullable FamiliarModel model;

    private FamiliarClient() {
    }

    /** リソース再読み込みの結果を設定する(読み込みに失敗したら null: 描画しない)。 */
    static void setModel(@Nullable FamiliarModel newModel) {
        model = newModel;
        ANIMATOR.clear();
    }

    static @Nullable FamiliarModel model() {
        return model;
    }

    /** 切断・JOIN・レベル切り替えで呼ぶ。アニメーション状態と吹き出しを捨てる。 */
    public static void clear() {
        ANIMATOR.clear();
        FamiliarBubble.clear();
    }

    /**
     * FAMILIAR_PRESENT の同期値。null = まだ同期されていない(未知。描画しない)、false = 出ていない、true = 出ている。
     */
    static @Nullable Boolean presentState(Player player) {
        return player.getAttached(ModAttachments.FAMILIAR_PRESENT);
    }

    /** そのプレイヤーの使い魔が出ているか(FAMILIAR_PRESENT。サーバーから同期された値。未設定は false)。 */
    public static boolean isPresent(Player player) {
        return player.getAttachedOrElse(ModAttachments.FAMILIAR_PRESENT, false);
    }

    /** 今の時刻(秒)。(gameTime + partialTick) / 20。 */
    static double nowSeconds(ClientLevel level, float partialTick) {
        return (level.getGameTime() + (double) partialTick) / 20.0;
    }

    /** level にいないプレイヤーのアニメーション状態を捨てる。 */
    static void retainPlayersOf(ClientLevel level) {
        Set<UUID> uuids = new HashSet<>();
        for (Player player : level.players()) {
            uuids.add(player.getUUID());
        }
        ANIMATOR.retainOnly(uuids);
    }

    /**
     * 使い魔の配置。groups は持ち主の補間位置(ownerPos)を原点とした各 group の行列
     * ({@code RotY(-yaw) · anchor · group を親から順に T·R·S}。yaw は持ち主の体の yaw)。
     */
    public record Placement(FamiliarModel model, Vec3 ownerPos, Matrix4f[] groups) {
        /** root(Fairy group)の原点のワールド座標。 */
        public Vec3 rootWorld() {
            Vector3f root = groups[0].transformPosition(new Vector3f());
            return ownerPos.add(root.x(), root.y(), root.z());
        }

        /** root の持ち主基準のオフセット。 */
        public Vector3f rootOffset() {
            return groups[0].transformPosition(new Vector3f());
        }
    }

    /**
     * そのプレイヤーの使い魔の現在の配置。描画しない(モデル無し・出ていない・leave 終了後)なら null。
     * アニメーション状態はここで進める(同じ時刻で何度呼んでも同じ結果)。
     */
    static @Nullable Placement place(Minecraft mc, Player player, float partialTick) {
        FamiliarModel current = model;
        if (current == null || mc.level == null) {
            return null;
        }
        float[] pose = ANIMATOR.poseFor(current, player.getUUID(), presentState(player), nowSeconds(mc.level, partialTick));
        if (pose == null) {
            return null;
        }
        Vec3 ownerPos = player.getPosition(partialTick);
        // 体の yaw(補間済み。ピッチは使わない)。頭の向きに付くと視線を向けた分だけ使い魔も回って照準が合わない。
        // 体の向きは静止中は頭の旋回に追従しないので、使い魔を見て右クリックできる
        float yaw = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot);
        return new Placement(current, ownerPos, FamiliarPose.groupMatrices(current, pose, yaw));
    }
}
