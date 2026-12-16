package org.agmas.noellesroles.game.modifier;

import io.wifi.starrailexpress.api.RoleSkill;
import net.exmo.sre.meeting.network.MeetingSkipC2SPayload;
import net.exmo.sre.meeting.network.MeetingSpeakC2SPayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.agmas.noellesroles.packet.*;

import java.util.function.Predicate;

/** Opt in only player actions. State sync, game setup and settlement keep their normal receivers. */
public final class RiftActionReceiver {
    private RiftActionReceiver() {}

    public static <T extends CustomPacketPayload> void registerGlobalReceiver(
            CustomPacketPayload.Type<T> type, ServerPlayNetworking.PlayPayloadHandler<T> handler) {
        ServerPlayNetworking.registerGlobalReceiver(type,
                guarded(handler, context -> UnstablePersonModifier.blockAction(context.player())));
    }

    static <T extends CustomPacketPayload> ServerPlayNetworking.PlayPayloadHandler<T> guarded(
            ServerPlayNetworking.PlayPayloadHandler<T> handler, Predicate<ServerPlayNetworking.Context> blocked) {
        return (payload, context) -> {
            if (isCleanupOrSync(payload) || !blocked.test(context)) {
                handler.receive(payload, context);
            }
        };
    }

    // Some requests share their packet type with a cancellation or a read-only update.
    private static boolean isCleanupOrSync(CustomPacketPayload payload) {
        return switch (payload) {
            case UnifiedSkillInputC2SPacket input -> input.phase() == RoleSkill.Phase.RELEASE;
            case MeetingSpeakC2SPayload input -> !input.speaking();
            case MeetingSkipC2SPayload input -> !input.skip();
            case BroadcasterC2SPacket input -> input.onlySave();
            case ManipulatorControlInputC2SPacket input -> input.stop();
            case ScoutClimbC2SPacket input -> !input.start();
            case StalkerGazeC2SPacket input -> !input.gazing();
            case AdmirerGazeC2SPacket input -> !input.gazing();
            case PuppeteerC2SPacket input -> input.action() == PuppeteerC2SPacket.Action.RETURN_TO_BODY;
            case PostmanC2SPacket input -> input.action() == PostmanC2SPacket.Action.CANCEL;
            case CloneDoctorActionC2SPacket input -> input.returnToSelf();
            case StockActionC2SPacket input -> input.action() == 0; // Request snapshot
            case IdentityScannerRequestC2SPacket input -> !input.scan();
            case SpeakerC2SPacket input -> !input.playing();
            case Error404ActionC2SPacket input -> input.action() == Error404ActionC2SPacket.EXIT;
            case ConductorSelectDoorC2SPacket input -> input.pos() == null;
            default -> false;
        };
    }
}
