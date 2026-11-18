package jp.houlab.mochidsuki.medicalsystemcore.client.familiar;

import jp.houlab.mochidsuki.medicalsystemcore.Medicalsystemcore;
import jp.houlab.mochidsuki.medicalsystemcore.entity.FamiliarMountEntity;
import jp.houlab.mochidsuki.medicalsystemcore.familiar.FamiliarHint;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * 自分の使い魔の吹き出しの状態(現在のヒント・ページ・引数)。
 * 表示中に新しいヒントが来たら無視する(QTE は差し替える)。最終ページで右クリックすると閉じ、最後の操作から 20 秒で自動的に閉じる。
 * 時間はクライアント tick で数える(一時停止中は止まる)。クライアントスレッドからだけ触る。
 */
public final class FamiliarBubble {
    private static final int AUTO_CLOSE_TICKS = 20 * 20;

    private static @Nullable FamiliarHint hint;
    private static int page;
    private static List<Component> args = List.of();
    private static long tickCounter;
    private static long lastActionTick;
    private static boolean wasPresent;

    private FamiliarBubble() {
    }

    /** サーバーからヒントが届いた。 */
    public static void onHint(String hintId, List<Component> hintArgs) {
        Medicalsystemcore.LOGGER.info("[familiar-debug] received hint {}", hintId);
        FamiliarHint received = FamiliarHint.byId(hintId).orElse(null);
        if (received == null) {
            Medicalsystemcore.LOGGER.warn("Ignoring a familiar hint with an unknown id: {}", hintId);
            return;
        }
        // 表示中は新しいヒントを無視する。ただし QTE は、いま必要な操作の説明なので差し替える
        if (hint != null && received != FamiliarHint.QTE) {
            return;
        }
        hint = received;
        page = 0;
        args = List.copyOf(hintArgs);
        lastActionTick = tickCounter;
    }

    public static boolean isShowing() {
        return hint != null;
    }

    /** 次のページへ。最終ページなら閉じる。吹き出しが無ければ何もしない。 */
    public static void advance() {
        if (hint == null) {
            return;
        }
        lastActionTick = tickCounter;
        if (page + 1 >= hint.pages()) {
            hint = null;
        } else {
            page++;
        }
    }

    public static void clear() {
        hint = null;
        page = 0;
        args = List.of();
    }

    /** 毎 tick(一時停止中を除く)。自動で閉じる時間を数える。 */
    public static void tick(Minecraft mc) {
        if (mc.isPaused()) {
            return;
        }
        tickCounter++;
        // 使い魔に乗っている間は吹き出しを出さない(乗った時に消す。乗った後に届くヒントも消す)
        if (mc.player != null && mc.player.getVehicle() instanceof FamiliarMountEntity) {
            clear();
        }
        // 使い魔が消える(true→false)時に閉じる。ヒントは出現の同期より先に届くことがあるので、「出ていない」だけでは閉じない
        boolean present = mc.player != null && FamiliarClient.isPresent(mc.player);
        if (wasPresent && !present) {
            clear();
        }
        wasPresent = present;
        if (hint != null && tickCounter - lastActionTick > AUTO_CLOSE_TICKS) {
            clear();
        }
    }

    /** いまのページの本文。吹き出しが無ければ null。 */
    static @Nullable Component currentText() {
        if (hint == null) {
            return null;
        }
        return Component.translatable(hint.langKey(page + 1), args.toArray());
    }

    static Component pageLabel() {
        return Component.translatable("familiar.medicalsystemcore.page", page + 1, hint == null ? 1 : hint.pages());
    }
}
