package jp.houlab.mochidsuki.medicalsystemcore.client.mixin;

import jp.houlab.mochidsuki.medicalsystemcore.client.familiar.FamiliarInteraction;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 使用キー(右クリック)の処理の直前で、使い魔への右クリックを捕まえる。
 * 取り消すとバニラは rightClickDelay の設定も飛ばしてしまい、キーを押し続けている間は毎 tick この処理に入るので、
 * バニラと同じ値(4)をここで設定する。
 */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
    @Shadow
    private int rightClickDelay;

    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void medicalsystemcore$familiarUse(CallbackInfo ci) {
        if (FamiliarInteraction.onUseKey((Minecraft) (Object) this)) {
            this.rightClickDelay = 4;
            ci.cancel();
        }
    }
}
