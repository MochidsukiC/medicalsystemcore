package jp.houlab.mochidsuki.medicalsystemcore.client.familiar;

import jp.houlab.mochidsuki.medicalsystemcore.capability.ModAttachments;
import jp.houlab.mochidsuki.medicalsystemcore.entity.FamiliarMountEntity;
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
    private static final FamiliarMotion MOTION = new FamiliarMotion();
    private static @Nullable FamiliarModel model;

    private FamiliarClient() {
    }

    /** リソース再読み込みの結果を設定する(読み込みに失敗したら null: 描画しない)。 */
    static void setModel(@Nullable FamiliarModel newModel) {
        model = newModel;
        ANIMATOR.clear();
        MOTION.clear();
    }

    static @Nullable FamiliarModel model() {
        return model;
    }

    /** 切断・JOIN・レベル切り替えで呼ぶ。アニメーション状態と吹き出しを捨てる。 */
    public static void clear() {
        ANIMATOR.clear();
        MOTION.clear();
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

    /**
     * 使い魔の時計の tick 数。クライアントの level が tick した回数(Minecraft#tick で、level があり一時停止中でない時)。
     * level の gameTime はサーバーの時刻同期(約 1 秒ごと)で戻ったり飛んだりするので、アニメーションと位置の時計には使わない。
     */
    private static long clockTicks;

    /**
     * START_CLIENT_TICK で呼ぶ。tick の始めで進めるのは、tick の途中(右クリックの処理など)で呼ばれた時も、
     * partialTick が新しい tick 基準に戻った値と組み合わさって時刻が戻らないようにするため(END で進めると、tick の途中は
     * 古い tick 数 + 新しい partialTick になり、直前の描画フレームより時刻が戻る)。
     */
    public static void onStartTick(Minecraft mc) {
        if (mc.level != null && !mc.isPaused()) {
            clockTicks++;
        }
    }

    /** 今の時刻(秒)。(使い魔の時計の tick 数 + partialTick) / 20。単調に増える。 */
    static double nowSeconds(float partialTick) {
        return (clockTicks + (double) partialTick) / 20.0;
    }

    /** level にいないプレイヤーのアニメーション状態を捨てる。 */
    static void retainPlayersOf(ClientLevel level) {
        Set<UUID> uuids = new HashSet<>();
        for (Player player : level.players()) {
            uuids.add(player.getUUID());
        }
        ANIMATOR.retainOnly(uuids);
        MOTION.retainOnly(uuids);
    }

    /**
     * 使い魔の配置。origin は使い魔のワールド位置(FamiliarMotion)。groups は origin を原点とした各 group の行列
     * ({@code RotY(theta) · R_anchor · S_anchor · group を親から順に T·R·S})。描画・明るさ・吹き出し・右クリック判定は、すべてこの origin を使う。
     */
    public record Placement(FamiliarModel model, Vec3 origin, Matrix4f[] groups) {
        /** root(Fairy group)の原点のワールド座標。 */
        public Vec3 rootWorld() {
            Vector3f root = rootOffset();
            return origin.add(root.x(), root.y(), root.z());
        }

        /** root の原点の origin 基準のオフセット。 */
        public Vector3f rootOffset() {
            return groups[0].transformPosition(new Vector3f());
        }

        /** root group の体(頂点の範囲)の中心のワールド座標。右クリックの当たり判定の中心。 */
        public Vec3 rootBodyCenterWorld() {
            Vector3f center = groups[0].transformPosition(new Vector3f(model.rootBodyCenter()));
            return origin.add(center.x(), center.y(), center.z());
        }
    }

    /**
     * そのプレイヤーの使い魔の現在の配置。描画しない(モデル無し・出ていない・leave 終了後・使い魔の乗り物に乗っている)なら null。
     * アニメーション状態はここで進める(同じ時刻で何度呼んでも同じ結果)。
     */
    static @Nullable Placement place(Minecraft mc, Player player, float partialTick) {
        FamiliarModel current = model;
        if (current == null || mc.level == null) {
            return null;
        }
        // 使い魔の乗り物に乗っている間は、追従の使い魔を描かない・当たり判定もしない(乗り物のレンダラーが使い魔を描く)。
        // 位置の状態は乗り物に合わせ続け、降りたらその場から追従に戻る。乗り物のレンダラーは視錐台の外では呼ばれないので、ここ(毎フレーム全プレイヤーで呼ばれる)で合わせる
        if (player.getVehicle() instanceof FamiliarMountEntity mount) {
            float mountYaw = Mth.rotLerp(partialTick, mount.yRotO, mount.getYRot());
            MOTION.pin(player.getUUID(), mount.getPosition(partialTick),
                    -(float) Math.toRadians(mountYaw) - current.anchorFacing(), nowSeconds(partialTick));
            return null;
        }
        // ヒント表示中(自分の吹き出しが出ている)だけ guide 位置へ。他プレイヤーのヒント状態は同期されないので、他人の使い魔は常に追従モード
        boolean hinting = player == mc.player && FamiliarBubble.isShowing();
        double now = nowSeconds(partialTick);
        FamiliarAnimator.Result result = ANIMATOR.poseFor(current, player.getUUID(), presentState(player), hinting, now);
        if (result == null) {
            return null;
        }
        Vec3 ownerPos = player.getPosition(partialTick);
        Vec3 ownerEye = player.getEyePosition(partialTick);
        // 体の yaw(補間済み。ピッチは使わない)。guide 位置と追従の定位置はこれを基準にする
        float bodyYaw = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot);
        FamiliarMotion.Frame frame = MOTION.update(current, player.getUUID(), ownerPos, ownerEye, bodyYaw, hinting, result.phase(), now);
        return new Placement(current, frame.pos(), FamiliarPose.groupMatrices(current, result.pose(), frame.theta()));
    }
}
