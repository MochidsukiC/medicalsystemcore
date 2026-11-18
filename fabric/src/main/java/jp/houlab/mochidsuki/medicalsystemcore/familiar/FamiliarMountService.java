package jp.houlab.mochidsuki.medicalsystemcore.familiar;

import jp.houlab.mochidsuki.medicalsystemcore.entity.FamiliarMountEntity;
import jp.houlab.mochidsuki.medicalsystemcore.entity.ModEntities;
import jp.houlab.mochidsuki.medicalsystemcore.network.ServerboundMountFamiliarPacket;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * 使い魔に乗る: 要求の検証と乗り物(FamiliarMountEntity)の生成、ログアウト時の後始末。
 */
public final class FamiliarMountService {
    /** クライアントが送る座標を信用する、プレイヤーからの最大距離(ブロック)。 */
    private static final double MAX_DISTANCE = 6.0;

    private FamiliarMountService() {
    }

    /** MOD 初期化で 1 回だけ呼ぶ。 */
    public static void register() {
        ServerPlayerEvents.LEAVE.register(FamiliarMountService::onPlayerLeave);
    }

    /**
     * ログアウトの時、PlayerList#remove の先頭(= プレイヤーデータの保存より前)で降ろして乗り物を消す。
     * 乗ったまま保存されると、プレイヤーデータに RootVehicle の殻(中身の無い Attach だけ)が書かれ、次のログインで警告が出る。
     */
    private static void onPlayerLeave(ServerPlayer player) {
        if (player.getVehicle() instanceof FamiliarMountEntity mount) {
            player.stopRiding();
            mount.discard();
        }
    }

    public static void handleMountRequest(ServerPlayer player, ServerboundMountFamiliarPacket request) {
        if (!player.isAlive() || player.isSpectator() || !FamiliarManager.isPresent(player) || player.isPassenger()) {
            return;
        }
        // 距離は「以内」を肯定形で判定する(NaN は false になり、プレイヤーの位置へ落ちる)
        Vec3 position = player.distanceToSqr(request.x(), request.y(), request.z()) <= MAX_DISTANCE * MAX_DISTANCE
                ? new Vec3(request.x(), request.y(), request.z())
                : player.position();

        ServerLevel level = player.level();
        FamiliarMountEntity mount = new FamiliarMountEntity(ModEntities.FAMILIAR_MOUNT, level);
        mount.snapTo(position.x, position.y, position.z, player.getYRot(), 0.0F);
        mount.setOwnerUuid(player.getUUID());
        if (!level.addFreshEntity(mount)) {
            return;
        }
        if (!player.startRiding(mount)) {
            mount.discard();
        }
    }
}
