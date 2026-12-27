package org.agmas.noellesroles.role;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LastGaspTest {
    @Test void seventhNoticeBecomesEightAtExpiryAndNeverNineForOneDeath() {
        var queue = new LastGasp();
        var victim = UUID.randomUUID();
        var killer = UUID.randomUUID();
        var credits = new ArrayList<UUID>();
        int[] notices = {7};
        assertTrue(queue.begin(victim, 100, ignored -> {
            credits.add(killer);
            notices[0]++;
        }));
        assertFalse(queue.begin(victim, 110, ignored -> fail("duplicate attack")));
        assertTrue(queue.active(victim));
        for (long tick = 100; tick < 160; tick++) assertNull(queue.takeDue(victim, tick));
        assertTrue(credits.isEmpty());
        assertEquals(7, notices[0]);
        var finish = queue.takeDue(victim, 160);
        assertNotNull(finish);
        assertFalse(queue.active(victim));
        assertNull(queue.takeDue(victim, 160));
        finish.accept(null);
        assertNull(queue.takeDue(victim, 161));
        assertEquals(List.of(killer), credits);
        assertEquals(8, notices[0]);
    }

    @Test void playerResetForcedDeathAndGameEndCancelAnUnfinishedDelay() {
        var queue = new LastGasp();
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        assertTrue(queue.begin(first, 0, v -> fail()));
        assertTrue(queue.begin(second, 0, v -> fail()));
        queue.cancel(first);
        assertFalse(queue.active(first));
        assertTrue(queue.active(second));
        queue.clear();
        assertNull(queue.takeDue(first, 61));
        assertNull(queue.takeDue(second, 61));
    }

    @Test void delayComesAfterDefensesAndBeforeStatsBodyAndObserverEvents() throws Exception {
        var source = Path.of("src/main/java");
        var mode = Files.readString(source.resolve("io/wifi/starrailexpress/api/GameMode.java"));
        int defense = mode.indexOf("AfterShieldAllowPlayerDeathWithKiller.EVENT.invoker()");
        int defer = mode.indexOf("GameplayExtensionEvents.DEFER_PLAYER_DEATH.invoker()");
        int commit = mode.indexOf("private void commitDeath(");
        assertTrue(defense >= 0 && defer > defense && commit > defer);
        for (var call : List.of("SRE.REPLAY_MANAGER.recordPlayerKill(",
                "killerStats.incrementTotalKills()", "victimStats.incrementTotalDeaths()",
                "GameUtils.spawnBodyEntity(", "OnPlayerDeath.EVENT.invoker().onPlayerDeath(",
                "OnPlayerDeathWithKiller.EVENT.invoker().onPlayerDeath(")) {
            assertTrue(mode.indexOf(call) > commit, call);
        }
        var effects = Files.readString(source.resolve("org/agmas/noellesroles/role/ModifierEffects.java"));
        assertFalse(effects.contains("GameUtils.forceKillPlayer(player, true, null, deathReason)"));
    }

    @Test void anInterruptedNoticeCannotCancelTheDeathOrPreventTheNextPlayerFromFinishing() {
        var queue = new LastGasp();
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var deaths = new ArrayList<UUID>();
        assertTrue(queue.begin(first, 0, ignored -> {
            deaths.add(first);
            throw new IllegalStateException("listener failed after death");
        }));
        assertTrue(queue.begin(second, 0, ignored -> deaths.add(second)));
        queue.finishDue(first, 59, null, () -> fail("early"));
        assertTrue(deaths.isEmpty());
        queue.finishDue(first, 60, null, () -> { throw new IllegalStateException("interrupted notification"); });
        queue.finishDue(second, 60, null, () -> {});
        queue.finishDue(first, 61, null, () -> fail("repeated"));
        assertEquals(List.of(first, second), deaths);
    }
}
