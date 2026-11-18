package jp.houlab.mochidsuki.medicalsystemcore.client.familiar;

import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 持ち主ごとのアニメーション状態。時刻は呼び出し側が秒で渡す(= (gameTime + partialTick) / 20)。
 *
 * <ul>
 *   <li>ループするクリップはモードで選ぶ: ヒント表示中(自分の吹き出しが出ている)は guide、それ以外(追従モード)は idle。
 *       モードが変わったら crossfade して切り替える(idle と guide は連続していない)。leave 中はモードの変化を無視する。</li>
 *   <li>present は tri-state(null = 未同期で未知。描画しない)。appear を再生するのは、直前に観測した値が false(非 null)で今が true の時だけ。
 *       null→true(最初に観測した時に既に true を含む)は appear せず、そのときのモードのループクリップから。</li>
 *   <li>true→false で leave を 1 回再生し、終わったら消す。</li>
 *   <li>クリップの切り替え時は、直前の姿勢から {@link #BLEND_SECONDS} 秒かけて group ごとの TRS を補間してつなぐ。</li>
 * </ul>
 * 描画スレッド(クライアントスレッド)からだけ触る。
 */
final class FamiliarAnimator {
    private static final double BLEND_SECONDS = 0.3;

    /** 再生中のクリップの種類。位置の制御(FamiliarMotion)が使う。 */
    enum Phase {
        APPEAR, LOOP, LEAVE
    }

    /** 姿勢(group ごとの TRS)とフェーズ。 */
    record Result(float[] pose, Phase phase) {
    }

    private static final class State {
        /** 直前に観測した FAMILIAR_PRESENT。null = 未同期(未知)。 */
        @Nullable Boolean present;
        /** leave が終わった、または最初から出ていない。描画しない。 */
        boolean hidden;
        FamiliarModel.Clip clip;
        double clipStart;
        /** 切り替え直前の姿勢(無ければ補間しない)。 */
        float[] blendFrom;
        double blendStart;
    }

    private final Map<UUID, State> states = new HashMap<>();

    void clear() {
        states.clear();
    }

    /** level にいるプレイヤー以外の状態を捨てる(離れた・消えたプレイヤー。次に観測した時は「初めて」として扱う)。 */
    void retainOnly(Set<UUID> present) {
        Iterator<UUID> it = states.keySet().iterator();
        while (it.hasNext()) {
            if (!present.contains(it.next())) {
                it.remove();
            }
        }
    }

    /**
     * その持ち主の現在の姿勢(group ごとの TRS)とフェーズを返す。描画しないなら null。
     *
     * @param present FAMILIAR_PRESENT の同期値(null = 未同期)
     * @param hinting ヒント表示中(ループクリップを guide にする)。false なら idle
     */
    @Nullable Result poseFor(FamiliarModel model, UUID owner, @Nullable Boolean present, boolean hinting, double nowSeconds) {
        FamiliarModel.Clip loopClip = model.clip(hinting ? "guide" : "idle");
        State state = states.get(owner);
        if (state == null) {
            state = new State();
            states.put(owner, state);
            state.present = present;
            if (Boolean.TRUE.equals(present)) {
                start(state, loopClip, nowSeconds, null);
            } else {
                state.hidden = true;
            }
        } else if (!Objects.equals(present, state.present)) {
            Boolean previous = state.present;
            state.present = present;
            if (Boolean.TRUE.equals(present)) {
                if (Boolean.FALSE.equals(previous)) {
                    // 出ていない(明示的な false)から出た: appear
                    float[] from = state.hidden ? null : currentPose(model, state, nowSeconds);
                    state.hidden = false;
                    start(state, model.clip("appear"), nowSeconds, from);
                } else {
                    // 未同期(null)から出ていると分かった: すでに出ていたものとして、そのときのループクリップから
                    state.hidden = false;
                    start(state, loopClip, nowSeconds, null);
                }
            } else if (Boolean.FALSE.equals(present)) {
                if (!state.hidden) {
                    start(state, model.clip("leave"), nowSeconds, currentPose(model, state, nowSeconds));
                }
            } else {
                // 未知に戻った(通常は起きない): 描画しない
                state.hidden = true;
            }
        }
        if (state.hidden) {
            return null;
        }

        // 1 回だけ再生するクリップが終わっていれば、次のクリップへ(切り替えの瞬間は終わった時刻)
        double elapsed = nowSeconds - state.clipStart;
        double duration = state.clip.durationSeconds(model.fps());
        if (!state.clip.loop() && elapsed >= duration) {
            if (state.clip == model.clip("leave")) {
                state.hidden = true;
                return null;
            }
            float[] last = sample(model, state.clip, duration);
            start(state, loopClip, state.clipStart + duration, last);
        } else if (state.clip.loop() && state.clip != loopClip) {
            // モードが変わった: 今の姿勢から crossfade して、もう一方のループクリップへ
            start(state, loopClip, nowSeconds, currentPose(model, state, nowSeconds));
        }
        return new Result(currentPose(model, state, nowSeconds), phaseOf(model, state.clip));
    }

    private static Phase phaseOf(FamiliarModel model, FamiliarModel.Clip clip) {
        if (clip == model.clip("appear")) {
            return Phase.APPEAR;
        }
        if (clip == model.clip("leave")) {
            return Phase.LEAVE;
        }
        return Phase.LOOP;
    }

    private static void start(State state, FamiliarModel.Clip clip, double nowSeconds, float[] from) {
        state.clip = clip;
        state.clipStart = nowSeconds;
        state.blendFrom = from;
        state.blendStart = nowSeconds;
    }

    private static float[] currentPose(FamiliarModel model, State state, double nowSeconds) {
        float[] pose = sample(model, state.clip, nowSeconds - state.clipStart);
        if (state.blendFrom != null) {
            double blend = (nowSeconds - state.blendStart) / BLEND_SECONDS;
            if (blend < 1.0) {
                return lerpPose(state.blendFrom, pose, (float) Math.max(0.0, blend));
            }
        }
        return pose;
    }

    /** クリップを経過秒で評価する。フレーム = start + 経過秒 × fps。ループは start..end(両端は同じ姿勢)を周期とする。 */
    static float[] sample(FamiliarModel model, FamiliarModel.Clip clip, double elapsedSeconds) {
        double span = clip.end() - clip.start();
        double frame = Math.max(0.0, elapsedSeconds) * model.fps();
        frame = clip.loop() ? frame % span : Math.min(frame, span);
        int index = (int) Math.floor(frame);
        float[][] frames = clip.frames();
        int next = Math.min(index + 1, frames.length - 1);
        return lerpPose(frames[index], frames[next], (float) (frame - index));
    }

    /** group ごとに translation と scale を線形補間、quaternion を slerp(内積が負なら符号を反転)。 */
    static float[] lerpPose(float[] a, float[] b, float t) {
        float[] out = new float[a.length];
        for (int base = 0; base < a.length; base += FamiliarModel.TRS_SIZE) {
            for (int i = 0; i < 3; i++) {
                out[base + i] = a[base + i] + (b[base + i] - a[base + i]) * t;
                out[base + 7 + i] = a[base + 7 + i] + (b[base + 7 + i] - a[base + 7 + i]) * t;
            }
            slerp(a, b, base + 3, t, out);
        }
        return out;
    }

    private static void slerp(float[] a, float[] b, int q, float t, float[] out) {
        double dot = a[q] * b[q] + a[q + 1] * b[q + 1] + a[q + 2] * b[q + 2] + a[q + 3] * b[q + 3];
        double sign = 1.0;
        if (dot < 0.0) {
            dot = -dot;
            sign = -1.0;
        }
        double wa;
        double wb;
        if (dot > 0.9995) {
            // ほぼ同じ向き: 線形補間してから正規化する
            wa = 1.0 - t;
            wb = t * sign;
        } else {
            double theta = Math.acos(dot);
            double sinTheta = Math.sin(theta);
            wa = Math.sin((1.0 - t) * theta) / sinTheta;
            wb = Math.sin(t * theta) / sinTheta * sign;
        }
        double x = wa * a[q] + wb * b[q];
        double y = wa * a[q + 1] + wb * b[q + 1];
        double z = wa * a[q + 2] + wb * b[q + 2];
        double w = wa * a[q + 3] + wb * b[q + 3];
        double length = Math.sqrt(x * x + y * y + z * z + w * w);
        out[q] = (float) (x / length);
        out[q + 1] = (float) (y / length);
        out[q + 2] = (float) (z / length);
        out[q + 3] = (float) (w / length);
    }
}
