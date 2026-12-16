package org.agmas.noellesroles.game.modifier;

import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class RoundModifierIntegrationTest {
    private static String source(String file) throws Exception {
        return Files.readString(Path.of("src/main/java", file + ".java"));
    }

    @Test
    void otherClientsReceiveTheRiftAndTheReportShortcutCannotStartAMeeting() throws Exception {
        assertTrue(source("org/agmas/noellesroles/init/ModEffects").contains("EffectBroadcastSync.register(UNSTABLE_SHIFT)"));
        String sync = source("org/agmas/noellesroles/init/EffectBroadcastSync");
        assertTrue(sync.contains("HiddenEffectBroadcaster.register(effect"));
        assertTrue(sync.contains("HiddenEffectBroadcaster.syncNow(player, effect)"));
        assertTrue(source("io/wifi/starrailexpress/network/traffic/HiddenEffectBroadcaster")
                .contains("PlayerLookup.tracking(subject)"));
        String prompt = source("net/exmo/sre/meeting/client/MeetingReportClientHandler");
        assertTrue(prompt.substring(prompt.indexOf("public static boolean canPromptBodyMeeting("))
                .contains("UnstablePersonModifier.isShifted(client.player)"));
        String manager = source("net/exmo/sre/meeting/MeetingManager");
        String report = manager.substring(manager.indexOf("public static boolean tryReportBody("));
        int guard = report.indexOf("UnstablePersonModifier.blockAction(reporter)");
        assertTrue(guard >= 0 && guard < report.indexOf("startMeeting(serverLevel, reporter, victim)"));
    }

    @Test
    void virusStaysHiddenUntilRevivalAndOnlyTheRevivedPlayersBodiesAreRemoved() throws Exception {
        String intro = source("org/agmas/noellesroles/client/screen/RoleIntroduceScreen");
        String ownModifiers = intro.substring(intro.indexOf("private boolean matchesModifierMode("));
        assertTrue(ownModifiers.contains("if (mod == NRModifiers.FAKE_STEVE_VIRUS)"));
        assertTrue(intro.contains("modifier == NRModifiers.FAKE_STEVE_VIRUS && self != null && owner.equals(self.getUUID())"));
        String director = source("org/agmas/noellesroles/game/fake_steve/FakeSteveDirector");
        String revive = director.substring(director.indexOf("private static void tickVirusRevivals("),
                director.indexOf("private static boolean humanNear("));
        int alive = revive.indexOf("if (!GameUtils.isPlayerAliveAndSurvival(player))");
        int clear = revive.indexOf("clearPlayerBodies(level, player)");
        int replacement = revive.indexOf("replace(player, ReplacementCause.VIRUS_REVIVAL)");
        assertTrue(revive.indexOf("GameUtils.revivePlayer(") < alive && alive < clear && clear < replacement);
        assertTrue(director.contains("player.getUUID().equals(body.getPlayerUuid())"));
        assertTrue(replacement < revive.indexOf("player.sendSystemMessage("));
    }
}
