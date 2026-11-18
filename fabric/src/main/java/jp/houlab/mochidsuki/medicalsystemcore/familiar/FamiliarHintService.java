package jp.houlab.mochidsuki.medicalsystemcore.familiar;

import jp.houlab.mochidsuki.medicalsystemcore.Medicalsystemcore;
import jp.houlab.mochidsuki.medicalsystemcore.capability.IPlayerMedicalData;
import jp.houlab.mochidsuki.medicalsystemcore.capability.ModAttachments;
import jp.houlab.mochidsuki.medicalsystemcore.common.model.HeartStatus;
import jp.houlab.mochidsuki.medicalsystemcore.effect.ModEffects;
import jp.houlab.mochidsuki.medicalsystemcore.entity.FamiliarMountEntity;
import jp.houlab.mochidsuki.medicalsystemcore.network.ClientboundFamiliarHintPacket;
import jp.houlab.mochidsuki.medicalsystemcore.network.ModPackets;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 使い魔のヒント送信。20 tick ごとに、使い魔が出ていてヒントが ON の持ち主それぞれについて、
 * 近くの患者(自分以外の生存プレイヤー)の状態を優先順に見て、条件を満たす最も近い患者で 1 件だけ送る。
 *
 * <p>抑止: 同じ (ヒント, 対象 UUID) は 60 秒間再送しない。持ち主ごとに、どのヒントも前回から 10 秒間は送らない(QTE は例外)。
 * 抑止中の組み合わせは「条件を満たさない」ものとして飛ばし、次の候補を探す。
 * 時間はすべてサーバー tick で数える(シングルプレイの一時停止中は止まる)。状態はメモリ上だけで、ログアウト・サーバー停止で消す。</p>
 */
public final class FamiliarHintService {
    private static final int SCAN_INTERVAL_TICKS = 20;
    private static final double PATIENT_RANGE_SQ = 8.0 * 8.0;
    private static final long PAIR_COOLDOWN_TICKS = 60L * 20L;
    private static final long OWNER_COOLDOWN_TICKS = 10L * 20L;

    private static final float HEAVY_BLEEDING_SPEED = 6.0f;
    private static final float LOW_BLOOD_LEVEL = 85.0f;

    /** 患者の状態を見るヒントの優先順(self_bleeding は持ち主自身の状態を見る)。 */
    private static final List<FamiliarHint> PRIORITY = List.of(
            FamiliarHint.CARDIAC_ARREST,
            FamiliarHint.VF,
            FamiliarHint.HEAVY_BLEEDING,
            FamiliarHint.BLEEDING,
            FamiliarHint.SELF_BLEEDING,
            FamiliarHint.LOW_BLOOD,
            FamiliarHint.UNCONSCIOUS);

    private record PairKey(FamiliarHint hint, UUID subject) {
    }

    private static final class OwnerState {
        long lastSentTick = -OWNER_COOLDOWN_TICKS; // 未送信(最初の走査から送れる)
        final Map<PairKey, Long> pairSentTick = new HashMap<>();

        boolean isPairCoolingDown(PairKey key, long tick) {
            Long sent = pairSentTick.get(key);
            return sent != null && tick - sent < PAIR_COOLDOWN_TICKS;
        }

        void pruneExpired(long tick) {
            Iterator<Long> it = pairSentTick.values().iterator();
            while (it.hasNext()) {
                if (tick - it.next() >= PAIR_COOLDOWN_TICKS) {
                    it.remove();
                }
            }
        }
    }

    /** 持ち主の UUID -> 送信状態。サーバースレッドだけで触る。 */
    private static final Map<UUID, OwnerState> STATES = new HashMap<>();

    private FamiliarHintService() {
    }

    // ========== 外部から呼ばれる入口 ==========

    /** 初回出現の挨拶を送る(FamiliarManager から)。抑止の対象外だが、送った時刻は記録する。 */
    static void sendWelcome(ServerPlayer owner) {
        long tick = owner.level().getServer().getTickCount();
        send(owner, stateOf(owner), FamiliarHint.WELCOME, null, List.of(), tick);
    }

    /**
     * 除細動 QTE の開始(PendingQteManager#begin から)。患者の心臓が NORMAL 以外のときだけ送る。
     * 持ち主ごとの 10 秒の抑止は受けないが、同じ患者への 60 秒の抑止は受ける。
     */
    public static void onQteBegin(ServerPlayer healer, ServerPlayer target) {
        if (!isActiveOwner(healer)) return;
        IPlayerMedicalData targetData = target.getAttachedOrCreate(ModAttachments.MEDICAL_DATA);
        if (targetData.getHeartStatus() == HeartStatus.NORMAL) return;

        long tick = healer.level().getServer().getTickCount();
        OwnerState state = stateOf(healer);
        PairKey key = new PairKey(FamiliarHint.QTE, target.getUUID());
        if (state.isPairCoolingDown(key, tick)) return;
        send(healer, state, FamiliarHint.QTE, target.getUUID(), List.of(), tick);
    }

    // ========== 定期スキャン ==========

    /** 使い魔が出ていてヒントが ON で、使い魔に乗っていない(乗っている間は吹き出しを出さない。QTE も同じ経路)。 */
    private static boolean isActiveOwner(ServerPlayer player) {
        return FamiliarManager.isPresent(player)
                && !(player.getVehicle() instanceof FamiliarMountEntity)
                && player.getAttachedOrCreate(ModAttachments.FAMILIAR_DATA).hintsEnabled();
    }

    private static void onServerTick(MinecraftServer server) {
        long tick = server.getTickCount();
        if (tick % SCAN_INTERVAL_TICKS != 0) return;
        for (ServerPlayer owner : server.getPlayerList().getPlayers()) {
            if (isActiveOwner(owner)) {
                scan(owner, tick);
            }
        }
    }

    private static void scan(ServerPlayer owner, long tick) {
        OwnerState state = stateOf(owner);
        state.pruneExpired(tick);
        if (tick - state.lastSentTick < OWNER_COOLDOWN_TICKS) return;

        List<ServerPlayer> patients = nearbyPatients(owner);
        for (FamiliarHint hint : PRIORITY) {
            if (hint == FamiliarHint.SELF_BLEEDING) {
                IPlayerMedicalData ownData = owner.getAttachedOrCreate(ModAttachments.MEDICAL_DATA);
                if (matches(hint, ownData, owner) && !state.isPairCoolingDown(new PairKey(hint, owner.getUUID()), tick)) {
                    send(owner, state, hint, owner.getUUID(), List.of(), tick);
                    return;
                }
                continue;
            }
            for (ServerPlayer patient : patients) {
                IPlayerMedicalData data = patient.getAttachedOrCreate(ModAttachments.MEDICAL_DATA);
                if (matches(hint, data, patient) && !state.isPairCoolingDown(new PairKey(hint, patient.getUUID()), tick)) {
                    send(owner, state, hint, patient.getUUID(), arguments(hint, data, patient), tick);
                    return;
                }
            }
        }
    }

    /** 持ち主と同じ level の、自分以外の生存・非スペクテイターのプレイヤーを 8 ブロック以内で近い順に。 */
    private static List<ServerPlayer> nearbyPatients(ServerPlayer owner) {
        List<ServerPlayer> result = new ArrayList<>();
        for (ServerPlayer other : owner.level().players()) {
            if (other != owner && other.isAlive() && !other.isSpectator()
                    && other.distanceToSqr(owner) <= PATIENT_RANGE_SQ) {
                result.add(other);
            }
        }
        result.sort(Comparator.comparingDouble(other -> other.distanceToSqr(owner)));
        return result;
    }

    /** そのヒントの条件を満たすか(self_bleeding は持ち主自身の状態を渡す)。 */
    private static boolean matches(FamiliarHint hint, IPlayerMedicalData data, ServerPlayer subject) {
        return switch (hint) {
            case CARDIAC_ARREST -> data.getHeartStatus() == HeartStatus.CARDIAC_ARREST;
            case VF -> data.getHeartStatus() == HeartStatus.VF;
            case HEAVY_BLEEDING -> data.getBleedingSpeed() >= HEAVY_BLEEDING_SPEED;
            case BLEEDING, SELF_BLEEDING -> data.getBleedingSpeed() > 0 && subject.getEffect(ModEffects.BANDAGE_EFFECT) == null;
            case LOW_BLOOD -> data.getBloodLevel() < LOW_BLOOD_LEVEL && data.getTransfusingFromStandPos().isEmpty();
            case UNCONSCIOUS -> data.getHeartStatus() == HeartStatus.NORMAL && !data.isConscious();
            case QTE, WELCOME -> false;
        };
    }

    private static List<Component> arguments(FamiliarHint hint, IPlayerMedicalData data, ServerPlayer patient) {
        if (hint == FamiliarHint.LOW_BLOOD) {
            return List.of(patient.getName(), Component.literal(String.valueOf((int) data.getBloodLevel())));
        }
        return List.of(patient.getName());
    }

    private static OwnerState stateOf(ServerPlayer owner) {
        return STATES.computeIfAbsent(owner.getUUID(), uuid -> new OwnerState());
    }

    private static void send(ServerPlayer owner, OwnerState state, FamiliarHint hint, UUID subject, List<Component> args, long tick) {
        state.lastSentTick = tick;
        if (subject != null) {
            state.pairSentTick.put(new PairKey(hint, subject), tick);
        }
        Medicalsystemcore.LOGGER.info("[familiar-debug] send hint {} to {}", hint.id(), owner.getName().getString());
        ModPackets.sendToPlayer(new ClientboundFamiliarHintPacket(hint.id(), args), owner);
    }

    /** tick・ログアウト・サーバー停止のイベントを登録する。MOD 初期化で 1 回だけ呼ぶ。 */
    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(FamiliarHintService::onServerTick);
        ServerPlayerEvents.LEAVE.register(player -> STATES.remove(player.getUUID()));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> STATES.clear());
    }
}
