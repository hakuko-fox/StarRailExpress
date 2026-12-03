package org.agmas.noellesroles.mixin.client.general;

import net.minecraft.client.Minecraft;
import org.agmas.noellesroles.game.modifier.UnstablePersonModifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Minecraft.class, priority = 1500)
public abstract class UnstableShiftClientInputMixin {
    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void noellesroles$blockAttack(CallbackInfoReturnable<Boolean> cir) {
        if (UnstablePersonModifier.blockAction(Minecraft.getInstance().player)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = {"startUseItem", "pickBlock"}, at = @At("HEAD"), cancellable = true)
    private void noellesroles$blockUse(CallbackInfo ci) {
        if (UnstablePersonModifier.blockAction(Minecraft.getInstance().player)) {
            ci.cancel();
        }
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void noellesroles$blockMining(boolean attacking, CallbackInfo ci) {
        if (attacking && UnstablePersonModifier.blockAction(Minecraft.getInstance().player)) {
            Minecraft.getInstance().gameMode.stopDestroyBlock();
            ci.cancel();
        }
    }
}
