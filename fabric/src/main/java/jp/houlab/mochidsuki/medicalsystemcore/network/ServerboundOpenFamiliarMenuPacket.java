package jp.houlab.mochidsuki.medicalsystemcore.network;

import jp.houlab.mochidsuki.medicalsystemcore.Medicalsystemcore;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** クライアントからサーバーへ、使い魔のバッグを開くよう要求する。中身なし。受信ハンドラは ServerboundPacketHandlers。 */
public record ServerboundOpenFamiliarMenuPacket() implements CustomPacketPayload {

    public static final Type<ServerboundOpenFamiliarMenuPacket> TYPE =
            new Type<>(Medicalsystemcore.id("serverbound_open_familiar_menu"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ServerboundOpenFamiliarMenuPacket> STREAM_CODEC =
            StreamCodec.unit(new ServerboundOpenFamiliarMenuPacket());

    @Override
    public Type<ServerboundOpenFamiliarMenuPacket> type() {
        return TYPE;
    }
}
