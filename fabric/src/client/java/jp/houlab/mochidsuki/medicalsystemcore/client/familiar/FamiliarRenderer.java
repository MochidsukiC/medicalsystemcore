package jp.houlab.mochidsuki.medicalsystemcore.client.familiar;

import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.List;

/**
 * 使い魔の描画(モデル・吹き出し)。ワールド描画でエンティティを submit し終えた後(LevelRenderEvents.COLLECT_SUBMITS)に、
 * 同じ SubmitNodeCollector へ積む。submit のジオメトリは後で実行されるので、各フレームで姿勢のスナップショット
 * (行列の配列)を作って渡す。
 */
public final class FamiliarRenderer {
    /** 吹き出しの本文の折り返し幅(px。スケール前)。 */
    private static final int BUBBLE_WRAP_WIDTH = 100;
    /** 吹き出し 1px のワールドでの大きさ(ブロック)。 */
    private static final float BUBBLE_SCALE = 0.016f;
    /** 吹き出しの下端を root からどれだけ上に置くか(ブロック)。 */
    private static final float BUBBLE_RISE = 0.45f;
    private static final int BUBBLE_BACKGROUND = 0xC0101820;
    private static final int LINE_HEIGHT = 10;
    private static final int PADDING = 3;

    private FamiliarRenderer() {
    }

    public static void register() {
        LevelRenderEvents.COLLECT_SUBMITS.register(FamiliarRenderer::collect);
    }

    private static void collect(LevelRenderContext context) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || FamiliarClient.model() == null) {
            return;
        }
        float partialTick = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        FamiliarClient.retainPlayersOf(level);

        CameraRenderState camera = context.levelState().cameraRenderState;
        PoseStack poseStack = context.poseStack();
        SubmitNodeCollector collector = context.submitNodeCollector();

        for (Player player : level.players()) {
            // 位置・状態は不可視でも進める(不可視が解けた時に姿勢が飛ばないように)
            FamiliarClient.Placement placement = FamiliarClient.place(mc, player, partialTick);
            if (placement == null || player.isInvisible()) {
                continue;
            }
            submitModel(level, camera, poseStack, collector, placement);
            if (player == mc.player && FamiliarBubble.isShowing()) {
                submitBubble(mc, camera, poseStack, collector, placement);
            }
        }
    }

    private static void submitModel(ClientLevel level, CameraRenderState camera, PoseStack poseStack,
                                    SubmitNodeCollector collector, FamiliarClient.Placement placement) {
        Vec3 origin = placement.origin();
        int light = lightAt(level, placement.rootWorld());

        poseStack.pushPose();
        poseStack.translate(origin.x - camera.pos.x, origin.y - camera.pos.y, origin.z - camera.pos.z);
        submitGeometry(poseStack, collector, placement.model(), placement.groups(), light);
        poseStack.popPose();
    }

    /**
     * モデルの面を、材質ごとの描画タイプ(cutout / translucent)で積む。poseStack の原点が使い魔のワールド位置(カメラ基準)であること。
     * 追従する使い魔(この FamiliarRenderer)と、乗り物のレンダラー(FamiliarMountRenderer)の共通の描画。
     */
    static void submitGeometry(PoseStack poseStack, SubmitNodeCollector collector, FamiliarModel model, Matrix4f[] groups, int light) {
        for (int m = 0; m < model.materials().size(); m++) {
            List<FamiliarModel.Quad> quads = model.quadsOf(m);
            if (quads.isEmpty()) {
                continue;
            }
            FamiliarModel.Material material = model.materials().get(m);
            RenderType renderType = material.translucent()
                    ? RenderTypes.entityTranslucent(material.texture())
                    : RenderTypes.entityCutout(material.texture());
            collector.submitCustomGeometry(poseStack, renderType, (pose, buffer) -> {
                Vector3f position = new Vector3f();
                Vector3f normal = new Vector3f();
                Matrix3f normalMatrix = new Matrix3f();
                for (FamiliarModel.Quad quad : quads) {
                    Matrix4f group = groups[quad.group()];
                    group.normal(normalMatrix);
                    normalMatrix.transform(quad.nx(), quad.ny(), quad.nz(), normal).normalize();
                    float[] v = quad.vertices();
                    for (int i = 0; i < 4; i++) {
                        int o = i * 5;
                        group.transformPosition(v[o], v[o + 1], v[o + 2], position);
                        buffer.addVertex(pose, position.x(), position.y(), position.z())
                                .setColor(-1)
                                .setUv(v[o + 3], v[o + 4])
                                .setOverlay(OverlayTexture.NO_OVERLAY)
                                .setLight(light)
                                .setNormal(pose, normal.x(), normal.y(), normal.z());
                    }
                }
            });
        }
    }

    /** 使い魔の位置の明るさ。 */
    private static int lightAt(ClientLevel level, Vec3 position) {
        BlockPos pos = BlockPos.containing(position);
        return LightCoordsUtil.pack(level.getBrightness(LightLayer.BLOCK, pos), level.getBrightness(LightLayer.SKY, pos));
    }

    /** 使い魔の root の少し上に、カメラを向く板として吹き出しを描く。右下に「p/N ▶」。 */
    private static void submitBubble(Minecraft mc, CameraRenderState camera, PoseStack poseStack,
                                     SubmitNodeCollector collector, FamiliarClient.Placement placement) {
        Component text = FamiliarBubble.currentText();
        if (text == null) {
            return;
        }
        Font font = mc.font;
        List<FormattedCharSequence> lines = font.split(text, BUBBLE_WRAP_WIDTH);
        Component footer = FamiliarBubble.pageLabel();
        int footerWidth = font.width(footer);
        int textWidth = footerWidth;
        for (FormattedCharSequence line : lines) {
            textWidth = Math.max(textWidth, font.width(line));
        }
        // 板の範囲(原点は下端中央。y は下向きが正)
        int left = -textWidth / 2 - PADDING;
        int right = left + textWidth + PADDING * 2;
        int top = -(lines.size() * LINE_HEIGHT + LINE_HEIGHT + PADDING * 2);
        int bottom = 0;

        Vec3 origin = placement.origin();
        var rootOffset = placement.rootOffset();
        poseStack.pushPose();
        poseStack.translate(origin.x - camera.pos.x + rootOffset.x(),
                origin.y - camera.pos.y + rootOffset.y() + BUBBLE_RISE,
                origin.z - camera.pos.z + rootOffset.z());
        poseStack.mulPose(camera.orientation);
        poseStack.scale(BUBBLE_SCALE, -BUBBLE_SCALE, BUBBLE_SCALE);

        // 背景(文字の後ろ。text_background は半透明)。DisplayRenderer と同じ頂点の並び
        collector.submitCustomGeometry(poseStack, RenderTypes.textBackground(), (pose, buffer) -> {
            float z = -0.01f;
            buffer.addVertex(pose, left, top, z).setColor(BUBBLE_BACKGROUND).setLight(LightCoordsUtil.FULL_BRIGHT);
            buffer.addVertex(pose, left, bottom, z).setColor(BUBBLE_BACKGROUND).setLight(LightCoordsUtil.FULL_BRIGHT);
            buffer.addVertex(pose, right, bottom, z).setColor(BUBBLE_BACKGROUND).setLight(LightCoordsUtil.FULL_BRIGHT);
            buffer.addVertex(pose, right, top, z).setColor(BUBBLE_BACKGROUND).setLight(LightCoordsUtil.FULL_BRIGHT);
        });

        OrderedSubmitNodeCollector textCollector = collector.order(1);
        float y = top + PADDING;
        for (FormattedCharSequence line : lines) {
            textCollector.submitText(poseStack, -textWidth / 2f, y, line, false, Font.DisplayMode.POLYGON_OFFSET,
                    LightCoordsUtil.FULL_BRIGHT, 0xFFFFFFFF, 0, 0);
            y += LINE_HEIGHT;
        }
        textCollector.submitText(poseStack, textWidth / 2f - footerWidth, bottom - PADDING - font.lineHeight,
                footer.getVisualOrderText(), false, Font.DisplayMode.POLYGON_OFFSET,
                LightCoordsUtil.FULL_BRIGHT, 0xFFFFC0FF, 0, 0);
        poseStack.popPose();
    }
}
