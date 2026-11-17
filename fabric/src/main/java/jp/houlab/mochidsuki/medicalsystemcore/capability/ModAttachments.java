package jp.houlab.mochidsuki.medicalsystemcore.capability;

import jp.houlab.mochidsuki.medicalsystemcore.Medicalsystemcore;
import jp.houlab.mochidsuki.medicalsystemcore.familiar.FamiliarData;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.network.codec.ByteBufCodecs;

/**
 * Data Attachment の登録。Forge の PlayerMedicalDataProvider(capability)に相当する。
 *
 * <p>使い方: {@code player.getAttachedOrCreate(ModAttachments.MEDICAL_DATA)}。attachment は常に存在する。</p>
 *
 * <ul>
 *   <li>{@code copyOnDeath()} は付けない。死亡後のリスポーンでは引き継がず(初期値に戻る)、
 *       End からの帰還では Fabric API が AFTER_RESPAWN で全 attachment をコピーする(docs/fabric-26.2-api-mapping.md 2.1 節)。</li>
 *   <li>{@code syncWith} は付けない。現行の医療データは毎 tick その場で書き換えるため setAttached 経路の同期に乗らない。
 *       クライアントへの同期は ClientboundCoreStatsPacket が担う。</li>
 * </ul>
 */
public final class ModAttachments {
    private ModAttachments() {
    }

    public static final AttachmentType<PlayerMedicalData> MEDICAL_DATA = AttachmentRegistry.create(
            Medicalsystemcore.id("medical_data"),
            builder -> builder
                    .persistent(PlayerMedicalData.CODEC)
                    .initializer(PlayerMedicalData::new));

    /**
     * 使い魔の保存データ(27 スロットの収納・ヒント設定)。使い魔は不死身で、死んでも中身が残るので copyOnDeath。
     * クライアントには同期しない(メニューはサーバーから開く)。
     */
    public static final AttachmentType<FamiliarData> FAMILIAR_DATA = AttachmentRegistry.create(
            Medicalsystemcore.id("familiar_data"),
            builder -> builder
                    .persistent(FamiliarData.CODEC)
                    .copyOnDeath()
                    .initializer(FamiliarData::new));

    /**
     * 使い魔が今出ているか。保存しない。全クライアントへ同期する(同期は setAttached の時だけ送られるので、値が変わった時だけ setAttached する)。
     * 未設定(null)は「未同期」で、false(出ていない)とは区別する(FamiliarManager は未設定なら false でも必ず set する)。
     */
    public static final AttachmentType<Boolean> FAMILIAR_PRESENT = AttachmentRegistry.create(
            Medicalsystemcore.id("familiar_present"),
            builder -> builder.syncWith(ByteBufCodecs.BOOL, AttachmentSyncPredicate.all()));

    /** クラスのロード(= attachment の登録)を ModInitializer から確実に起こすための呼び出し口。 */
    public static void register() {
    }
}
