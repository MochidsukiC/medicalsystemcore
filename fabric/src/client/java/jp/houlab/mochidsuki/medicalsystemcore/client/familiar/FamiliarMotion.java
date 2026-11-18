package jp.houlab.mochidsuki.medicalsystemcore.client.familiar;

import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 持ち主ごとの使い魔のワールド位置と yaw。描画は {@code T(pos) · RotY(theta) · R_anchor · S_anchor · group}。
 *
 * <ul>
 *   <li>ヒント表示中: guide 位置(持ち主の体の yaw 基準の右前・頭上。anchor の平行移動)へ寄せ、持ち主の方を向く(anchor の向き)。</li>
 *   <li>追従モード(ヒント表示中でない): 独自の位置を持ち、持ち主がその場で振り向いても動かない(振り向けば照準を合わせられる)。
 *       ヒントが終わった直後と appear の後は、右後ろ・頭上の定位置へ戻る。その後は、水平距離が離れすぎたら今の方位のまま近づき
 *       (歩くと後ろに付いてくる)、近すぎたら離れる。高さは常に持ち主の頭上へ寄せる。顔は持ち主の目の方へ向ける。</li>
 *   <li>appear 中は guide 位置に固定(appear のアニメーションは guide 位置基準で作られている)。leave 中はその場で凍結。</li>
 * </ul>
 * 時刻は秒で受け取り、同じ時刻で何度呼んでも同じ結果(描画と右クリック判定が別々に呼ぶため)。時刻が戻った・飛んだ・
 * 持ち主から離れすぎた時はスナップする。描画スレッド(クライアントスレッド)からだけ触る。
 */
final class FamiliarMotion {
    /** 追従モードの定位置(持ち主の体の yaw 0 の向き、足元基準。+X が左、+Z が前): 右後ろ・頭上。 */
    private static final Vector3f REST_OFFSET = new Vector3f(-0.45f, 1.9f, -1.0f);
    private static final double FOLLOW_HEIGHT = 1.9;
    /** 定位置へ戻ったとみなす距離。 */
    private static final double RETURN_REACHED = 0.15;
    /** 水平距離がこれを超えたら近づき始め、LEASH_STOP 以下で止まる。 */
    private static final double LEASH_START = 2.2;
    private static final double LEASH_STOP = 1.3;
    /** 近づく時の目標の水平距離。 */
    private static final double LEASH_TARGET = 1.2;
    /** 水平距離がこれ未満なら重なりを避けて OVERLAP_TARGET まで離れる。 */
    private static final double OVERLAP_MIN = 0.5;
    private static final double OVERLAP_TARGET = 0.8;
    /** 持ち主からこれ以上離れたらスナップする(テレポート等)。 */
    private static final double SNAP_DISTANCE = 12.0;
    /** 前回からこれ以上時間が飛んだらスナップする(秒)。 */
    private static final double MAX_STEP_SECONDS = 1.0;

    private static final double GUIDE_K_POS = 8.0;
    private static final double GUIDE_K_YAW = 10.0;
    private static final double FOLLOW_K_POS = 3.0;
    private static final double FOLLOW_K_YAW = 6.0;

    /** 位置と yaw。 */
    record Frame(Vec3 pos, float theta) {
    }

    private static final class State {
        Vec3 pos;
        float theta;
        double lastTime;
        boolean returning;
        boolean leashMoving;
        boolean wasHinting;
        FamiliarAnimator.Phase lastPhase;
    }

    private final Map<UUID, State> states = new HashMap<>();

    void clear() {
        states.clear();
    }

    void retainOnly(Set<UUID> present) {
        Iterator<UUID> it = states.keySet().iterator();
        while (it.hasNext()) {
            if (!present.contains(it.next())) {
                it.remove();
            }
        }
    }

    /**
     * その持ち主の使い魔の現在の位置と yaw。
     *
     * @param ownerPos 持ち主の補間済みの足元
     * @param ownerEye 持ち主の補間済みの目の位置
     * @param bodyYawDegrees 持ち主の補間済みの体の yaw(度)
     */
    Frame update(FamiliarModel model, UUID owner, Vec3 ownerPos, Vec3 ownerEye, float bodyYawDegrees,
                 boolean hinting, FamiliarAnimator.Phase phase, double now) {
        float bodyYaw = (float) Math.toRadians(bodyYawDegrees);
        Vec3 guidePos = add(ownerPos, offset(model.anchorTranslation(), bodyYaw));
        float guideTheta = -bodyYaw;

        State state = states.get(owner);
        if (state != null && now == state.lastTime) {
            return new Frame(state.pos, state.theta);
        }
        boolean snap = state == null
                || now < state.lastTime
                || now - state.lastTime > MAX_STEP_SECONDS
                || state.pos.distanceTo(ownerPos) > SNAP_DISTANCE;
        if (state == null) {
            state = new State();
            states.put(owner, state);
        }
        double dt = snap ? 0.0 : now - state.lastTime;
        state.lastTime = now;

        // appear が終わった時、ヒント表示中でなければ定位置へ戻る。ヒント表示中から外れた時も同様
        if (state.lastPhase == FamiliarAnimator.Phase.APPEAR && phase != FamiliarAnimator.Phase.APPEAR && !hinting) {
            state.returning = true;
        }
        if (state.wasHinting && !hinting) {
            state.returning = true;
        }
        state.lastPhase = phase;
        state.wasHinting = hinting;

        if (snap) {
            if (hinting || phase == FamiliarAnimator.Phase.APPEAR) {
                state.pos = guidePos;
                state.theta = guideTheta;
            } else {
                state.pos = add(ownerPos, offset(REST_OFFSET, bodyYaw));
                state.theta = faceTheta(model, state.pos, ownerEye, state.theta);
                state.returning = false;
                state.leashMoving = false;
            }
            return new Frame(state.pos, state.theta);
        }

        switch (phase) {
            case APPEAR -> {
                state.pos = guidePos;
                state.theta = guideTheta;
            }
            case LEAVE -> {
                // その場で凍結
            }
            case LOOP -> {
                if (hinting) {
                    state.returning = false;
                    state.leashMoving = false;
                    state.pos = approach(state.pos, guidePos, GUIDE_K_POS, dt);
                    state.theta = approachAngle(state.theta, guideTheta, GUIDE_K_YAW, dt);
                } else {
                    Vec3 target = followTarget(state, ownerPos, bodyYaw);
                    state.pos = approach(state.pos, target, FOLLOW_K_POS, dt);
                    state.theta = approachAngle(state.theta, faceTheta(model, state.pos, ownerEye, state.theta), FOLLOW_K_YAW, dt);
                }
            }
        }
        return new Frame(state.pos, state.theta);
    }

    /**
     * 持ち主が使い魔の乗り物に乗っている間、状態の位置・yaw を乗り物に合わせ続ける。毎フレーム呼ぶこと。
     * 時刻・フェーズ・モードも更新するので、降りた時は「時刻が飛んだ」とも「ヒント/appear から戻る」とも見なされず、
     * その場から追従モードへ戻る(瞬間移動しない)。
     */
    void pin(UUID owner, Vec3 pos, float theta, double now) {
        State state = states.computeIfAbsent(owner, key -> new State());
        state.pos = pos;
        state.theta = theta;
        state.lastTime = now;
        state.returning = false;
        state.leashMoving = false;
        state.wasHinting = false;
        state.lastPhase = FamiliarAnimator.Phase.LOOP;
    }

    /** 追従モードの目標位置。 */
    private static Vec3 followTarget(State state, Vec3 ownerPos, float bodyYaw) {
        if (state.returning) {
            Vec3 rest = add(ownerPos, offset(REST_OFFSET, bodyYaw));
            if (state.pos.distanceTo(rest) < RETURN_REACHED) {
                state.returning = false;
            } else {
                return rest;
            }
        }
        double hx = state.pos.x - ownerPos.x;
        double hz = state.pos.z - ownerPos.z;
        double d = Math.sqrt(hx * hx + hz * hz);
        if (d > LEASH_START) {
            state.leashMoving = true;
        } else if (d <= LEASH_STOP) {
            state.leashMoving = false;
        }
        double targetY = ownerPos.y + FOLLOW_HEIGHT;
        if (d < OVERLAP_MIN) {
            double ux;
            double uz;
            if (d > 1.0e-4) {
                ux = hx / d;
                uz = hz / d;
            } else {
                // 真上・真下: 体の後ろ方向へ離れる
                Vector3f back = offset(new Vector3f(0.0f, 0.0f, -1.0f), bodyYaw);
                ux = back.x();
                uz = back.z();
            }
            return new Vec3(ownerPos.x + ux * OVERLAP_TARGET, targetY, ownerPos.z + uz * OVERLAP_TARGET);
        }
        if (state.leashMoving) {
            return new Vec3(ownerPos.x + hx / d * LEASH_TARGET, targetY, ownerPos.z + hz / d * LEASH_TARGET);
        }
        return new Vec3(state.pos.x, targetY, state.pos.z);
    }

    /** 持ち主の体の yaw で回したオフセット(RotY(-bodyYaw)·v)。 */
    private static Vector3f offset(Vector3f local, float bodyYaw) {
        return new Vector3f(local).rotateY(-bodyYaw);
    }

    private static Vec3 add(Vec3 base, Vector3f v) {
        return base.add(v.x(), v.y(), v.z());
    }

    /** 使い魔の位置から持ち主の目の方へ水平に向く theta(真上・真下なら今の theta のまま)。 */
    private static float faceTheta(FamiliarModel model, Vec3 pos, Vec3 ownerEye, float current) {
        double dx = ownerEye.x - pos.x;
        double dz = ownerEye.z - pos.z;
        if (dx * dx + dz * dz < 1.0e-8) {
            return current;
        }
        return (float) (Math.atan2(dx, dz) - model.anchorFacing());
    }

    private static Vec3 approach(Vec3 from, Vec3 to, double k, double dt) {
        double a = 1.0 - Math.exp(-k * dt);
        return from.add(to.subtract(from).scale(a));
    }

    private static float approachAngle(float from, float to, double k, double dt) {
        double a = 1.0 - Math.exp(-k * dt);
        double diff = Math.IEEEremainder(to - from, Math.PI * 2.0);
        return (float) (from + diff * a);
    }
}
