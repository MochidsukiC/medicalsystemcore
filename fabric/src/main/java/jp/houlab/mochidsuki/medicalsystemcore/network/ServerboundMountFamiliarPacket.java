package jp.houlab.mochidsuki.medicalsystemcore.network;

import jp.houlab.mochidsuki.medicalsystemcore.Medicalsystemcore;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * クライアントからサーバーへ、使い魔に乗るよう要求する。x/y/z はクライアントが描いている使い魔の root のワールド座標。
 * サーバーは検証してから(近い・目から見えている・ブロックに埋まっていない。満たさなければ乗せない)乗り物を生成する。受信ハンドラは ServerboundPacketHandlers。
 */
public record ServerboundMountFamiliarPacket(double x, double y, double z) implements CustomPacketPayload {

    public static final Type<ServerboundMountFamiliarPacket> TYPE =
            new Type<>(Medicalsystemcore.id("serverbound_mount_familiar"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ServerboundMountFamiliarPacket> STREAM_CODEC =
            CustomPacketPayload.codec(ServerboundMountFamiliarPacket::write, ServerboundMountFamiliarPacket::read);

    private static ServerboundMountFamiliarPacket read(FriendlyByteBuf buf) {
        return new ServerboundMountFamiliarPacket(buf.readDouble(), buf.readDouble(), buf.readDouble());
    }

    private void write(FriendlyByteBuf buf) {
        buf.writeDouble(this.x);
        buf.writeDouble(this.y);
        buf.writeDouble(this.z);
    }

    @Override
    public Type<ServerboundMountFamiliarPacket> type() {
        return TYPE;
    }
}
