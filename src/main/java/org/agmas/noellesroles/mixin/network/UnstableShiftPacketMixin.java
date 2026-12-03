package org.agmas.noellesroles.mixin.network;

import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.agmas.noellesroles.game.modifier.UnstablePersonModifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 在方块、实体和容器处理之前阻止裂缝中的玩家操作。 */
@Mixin(value = ServerGamePacketListenerImpl.class, priority = 1500)
public abstract class UnstableShiftPacketMixin {
    @Shadow public ServerPlayer player;
    @Shadow public abstract void ackBlockChangesUpTo(int sequence);

    @Inject(method = "handleUseItemOn", at = @At("HEAD"), cancellable = true)
    private void noellesroles$blockSceneUse(ServerboundUseItemOnPacket packet, CallbackInfo ci) {
        PacketUtils.ensureRunningOnSameThread(packet, (ServerGamePacketListenerImpl) (Object) this, player.serverLevel());
        noellesroles$blockPrediction(packet.getSequence(), ci);
    }

    @Inject(method = "handleUseItem", at = @At("HEAD"), cancellable = true)
    private void noellesroles$blockItemUse(ServerboundUseItemPacket packet, CallbackInfo ci) {
        PacketUtils.ensureRunningOnSameThread(packet, (ServerGamePacketListenerImpl) (Object) this, player.serverLevel());
        noellesroles$blockPrediction(packet.getSequence(), ci);
    }

    @Inject(method = "handlePlayerAction", at = @At("HEAD"), cancellable = true)
    private void noellesroles$blockPlayerAction(ServerboundPlayerActionPacket packet, CallbackInfo ci) {
        PacketUtils.ensureRunningOnSameThread(packet, (ServerGamePacketListenerImpl) (Object) this, player.serverLevel());
        noellesroles$blockPrediction(packet.getSequence(), ci);
    }

    @Inject(method = "handleAnimate", at = @At("HEAD"), cancellable = true)
    private void noellesroles$blockSwing(ServerboundSwingPacket packet, CallbackInfo ci) {
        PacketUtils.ensureRunningOnSameThread(packet, (ServerGamePacketListenerImpl) (Object) this, player.serverLevel());
        if (noellesroles$blocked()) {
            ci.cancel();
        }
    }

    @Inject(method = "handleSetCarriedItem", at = @At("HEAD"), cancellable = true)
    private void noellesroles$blockHotbarSwitch(CallbackInfo ci) {
        if (noellesroles$blocked()) {
            player.connection.send(new ClientboundSetCarriedItemPacket(player.getInventory().selected));
            ci.cancel();
        }
    }

    @Inject(method = {"handleInteract", "handlePickItem",
            "handleContainerClick", "handleContainerButtonClick", "handleContainerSlotStateChanged",
            "handlePlaceRecipe", "handleSetCreativeModeSlot", "handleEditBook", "handleSignUpdate"},
            at = @At("HEAD"), cancellable = true)
    private void noellesroles$blockInteraction(CallbackInfo ci) {
        if (noellesroles$blocked()) {
            player.containerMenu.sendAllDataToRemote();
            ci.cancel();
        }
    }

    @Inject(method = {"performUnsignedChatCommand", "performSignedChatCommand"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/commands/Commands;performCommand(Lcom/mojang/brigadier/ParseResults;Ljava/lang/String;)V"),
            cancellable = true)
    private void noellesroles$blockChatCommand(CallbackInfo ci) {
        if (UnstablePersonModifier.blockAction(player)) {
            ci.cancel();
        }
    }

    @Unique
    private void noellesroles$blockPrediction(int sequence, CallbackInfo ci) {
        if (noellesroles$blocked()) {
            ackBlockChangesUpTo(sequence);
            player.containerMenu.sendAllDataToRemote();
            ci.cancel();
        }
    }

    @Unique
    private boolean noellesroles$blocked() {
        // 原版会在主线程重新处理收到的封包。
        return player.serverLevel().getServer().isSameThread() && UnstablePersonModifier.blockAction(player);
    }
}
