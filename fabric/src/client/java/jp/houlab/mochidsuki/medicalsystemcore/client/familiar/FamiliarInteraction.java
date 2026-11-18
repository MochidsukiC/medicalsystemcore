package jp.houlab.mochidsuki.medicalsystemcore.client.familiar;

import jp.houlab.mochidsuki.medicalsystemcore.network.ServerboundMountFamiliarPacket;
import jp.houlab.mochidsuki.medicalsystemcore.network.ServerboundOpenFamiliarMenuPacket;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3fc;

import java.util.Optional;

/**
 * 自分の使い魔への右クリック。使用キーの処理(Minecraft#startUseItem)の直前に MinecraftMixin から呼ばれる。
 * カメラから視線方向へのレイを、使い魔の root group の体の中心を中心とした一辺 {@link #BOX_SIZE} の AABB と判定し、
 * バニラの hitResult より近い(または MISS)なら、バニラの処理を止めて、スニーク中はバッグを開き、吹き出しが出ていればページを進め、
 * どちらでもなければ使い魔に乗る要求を送る(root のワールド座標つき)。
 */
public final class FamiliarInteraction {
    private static final double BOX_SIZE = 0.45;
    /** レイの長さ(ブロック)。使い魔は持ち主の近くにしかいないので十分。 */
    private static final double RAY_LENGTH = 6.0;

    /**
     * 使用キーを押し続けている間、startUseItem は数 tick ごとに繰り返し呼ばれる。
     * 1 回の押下で 1 回だけ動作させるため、キーが離されていた(= 新しい押下)時だけ true にする。
     */
    private static boolean armed = true;

    private FamiliarInteraction() {
    }

    /** tick の始めに、使用キーが離されていれば次の押下に備える。 */
    public static void onStartTick(Minecraft mc) {
        if (!mc.options.keyUse.isDown()) {
            armed = true;
        }
    }

    /** @return true ならバニラの使用処理を取り消す */
    public static boolean onUseKey(Minecraft mc) {
        if (mc.player == null || mc.level == null || mc.gui.screen() != null || !FamiliarClient.isPresent(mc.player)) {
            return false;
        }
        float partialTick = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        FamiliarClient.Placement placement = FamiliarClient.place(mc, mc.player, partialTick);
        if (placement == null) {
            return false;
        }

        Vec3 center = placement.rootBodyCenterWorld();
        AABB box = new AABB(center, center).inflate(BOX_SIZE / 2.0);
        Camera camera = mc.gameRenderer.mainCamera();
        Vec3 from = camera.position();
        Vector3fc forward = camera.forwardVector();
        Vec3 to = from.add(forward.x() * RAY_LENGTH, forward.y() * RAY_LENGTH, forward.z() * RAY_LENGTH);

        double distance;
        if (box.contains(from)) {
            distance = 0.0;
        } else {
            Optional<Vec3> hit = box.clip(from, to);
            if (hit.isEmpty()) {
                return false;
            }
            distance = from.distanceTo(hit.get());
        }

        HitResult vanilla = mc.hitResult;
        if (vanilla != null && vanilla.getType() != HitResult.Type.MISS && from.distanceTo(vanilla.getLocation()) <= distance) {
            return false;
        }

        if (armed) {
            armed = false;
            if (mc.player.isShiftKeyDown()) {
                ClientPlayNetworking.send(new ServerboundOpenFamiliarMenuPacket());
            } else if (FamiliarBubble.isShowing()) {
                FamiliarBubble.advance();
            } else {
                Vec3 root = placement.rootWorld();
                ClientPlayNetworking.send(new ServerboundMountFamiliarPacket(root.x, root.y, root.z));
            }
        }
        return true;
    }
}
