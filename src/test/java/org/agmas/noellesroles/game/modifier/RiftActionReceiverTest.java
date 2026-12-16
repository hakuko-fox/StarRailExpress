package org.agmas.noellesroles.game.modifier;

import io.wifi.starrailexpress.api.RoleSkill;
import net.exmo.sre.meeting.network.MeetingSkipC2SPayload;
import net.exmo.sre.meeting.network.MeetingSpeakC2SPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.agmas.noellesroles.packet.*;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RiftActionReceiverTest {
    @Test
    void enteringAndLeavingRiftChangesDispatchBeforeAnyActionRuns() {
        var shifted = new AtomicBoolean(false);
        var received = new ArrayList<CustomPacketPayload>();
        var handler = RiftActionReceiver.<CustomPacketPayload>guarded(
                (payload, context) -> received.add(payload), context -> shifted.get());
        var press = new UnifiedSkillInputC2SPacket(0, RoleSkill.Phase.PRESS, null);
        var release = new UnifiedSkillInputC2SPacket(0, RoleSkill.Phase.RELEASE, null);
        var actions = List.<CustomPacketPayload>of(press,
                new UnifiedSkillInputC2SPacket(0, RoleSkill.Phase.PRESS, UUID.randomUUID(), true),
                new UnifiedSkillInputC2SPacket(0, RoleSkill.Phase.HOLD, null),
                new UnifiedSkillSelectC2SPacket(1), new TryThrowItemPacket(),
                new BroadcasterC2SPacket("live", false), new TelegrapherC2SPacket("message"),
                new ManipulatorControlInputC2SPacket(1, 0, 0, false),
                new MeetingSpeakC2SPayload(true), new MeetingSkipC2SPayload(true));

        handler.receive(press, null);
        shifted.set(true);
        actions.forEach(payload -> handler.receive(payload, null));
        handler.receive(release, null);
        assertEquals(List.of(press, release), received);

        received.clear();
        shifted.set(false);
        actions.forEach(payload -> handler.receive(payload, null));
        assertEquals(actions, received);
    }

    @Test
    void draftAndStopRequestsReachHandlersWithoutBlockedActionNotices() {
        var received = new ArrayList<CustomPacketPayload>();
        var blocked = new ArrayList<Boolean>();
        var handler = RiftActionReceiver.<CustomPacketPayload>guarded(
                (payload, context) -> received.add(payload), context -> blocked.add(true));
        var cleanup = List.<CustomPacketPayload>of(
                new UnifiedSkillInputC2SPacket(0, RoleSkill.Phase.RELEASE, null),
                new BroadcasterC2SPacket("draft", true),
                new ManipulatorControlInputC2SPacket(0, 0, 0, true),
                new StalkerGazeC2SPacket(false), new ScoutClimbC2SPacket(false, 0, 0, 0),
                new MeetingSpeakC2SPayload(false), new MeetingSkipC2SPayload(false));
        cleanup.forEach(payload -> handler.receive(payload, null));
        assertEquals(cleanup, received);
        assertTrue(blocked.isEmpty());
    }
}
