package jp.houlab.mochidsuki.medicalsystemcore.familiar;

import jp.houlab.mochidsuki.medicalsystemcore.blockentity.HeadsideMonitorBlockEntity;
import jp.houlab.mochidsuki.medicalsystemcore.blockentity.IVStandBlockEntity;
import jp.houlab.mochidsuki.medicalsystemcore.capability.IPlayerMedicalData;
import jp.houlab.mochidsuki.medicalsystemcore.capability.ModAttachments;
import jp.houlab.mochidsuki.medicalsystemcore.common.model.HeartStatus;
import jp.houlab.mochidsuki.medicalsystemcore.common.rules.DefibrillationRules;
import jp.houlab.mochidsuki.medicalsystemcore.effect.ModEffects;
import jp.houlab.mochidsuki.medicalsystemcore.entity.FamiliarMountEntity;
import jp.houlab.mochidsuki.medicalsystemcore.item.ModItems;
import jp.houlab.mochidsuki.medicalsystemcore.network.ClientboundFamiliarHintPacket;
import jp.houlab.mochidsuki.medicalsystemcore.network.ModPackets;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 使い魔のヒント送信。蘇生手順の各場面に合わせて、ベッドサイドモニターと点滴台で見られる情報だけを根拠に案内する。
 *
 * <p>ヒントは 2 種類。
 * 状態ヒント(H1・H3〜H6・H10・H12〜H14・H16 と self_bleeding)は、20 tick ごとの走査で、使い魔が出ていてヒントが ON の持ち主それぞれについて、
 * 優先順(手順順)に条件を満たす最初の (ヒント, 患者) を「今やるべき 1 件」として選ぶ。
 * 選んだ組の前回送信から 60 秒以内なら何もしない(下位の候補には落とさない。落とすと吹き出しが 1 秒ごとに入れ替わる)。
 * 出来事ヒント(welcome・H2・H7・QTE・H9・H11・H15)は、条件が成立した時にすぐ送り、持ち主ごとに 10 秒間は状態ヒントの送信を止める。
 * クライアントは表示中でも新しいヒントで置き換えるので、出来事ヒントは状態ヒントを上書きできる。</p>
 *
 * <p>抑止: 同じ (ヒント, 対象 UUID) は 60 秒間再送しない。ただし出来事ヒントのうち QTE と H7 だけがこの抑止を受ける
 * (それ以外の出来事ヒントは抑止を受けないが、送った時刻は記録する)。
 * 時間はすべてサーバー tick で数える(シングルプレイの一時停止中は止まる)。状態はメモリ上だけで、ログアウト・サーバー停止で消す。</p>
 *
 * <p>判定はサーバーの実データで行うが、文面が観測可能な情報だけを語るよう、条件は「モニターに接続中」「点滴台の中身」など
 * プレイヤーが見られるものに揃えてある。</p>
 */
public final class FamiliarHintService {
    private static final int SCAN_INTERVAL_TICKS = 20;
    private static final double PATIENT_RANGE_SQ = 8.0 * 8.0;
    private static final long PAIR_COOLDOWN_TICKS = 60L * 20L;
    /** 出来事ヒントを送ってから、状態ヒントを送らない時間(吹き出しを読む猶予)。 */
    private static final long EVENT_HOLD_TICKS = 10L * 20L;
    /** 心停止からこの時間が経ってもアドレナリンが入っていなければ促す(H3)。 */
    private static final int ADRENALINE_LATE_TICKS = 10 * 60 * 20;
    /** この回数以上除細動に失敗したらアドレナリンを促す(H10)。 */
    private static final int ADRENALINE_FAILURE_COUNT = 3;

    private static final float LOW_BLOOD_LEVEL = 85.0f;
    private static final int FULL_BLOOD_PERCENT = 100;
    /** モニターは患者が 10 ブロックより離れると接続を外す。逆引きはこの範囲のチャンクを調べれば漏れない。 */
    private static final int MONITOR_RANGE = 10;

    /** 状態ヒントの優先順(フローチャートの手順順)。self_bleeding は持ち主自身の状態を見る。 */
    private static final List<FamiliarHint> PRIORITY = List.of(
            FamiliarHint.ADRENALINE_LATE,
            FamiliarHint.ADRENALINE_FAILS,
            FamiliarHint.SAME_HEMOSTATIC,
            FamiliarHint.ARREST_BLEEDING,
            FamiliarHint.ARREST_LOW_BLOOD,
            FamiliarHint.READY_TO_SHOCK,
            FamiliarHint.BLEEDING,
            FamiliarHint.SELF_BLEEDING,
            FamiliarHint.LOW_BLOOD,
            FamiliarHint.NEEDS_GLUCOSE,
            FamiliarHint.CONNECT_MONITOR);

    private record PairKey(FamiliarHint hint, UUID subject) {
    }

    /** 走査で選んだ「今やるべき 1 件」。 */
    private record Candidate(FamiliarHint hint, UUID subject, List<Component> args) {
    }

    /** 患者の点滴台の中身(「X が入っている」= いずれかのスロットに 1 個以上ある)。 */
    private record IvContents(boolean adrenaline, boolean bloodPack, boolean glucose, int tranexamicSlots, int fibrinogenSlots) {
        static final IvContents NONE = new IvContents(false, false, false, 0, 0);

        boolean tranexamic() {
            return tranexamicSlots > 0;
        }

        boolean fibrinogen() {
            return fibrinogenSlots > 0;
        }
    }

    private static final class OwnerState {
        final Map<PairKey, Long> pairSentTick = new HashMap<>();
        /** 出来事ヒントを送った tick + 10 秒。この tick より前は状態ヒントを送らない。 */
        long holdUntilTick = 0;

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

    /** 患者の UUID -> 除細動の失敗回数(FAILED と FAILED_TRANSITIONED)。成功・NORMAL・死亡・リスポーン・ログアウトで消す。 */
    private static final Map<UUID, Integer> SHOCK_FAILURES = new HashMap<>();

    /** 前回の走査で「生存・NORMAL・意識なし」だったプレイヤー。意識が戻った瞬間(H15)の検出に使う。 */
    private static final Set<UUID> OBSERVED_UNCONSCIOUS = new HashSet<>();

    /** 患者の UUID -> モニター接続中か。同じサーバー tick の中だけ有効(逆引きはチャンク走査で重いので)。 */
    private static final Map<UUID, Boolean> MONITORED_CACHE = new HashMap<>();
    private static long monitoredCacheTick = -1;

    private FamiliarHintService() {
    }

    // ========== 外部から呼ばれる入口 ==========

    /**
     * 初回出現の挨拶を送る(FamiliarManager から)。呼び出し側が使い魔の出現とヒント ON を確認済みなので isActiveOwner は見ない
     * (見て送らないと、呼び出し側は送った前提で挨拶済みにしてしまう)。抑止の対象外で、送った時刻は記録する。
     */
    static void sendWelcome(ServerPlayer owner) {
        long tick = owner.level().getServer().getTickCount();
        OwnerState state = stateOf(owner);
        state.holdUntilTick = tick + EVENT_HOLD_TICKS;
        send(owner, state, FamiliarHint.WELCOME, null, List.of(), tick);
    }

    /**
     * 除細動 QTE の開始(PendingQteManager#begin から)。患者の心臓が NORMAL 以外のときだけ送る。
     * 同じ患者への 60 秒の抑止を受ける。
     */
    public static void onQteBegin(ServerPlayer healer, ServerPlayer target) {
        IPlayerMedicalData targetData = target.getAttachedOrCreate(ModAttachments.MEDICAL_DATA);
        if (targetData.getHeartStatus() == HeartStatus.NORMAL) return;
        sendEvent(healer, FamiliarHint.QTE, target.getUUID(), List.of(), true);
    }

    /**
     * 持ち主がケーブルで患者をモニターにつないだ(HeadsideCableItem から)。H2: モニターの読み方を、持ち主ごとに 1 度だけ説明する。
     * 送れなかった(使い魔が出ていない・ヒント OFF など)ときは説明済みにしない。
     */
    public static void onMonitorConnected(ServerPlayer healer, Player target) {
        // 接続の直後は逆引きの結果が変わるので、同じ tick の古いキャッシュを捨てる
        MONITORED_CACHE.remove(target.getUUID());
        if (!isActiveOwner(healer)) return;
        FamiliarData data = healer.getAttachedOrCreate(ModAttachments.FAMILIAR_DATA);
        if (data.monitorTutorialShown()) return;
        if (sendEvent(healer, FamiliarHint.READ_MONITOR, null, List.of(), false)) {
            data.setMonitorTutorialShown(true);
        }
    }

    /**
     * 持ち主が除細動器の電極を取った(再発行も含む)、または充電を開始した(DefibrillatorBlock から)。H7: まだ蘇生させるべきでないと止める。
     * 対象は持ち主の患者のうち「モニター接続中・停止中・血液 < 85」の最も近い 1 人。同じ患者への 60 秒の抑止を受ける。
     */
    public static void onDefibrillatorPrepared(ServerPlayer owner) {
        if (!isActiveOwner(owner)) return;
        long tick = owner.level().getServer().getTickCount();
        for (ServerPlayer patient : nearbyPatients(owner)) {
            IPlayerMedicalData data = patient.getAttachedOrCreate(ModAttachments.MEDICAL_DATA);
            if (isStopped(data) && data.getBloodLevel() < LOW_BLOOD_LEVEL && isMonitored(patient, tick)) {
                sendEvent(owner, FamiliarHint.TOO_EARLY, patient.getUUID(), List.of(patient.getName()), true);
                return;
            }
        }
    }

    /**
     * 除細動の結果(ServerboundPacketHandlers の QTE 結果から。結果ごとに 1 回)。
     * 失敗回数を更新し(H10 用)、心室細動に変わったら H9、蘇生成功なら H11 を、除細動をした人に送る。
     * QTE_FAILED(ミニゲーム失敗)と NOT_APPLICABLE は判定が行われていないので数えない。
     */
    public static void onShockResult(ServerPlayer healer, ServerPlayer target, DefibrillationRules.Result shock) {
        UUID targetId = target.getUUID();
        switch (shock.outcome()) {
            case SUCCESS -> {
                SHOCK_FAILURES.remove(targetId);
                sendEvent(healer, FamiliarHint.ROSC, targetId, List.of(target.getName()), false);
            }
            case FAILED_TRANSITIONED -> {
                SHOCK_FAILURES.merge(targetId, 1, Integer::sum);
                if (shock.newStatus() == HeartStatus.VF) {
                    sendEvent(healer, FamiliarHint.TURNED_VF, targetId, List.of(target.getName()), false);
                }
            }
            case FAILED -> SHOCK_FAILURES.merge(targetId, 1, Integer::sum);
            case QTE_FAILED, NOT_APPLICABLE -> {
            }
        }
    }

    // ========== 定期スキャン ==========

    /** 使い魔が出ていてヒントが ON で、使い魔に乗っていない(乗っている間は吹き出しを出さない。出来事ヒントも同じ経路)。 */
    private static boolean isActiveOwner(ServerPlayer player) {
        return FamiliarManager.isPresent(player)
                && !(player.getVehicle() instanceof FamiliarMountEntity)
                && player.getAttachedOrCreate(ModAttachments.FAMILIAR_DATA).hintsEnabled();
    }

    private static void onServerTick(MinecraftServer server) {
        long tick = server.getTickCount();
        if (tick % SCAN_INTERVAL_TICKS != 0) return;

        List<ServerPlayer> awakened = observeAwakened(server);
        for (ServerPlayer owner : server.getPlayerList().getPlayers()) {
            if (!isActiveOwner(owner)) continue;
            if (!awakened.isEmpty()) {
                sendWokeUp(owner, awakened, tick);
            }
            scan(owner, tick);
        }
    }

    /**
     * 全プレイヤーの意識の変化を観測する。「前回の走査で 生存・NORMAL・意識なし」だった者が「今回 生存・NORMAL・意識あり」になったら目覚めた。
     * 死亡時の setConscious(true) やリスポーンで誤発火しないよう、生存していない間は観測を捨てる(リスポーン・ログアウトでも消す)。
     * ついでに、心臓が NORMAL の患者の除細動失敗回数を消す。
     */
    private static List<ServerPlayer> observeAwakened(MinecraftServer server) {
        List<ServerPlayer> awakened = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            IPlayerMedicalData data = player.getAttachedOrCreate(ModAttachments.MEDICAL_DATA);
            UUID id = player.getUUID();
            boolean normal = data.getHeartStatus() == HeartStatus.NORMAL;
            if (normal) {
                SHOCK_FAILURES.remove(id);
            }
            boolean aliveNormal = player.isAlive() && normal;
            if (aliveNormal && !data.isConscious()) {
                OBSERVED_UNCONSCIOUS.add(id);
            } else if (OBSERVED_UNCONSCIOUS.remove(id) && aliveNormal) {
                awakened.add(player);
            }
        }
        return awakened;
    }

    /** 目覚めた患者のうち、持ち主の患者(8 ブロック以内)でモニター接続中の最も近い 1 人について H15 を送る。 */
    private static void sendWokeUp(ServerPlayer owner, List<ServerPlayer> awakened, long tick) {
        for (ServerPlayer patient : nearbyPatients(owner)) {
            if (awakened.contains(patient) && isMonitored(patient, tick)) {
                sendEvent(owner, FamiliarHint.WOKE_UP, patient.getUUID(), List.of(patient.getName()), false);
                return;
            }
        }
    }

    private static void scan(ServerPlayer owner, long tick) {
        OwnerState state = stateOf(owner);
        state.pruneExpired(tick);
        if (tick < state.holdUntilTick) return;

        Candidate candidate = selectCandidate(owner, nearbyPatients(owner), tick);
        if (candidate == null) return;
        // 抑止中なら何もしない(下位の候補には落とさない)。同じ組でも別の組でも、その組の前回送信から 60 秒以上経っている時だけ送る
        PairKey key = new PairKey(candidate.hint(), candidate.subject());
        if (state.isPairCoolingDown(key, tick)) return;
        send(owner, state, candidate.hint(), candidate.subject(), candidate.args(), tick);
    }

    /** 優先順に見て、条件を満たす最初の (ヒント, 患者)。各ヒントの中では患者を近い順に見る。 */
    private static @Nullable Candidate selectCandidate(ServerPlayer owner, List<ServerPlayer> patients, long tick) {
        for (FamiliarHint hint : PRIORITY) {
            if (hint == FamiliarHint.SELF_BLEEDING) {
                IPlayerMedicalData ownData = owner.getAttachedOrCreate(ModAttachments.MEDICAL_DATA);
                if (ownData.getBleedingSpeed() > 0 && owner.getEffect(ModEffects.BANDAGE_EFFECT) == null) {
                    return new Candidate(hint, owner.getUUID(), List.of());
                }
                continue;
            }
            for (ServerPlayer patient : patients) {
                IPlayerMedicalData data = patient.getAttachedOrCreate(ModAttachments.MEDICAL_DATA);
                if (matches(hint, data, patient, tick)) {
                    return new Candidate(hint, patient.getUUID(), arguments(hint, data, patient));
                }
            }
        }
        return null;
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

    private static boolean isStopped(IPlayerMedicalData data) {
        return data.getHeartStatus() != HeartStatus.NORMAL;
    }

    /** そのヒントの条件を満たすか(SELF_BLEEDING は呼び出し側で別に判定する)。 */
    private static boolean matches(FamiliarHint hint, IPlayerMedicalData data, ServerPlayer patient, long tick) {
        HeartStatus heart = data.getHeartStatus();
        float blood = data.getBloodLevel();
        boolean bleeding = data.getBleedingSpeed() > 0;
        return switch (hint) {
            case ADRENALINE_LATE -> heart == HeartStatus.CARDIAC_ARREST
                    && data.getCardiacArrestTimer() >= ADRENALINE_LATE_TICKS
                    && isMonitored(patient, tick)
                    && !ivContents(patient).adrenaline();
            case ADRENALINE_FAILS -> isStopped(data)
                    && SHOCK_FAILURES.getOrDefault(patient.getUUID(), 0) >= ADRENALINE_FAILURE_COUNT
                    && isMonitored(patient, tick)
                    && !ivContents(patient).adrenaline();
            case SAME_HEMOSTATIC -> {
                // モニター接続は問わない。同じ止血剤が 2 スロット以上にあり、もう一方の止血剤は入っていない
                IvContents iv = ivContents(patient);
                yield (iv.tranexamicSlots() >= 2 && !iv.fibrinogen()) || (iv.fibrinogenSlots() >= 2 && !iv.tranexamic());
            }
            case ARREST_BLEEDING -> isStopped(data)
                    && Math.round(blood) < FULL_BLOOD_PERCENT
                    && bleeding
                    && isMonitored(patient, tick)
                    && !bothHemostaticsPresent(ivContents(patient));
            case ARREST_LOW_BLOOD -> isStopped(data)
                    && blood < LOW_BLOOD_LEVEL
                    && isMonitored(patient, tick)
                    && !ivContents(patient).bloodPack();
            case READY_TO_SHOCK -> isStopped(data)
                    && blood >= LOW_BLOOD_LEVEL
                    && !bleeding
                    && isMonitored(patient, tick);
            case BLEEDING -> heart == HeartStatus.NORMAL
                    && bleeding
                    && patient.getEffect(ModEffects.BANDAGE_EFFECT) == null
                    && isMonitored(patient, tick);
            case LOW_BLOOD -> heart == HeartStatus.NORMAL
                    && blood < LOW_BLOOD_LEVEL
                    && isMonitored(patient, tick)
                    && !ivContents(patient).bloodPack();
            case NEEDS_GLUCOSE -> heart == HeartStatus.NORMAL
                    && blood >= LOW_BLOOD_LEVEL
                    && !bleeding
                    && !data.isConscious()
                    && isMonitored(patient, tick)
                    && !ivContents(patient).glucose();
            case CONNECT_MONITOR -> !data.isConscious() && !isMonitored(patient, tick);
            case QTE, WELCOME, SELF_BLEEDING, READ_MONITOR, TOO_EARLY, TURNED_VF, ROSC, WOKE_UP -> false;
        };
    }

    private static boolean bothHemostaticsPresent(IvContents iv) {
        return iv.tranexamic() && iv.fibrinogen();
    }

    private static List<Component> arguments(FamiliarHint hint, IPlayerMedicalData data, ServerPlayer patient) {
        return switch (hint) {
            case SAME_HEMOSTATIC -> List.of();
            // モニターの表示と同じ四捨五入の血液 %
            case LOW_BLOOD -> List.of(patient.getName(), Component.literal(String.valueOf(Math.round(data.getBloodLevel()))));
            default -> List.of(patient.getName());
        };
    }

    // ========== 患者の観測(モニター・点滴台) ==========

    /**
     * 患者の UUID を監視対象に持つベッドサイドモニターがあるか。
     * モニターは患者が 10 ブロックより離れると接続を外すので、患者の位置 ±10 ブロックに重なるチャンクの block entity を走査すれば漏れない。
     * 登録簿を setter で作る方式は、NBT 読み込みが setter を通らず再起動後に漏れるので使わない。
     */
    private static boolean isMonitored(ServerPlayer patient, long tick) {
        if (tick != monitoredCacheTick) {
            MONITORED_CACHE.clear();
            monitoredCacheTick = tick;
        }
        Boolean cached = MONITORED_CACHE.get(patient.getUUID());
        if (cached != null) return cached;
        boolean monitored = findMonitor(patient);
        MONITORED_CACHE.put(patient.getUUID(), monitored);
        return monitored;
    }

    private static boolean findMonitor(ServerPlayer patient) {
        ServerLevel level = patient.level();
        int minChunkX = Mth.floor(patient.getX() - MONITOR_RANGE) >> 4;
        int maxChunkX = Mth.floor(patient.getX() + MONITOR_RANGE) >> 4;
        int minChunkZ = Mth.floor(patient.getZ() - MONITOR_RANGE) >> 4;
        int maxChunkZ = Mth.floor(patient.getZ() + MONITOR_RANGE) >> 4;
        UUID patientId = patient.getUUID();
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                // モニターが tick して接続を保つのは読み込み済みのチャンクだけなので、未読み込みのチャンクは読み込まずに飛ばす
                LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
                if (chunk == null) continue;
                for (BlockEntity blockEntity : chunk.getBlockEntities().values()) {
                    if (blockEntity instanceof HeadsideMonitorBlockEntity monitor
                            && monitor.getMonitoredPlayerUUID().filter(patientId::equals).isPresent()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** 患者がつながっている点滴台の中身。点滴台が無ければ何も入っていない扱い。 */
    private static IvContents ivContents(ServerPlayer patient) {
        IPlayerMedicalData data = patient.getAttachedOrCreate(ModAttachments.MEDICAL_DATA);
        BlockPos standPos = data.getTransfusingFromStandPos().orElse(null);
        if (standPos == null || !(patient.level().getBlockEntity(standPos) instanceof IVStandBlockEntity stand)) {
            return IvContents.NONE;
        }
        boolean adrenaline = false;
        boolean bloodPack = false;
        boolean glucose = false;
        int tranexamicSlots = 0;
        int fibrinogenSlots = 0;
        for (int i = 0; i < stand.inventory.getContainerSize(); i++) {
            ItemStack stack = stand.inventory.getItem(i);
            if (stack.isEmpty()) continue;
            if (stack.is(ModItems.ADRENALINE_PACK)) {
                adrenaline = true;
            } else if (stack.is(ModItems.BLOOD_PACK)) {
                bloodPack = true;
            } else if (stack.is(ModItems.GLUCOSE_PACK)) {
                glucose = true;
            } else if (stack.is(ModItems.TRANEXAMIC_ACID_PACK)) {
                tranexamicSlots++;
            } else if (stack.is(ModItems.FIBRINOGEN_PACK)) {
                fibrinogenSlots++;
            }
        }
        return new IvContents(adrenaline, bloodPack, glucose, tranexamicSlots, fibrinogenSlots);
    }

    // ========== 送信 ==========

    private static OwnerState stateOf(ServerPlayer owner) {
        return STATES.computeIfAbsent(owner.getUUID(), uuid -> new OwnerState());
    }

    /**
     * 出来事ヒントを今すぐ送り、10 秒間は状態ヒントを止める。送り先が isActiveOwner でなければ送らない。
     *
     * @param pairSuppressed true なら同じ (ヒント, 対象) の 60 秒の抑止を受ける
     * @return 送ったか
     */
    private static boolean sendEvent(ServerPlayer owner, FamiliarHint hint, @Nullable UUID subject, List<Component> args, boolean pairSuppressed) {
        if (!isActiveOwner(owner)) return false;
        long tick = owner.level().getServer().getTickCount();
        OwnerState state = stateOf(owner);
        if (pairSuppressed && subject != null && state.isPairCoolingDown(new PairKey(hint, subject), tick)) return false;
        state.holdUntilTick = tick + EVENT_HOLD_TICKS;
        send(owner, state, hint, subject, args, tick);
        return true;
    }

    private static void send(ServerPlayer owner, OwnerState state, FamiliarHint hint, @Nullable UUID subject, List<Component> args, long tick) {
        if (subject != null) {
            state.pairSentTick.put(new PairKey(hint, subject), tick);
        }
        ModPackets.sendToPlayer(new ClientboundFamiliarHintPacket(hint.id(), args), owner);
    }

    /** 死亡・リスポーン・ログアウトで、そのプレイヤーを患者として覚えている状態を消す。 */
    private static void forgetPatient(UUID id) {
        SHOCK_FAILURES.remove(id);
        OBSERVED_UNCONSCIOUS.remove(id);
        MONITORED_CACHE.remove(id);
    }

    /** tick・死亡・リスポーン・ログアウト・サーバー停止のイベントを登録する。MOD 初期化で 1 回だけ呼ぶ。 */
    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(FamiliarHintService::onServerTick);
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof ServerPlayer player) {
                forgetPatient(player.getUUID());
            }
        });
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> forgetPatient(newPlayer.getUUID()));
        ServerPlayerEvents.LEAVE.register(player -> {
            STATES.remove(player.getUUID());
            forgetPatient(player.getUUID());
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            STATES.clear();
            SHOCK_FAILURES.clear();
            OBSERVED_UNCONSCIOUS.clear();
            MONITORED_CACHE.clear();
            monitoredCacheTick = -1;
        });
    }
}
