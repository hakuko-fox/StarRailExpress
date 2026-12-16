package org.agmas.noellesroles.game.roles.vtuber;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Wiring that normally requires a connected Minecraft client and server. */
class VtuberRoleInteractionWiringTest {
    private static final Path MAIN = Path.of("src/main/java");
    private static final Path ROLES = MAIN.resolve("org/agmas/noellesroles");

    @Test
    void kanaUsesTheAbilityKeyWithoutAnInventoryTargetList() throws IOException {
        String screens = Files.readString(ROLES.resolve("client/rolescreen/RoleScreenRegister.java"));
        String kana = Files.readString(ROLES.resolve("role/vtuber/KanaRole.java"));
        assertFalse(screens.contains("ModRoles.KANA."));
        assertTrue(kana.contains("RoleSkill.register(ModRoles.KANA,"));
    }

    @Test
    void xianmiaoInstinctChecksTheVisibilityOfTheTrackedPlayer() throws IOException {
        String handlers = Files.readString(ROLES.resolve("client/RoleInstinctRegister.java"));
        int start = handlers.indexOf("TARGET_HIGHLIGHT_EVENT.register(ModRoles.XIANMIAO_ID");
        assertTrue(start >= 0);
        String handler = handlers.substring(start, handlers.indexOf(");", start));
        assertTrue(handler.contains("player.isInvisible()"));
        assertTrue(handler.contains("TrueFalseAndCustomResult.disallow()"));
    }

    @Test
    void disconnectSettlesTheSameExamAsClosingTheScreen() throws IOException {
        String role = Files.readString(ROLES.resolve("role/vtuber/MaolunRole.java"));
        assertTrue(Pattern.compile("DISCONNECT\\.register\\(\\(handler, server\\) ->\\s*"
                + "finishMaolunChallenge\\(handler\\.getPlayer\\(\\), false, false\\)").matcher(role).find());
        assertFalse(role.contains("MAOLUN_CHALLENGES.remove(targetUuid)"),
                "The tick loop must not discard an exam without settling it");
        int finish = role.indexOf("boolean notifyTarget)");
        int cleanup = role.indexOf("clearMaolunChallengeEffects(target);", finish);
        assertTrue(finish >= 0 && cleanup > finish && cleanup < role.indexOf("if (notifyTarget)", finish));
        assertTrue(role.indexOf("MaolunMathSession.settle(MAOLUN_FAILURES, target.getUUID(), canContinueExam(target)", cleanup) > cleanup);
    }

    @Test
    void hittingATrainDummyStillRunsThePlayerMissCheck() throws IOException {
        String sniper = Files.readString(MAIN.resolve("io/wifi/starrailexpress/network/original/SniperShootPayload.java"));
        int hitDummy = sniper.indexOf("TrainDummyCombat.applyLethal(dummy, player,");
        int hitPlayer = sniper.indexOf("if (hitEntity instanceof Player target", hitDummy);
        assertTrue(hitDummy >= 0 && hitPlayer > hitDummy);
        String afterDummy = sniper.substring(sniper.indexOf(';', hitDummy) + 1, hitPlayer);
        assertEquals("}", afterDummy.trim(), "A dummy hit must fall through to the separate player check");
        assertTrue(sniper.indexOf("ZORA_MISSES.merge", hitPlayer) > hitPlayer);
    }
}
