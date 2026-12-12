package org.agmas.noellesroles.mixin.roles.vtuber;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import org.agmas.noellesroles.role.vtuber.VtuberRoleSupport;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ItemStack.class)
public abstract class VtuberWeaponUseMixin {
    @Inject(method = "useOn", at = @At("HEAD"), cancellable = true)
    private void noellesroles$checkWeaponOnBlock(UseOnContext context, CallbackInfoReturnable<InteractionResult> cir) {
        if (VtuberRoleSupport.blocksWeaponUse(context.getPlayer(), (ItemStack) (Object) this)) {
            cir.setReturnValue(InteractionResult.FAIL);
        }
    }

    @Inject(method = "interactLivingEntity", at = @At("HEAD"), cancellable = true)
    private void noellesroles$checkWeaponOnEntity(Player player, LivingEntity target, InteractionHand hand,
            CallbackInfoReturnable<InteractionResult> cir) {
        if (VtuberRoleSupport.blocksWeaponUse(player, (ItemStack) (Object) this)) {
            cir.setReturnValue(InteractionResult.FAIL);
        }
    }

    @Inject(method = "releaseUsing", at = @At("HEAD"), cancellable = true)
    private void noellesroles$checkChargedWeapon(Level level, LivingEntity user, int remaining, CallbackInfo ci) {
        if (user instanceof Player player && VtuberRoleSupport.blocksWeaponUse(player, (ItemStack) (Object) this)) {
            ci.cancel();
        }
    }
}
