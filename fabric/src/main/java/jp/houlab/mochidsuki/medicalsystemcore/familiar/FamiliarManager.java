package jp.houlab.mochidsuki.medicalsystemcore.familiar;

import jp.houlab.mochidsuki.medicalsystemcore.capability.ModAttachments;
import jp.houlab.mochidsuki.medicalsystemcore.item.DoctorCardItem;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * 使い魔が「今出ているか」(FAMILIAR_PRESENT)を、サーバー tick の 10 tick ごとに全プレイヤーについて更新する。
 *
 * <p>present = 生存 && 非スペクテイター && 有効な医師カードを所持。
 * FAMILIAR_PRESENT の同期は setAttached の時だけ送られるので、値が変わった時だけ setAttached する。
 * 比較は生きている ServerPlayer の attachment と行う(リスポーンで新しいインスタンスは未設定から始まるため、
 * UUID キーのキャッシュと比べると変化を見落とす)。</p>
 */
public final class FamiliarManager {
    private static final int UPDATE_INTERVAL_TICKS = 10;

    private FamiliarManager() {
    }

    public static boolean isPresent(ServerPlayer player) {
        return player.getAttachedOrElse(ModAttachments.FAMILIAR_PRESENT, false);
    }

    private static void onServerTick(MinecraftServer server) {
        if (server.getTickCount() % UPDATE_INTERVAL_TICKS != 0) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            update(player);
        }
    }

    private static void update(ServerPlayer player) {
        boolean present = player.isAlive() && !player.isSpectator() && DoctorCardItem.hasValidDoctorCard(player);
        // null(未設定)と false を区別する。未設定なら present が false でも必ず setAttached して、
        // false を明示的に同期する(クライアントが「未同期」と「出ていない」を見分けられるように)
        Boolean current = player.getAttached(ModAttachments.FAMILIAR_PRESENT);
        if (current != null && current == present) return;

        player.setAttached(ModAttachments.FAMILIAR_PRESENT, present);

        // 出た時(未設定または false から true)に、初めてなら 1 度だけ挨拶する
        if (present) {
            FamiliarData data = player.getAttachedOrCreate(ModAttachments.FAMILIAR_DATA);
            if (!data.welcomed() && data.hintsEnabled()) {
                FamiliarHintService.sendWelcome(player);
                data.setWelcomed(true);
            }
        }
    }

    /** サーバー tick の更新を登録する。MOD 初期化で 1 回だけ呼ぶ(FamiliarHintService より先に)。 */
    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(FamiliarManager::onServerTick);
    }
}
