package jp.houlab.mochidsuki.medicalsystemcore;

import jp.houlab.mochidsuki.medicalsystemcore.block.ModBlocks;
import jp.houlab.mochidsuki.medicalsystemcore.blockentity.ModBlockEntities;
import jp.houlab.mochidsuki.medicalsystemcore.capability.ModAttachments;
import jp.houlab.mochidsuki.medicalsystemcore.core.ConfigSyncHandler;
import jp.houlab.mochidsuki.medicalsystemcore.core.GiveUpGuard;
import jp.houlab.mochidsuki.medicalsystemcore.core.ModCreativeTabs;
import jp.houlab.mochidsuki.medicalsystemcore.core.ModDataComponents;
import jp.houlab.mochidsuki.medicalsystemcore.core.ModEvents;
import jp.houlab.mochidsuki.medicalsystemcore.event.CommandEventHandler;
import jp.houlab.mochidsuki.medicalsystemcore.event.StretcherPlacementHandler;
import jp.houlab.mochidsuki.medicalsystemcore.network.ServerboundPacketHandlers;
import jp.houlab.mochidsuki.medicalsystemcore.core.PendingHealManager;
import jp.houlab.mochidsuki.medicalsystemcore.core.PendingQteManager;
import jp.houlab.mochidsuki.medicalsystemcore.core.RevokedLicenseSavedData;
import jp.houlab.mochidsuki.medicalsystemcore.effect.ModEffects;
import jp.houlab.mochidsuki.medicalsystemcore.entity.ModEntities;
import jp.houlab.mochidsuki.medicalsystemcore.familiar.FamiliarHintService;
import jp.houlab.mochidsuki.medicalsystemcore.familiar.FamiliarManager;
import jp.houlab.mochidsuki.medicalsystemcore.familiar.FamiliarMountService;
import jp.houlab.mochidsuki.medicalsystemcore.item.ModItems;
import jp.houlab.mochidsuki.medicalsystemcore.menu.ModMenus;
import jp.houlab.mochidsuki.medicalsystemcore.network.ModPackets;
import net.fabricmc.api.ModInitializer;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class Medicalsystemcore implements ModInitializer {
	public static final String MODID = "medicalsystemcore";
	public static final Logger LOGGER = LoggerFactory.getLogger(MODID);

	/** 本 MOD の名前空間の Identifier を作る。 */
	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MODID, path);
	}

	@Override
	public void onInitialize() {
		// 段 1: attachment・data component・effect の登録(各ホルダのクラスロードで登録される)
		ModAttachments.register();
		ModDataComponents.register();
		ModEffects.register();

		// 段 2: ブロック → BlockEntityType → アイテム → エンティティ型 → メニュー型 → クリエイティブタブ の順に登録する
		// (ブロックのアイテムも BlockEntityType も、ブロックの登録後でなければならない)
		ModBlocks.register();
		ModBlockEntities.register();
		ModItems.register();
		ModEntities.register();
		ModMenus.register();
		ModCreativeTabs.register();

		// 全 payload の型登録(送受信の両側で必要)
		ModPackets.register();

		// 設定の読込(SERVER_STARTING)と同期(JOIN・設定変更時)
		ConfigSyncHandler.register();
		// ログイン時の失効リスト送信
		RevokedLicenseSavedData.register();
		// メモリ上の記録(ログアウト・サーバー停止で破棄)
		GiveUpGuard.register();
		PendingHealManager.register();
		PendingQteManager.register();
		// 使い魔(FamiliarManager が present を更新してから FamiliarHintService が走るよう、この順で登録する)
		FamiliarManager.register();
		FamiliarHintService.register();
		FamiliarMountService.register();

		// 段 3: サーバーロジック。意識不明ガード(ModEvents)の UseBlockCallback は、ストレッチャー設置より先に登録すること
		ServerboundPacketHandlers.register();
		ModEvents.register();
		StretcherPlacementHandler.register();
		CommandEventHandler.register();

		LOGGER.info("MedicalSystemCore initialized");
	}
}
