package jp.houlab.mochidsuki.medicalsystemcore.familiar;

import java.util.Optional;

/**
 * 使い魔のヒントの種類。id とページ数をサーバー(送信)とクライアント(吹き出し)の両側で使う。
 * 文面の lang キーは {@code familiar.medicalsystemcore.hint.<id>.<page>}(page は 1 始まり)。
 */
public enum FamiliarHint {
    // 既存
    QTE("qte", 1),
    WELCOME("welcome", 3),
    SELF_BLEEDING("self_bleeding", 2),
    // 蘇生手順の各場面(H1〜H16。H8 は QTE)
    CONNECT_MONITOR("connect_monitor", 2),
    READ_MONITOR("read_monitor", 2),
    ADRENALINE_LATE("adrenaline_late", 1),
    ARREST_BLEEDING("arrest_bleeding", 2),
    ARREST_LOW_BLOOD("arrest_low_blood", 2),
    READY_TO_SHOCK("ready_to_shock", 2),
    TOO_EARLY("too_early", 1),
    TURNED_VF("turned_vf", 1),
    ADRENALINE_FAILS("adrenaline_fails", 1),
    ROSC("rosc", 1),
    BLEEDING("bleeding", 2),
    LOW_BLOOD("low_blood", 2),
    NEEDS_GLUCOSE("needs_glucose", 1),
    WOKE_UP("woke_up", 2),
    SAME_HEMOSTATIC("same_hemostatic", 1);

    private final String id;
    private final int pages;

    FamiliarHint(String id, int pages) {
        this.id = id;
        this.pages = pages;
    }

    public String id() {
        return id;
    }

    public int pages() {
        return pages;
    }

    /** @param page 1 始まりのページ番号 */
    public String langKey(int page) {
        return "familiar.medicalsystemcore.hint." + id + "." + page;
    }

    public static Optional<FamiliarHint> byId(String id) {
        for (FamiliarHint hint : values()) {
            if (hint.id.equals(id)) {
                return Optional.of(hint);
            }
        }
        return Optional.empty();
    }
}
