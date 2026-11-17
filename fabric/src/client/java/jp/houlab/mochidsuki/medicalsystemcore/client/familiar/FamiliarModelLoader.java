package jp.houlab.mochidsuki.medicalsystemcore.client.familiar;

import jp.houlab.mochidsuki.medicalsystemcore.Medicalsystemcore;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.fabric.api.resource.v1.reloader.SimpleReloadListener;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.PreparableReloadListener;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.Optional;

/**
 * クライアントのリソース再読み込みで familiar/fairy.json を読む。
 * 読み込みに失敗したらエラーログを出してモデルを無しにする(使い魔は描画されない。既定値で代用しない)。
 */
public final class FamiliarModelLoader extends SimpleReloadListener<Optional<FamiliarModel>> {
    private static final Identifier MODEL_ID = Medicalsystemcore.id("familiar/fairy.json");

    @Override
    protected Optional<FamiliarModel> prepare(PreparableReloadListener.SharedState state) {
        try (BufferedReader reader = state.resourceManager().getResourceOrThrow(MODEL_ID).openAsReader()) {
            return Optional.of(FamiliarModel.parse(reader));
        } catch (IOException | RuntimeException e) {
            // IOException: ファイルが無い・読めない。RuntimeException: JSON の形式が想定と違う(Gson の例外・検証の IllegalArgumentException)
            Medicalsystemcore.LOGGER.error("Failed to load the familiar model {}; the familiar will not be rendered", MODEL_ID, e);
            return Optional.empty();
        }
    }

    @Override
    protected void apply(Optional<FamiliarModel> model, PreparableReloadListener.SharedState state) {
        FamiliarClient.setModel(model.orElse(null));
    }

    public static void register() {
        ResourceLoader.get(PackType.CLIENT_RESOURCES)
                .registerReloadListener(Medicalsystemcore.id("familiar_model"), new FamiliarModelLoader());
    }
}
