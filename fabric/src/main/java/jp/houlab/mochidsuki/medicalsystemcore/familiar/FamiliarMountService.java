package jp.houlab.mochidsuki.medicalsystemcore.familiar;

import jp.houlab.mochidsuki.medicalsystemcore.entity.FamiliarMountEntity;
import jp.houlab.mochidsuki.medicalsystemcore.entity.ModEntities;
import jp.houlab.mochidsuki.medicalsystemcore.network.ServerboundMountFamiliarPacket;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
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
        // 使い魔の位置はクライアントだけが知っているので、送られた座標を検証してから使う。乗るとプレイヤーはその位置へ移るため、
        // 距離だけでなく「目から見えている」「ブロックに埋まっていない」も確かめ、満たさなければ乗せない(壁越しの移動を防ぐ)。
        // 距離は「以内」を肯定形で判定する(NaN は false になり、拒否される)
        Vec3 position = new Vec3(request.x(), request.y(), request.z());
        if (!(player.distanceToSqr(position) <= MAX_DISTANCE * MAX_DISTANCE)) {
            return;
        }
        ServerLevel level = player.level();
        BlockHitResult sight = level.clip(new ClipContext(player.getEyePosition(), position,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (sight.getType() != HitResult.Type.MISS) {
            return;
        }

        FamiliarMountEntity mount = new FamiliarMountEntity(ModEntities.FAMILIAR_MOUNT, level);
        mount.snapTo(position.x, position.y, position.z, player.getYRot(), 0.0F);
        if (!level.noCollision(mount)) {
            return;
        }
        mount.setOwnerUuid(player.getUUID());
        if (!level.addFreshEntity(mount)) {
            return;
        }
        if (!player.startRiding(mount)) {
            mount.discard();
        }
    }
}
