package org.agmas.noellesroles.mixin;

import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.player.Player;
import org.agmas.noellesroles.game.modifier.UnstablePersonModifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin({ItemEntity.class, ExperienceOrb.class})
public abstract class UnstableShiftItemPickupMixin {
    @Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
    private void noellesroles$blockPickup(Player player, CallbackInfo ci) {
        if (UnstablePersonModifier.blockAction(player)) {
            ci.cancel();
        }
    }
}
