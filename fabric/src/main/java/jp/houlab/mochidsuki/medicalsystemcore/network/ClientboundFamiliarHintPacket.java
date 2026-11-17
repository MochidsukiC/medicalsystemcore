package jp.houlab.mochidsuki.medicalsystemcore.network;

import jp.houlab.mochidsuki.medicalsystemcore.Medicalsystemcore;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.List;

/**
 * サーバーから持ち主へ、使い魔のヒントを送る(持ち主にだけ送る)。
 * hintId は {@code FamiliarHint#id()}、args は文面の %1$s、%2$s に入る引数(患者名など)。
 */
public record ClientboundFamiliarHintPacket(String hintId, List<Component> args) implements CustomPacketPayload {

    public static final Type<ClientboundFamiliarHintPacket> TYPE =
            new Type<>(Medicalsystemcore.id("clientbound_familiar_hint"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ClientboundFamiliarHintPacket> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.STRING_UTF8, ClientboundFamiliarHintPacket::hintId,
                    ComponentSerialization.STREAM_CODEC.apply(ByteBufCodecs.list()), ClientboundFamiliarHintPacket::args,
                    ClientboundFamiliarHintPacket::new);

    @Override
    public Type<ClientboundFamiliarHintPacket> type() {
        return TYPE;
    }
}
