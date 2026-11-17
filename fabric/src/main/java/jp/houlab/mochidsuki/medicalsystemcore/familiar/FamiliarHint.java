package jp.houlab.mochidsuki.medicalsystemcore.familiar;

import java.util.Optional;

/**
 * 使い魔のヒントの種類。id とページ数をサーバー(送信)とクライアント(吹き出し)の両側で使う。
 * 文面の lang キーは {@code familiar.medicalsystemcore.hint.<id>.<page>}(page は 1 始まり)。
 */
public enum FamiliarHint {
    QTE("qte", 1),
    WELCOME("welcome", 3),
    CARDIAC_ARREST("cardiac_arrest", 4),
    VF("vf", 2),
    HEAVY_BLEEDING("heavy_bleeding", 3),
    BLEEDING("bleeding", 2),
    SELF_BLEEDING("self_bleeding", 2),
    LOW_BLOOD("low_blood", 3),
    UNCONSCIOUS("unconscious", 2);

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
