package io.wifi.starrailexpress.vtuberstore;

import io.wifi.starrailexpress.cca.SREGameRoundEndComponent.CustomWinner;
import io.wifi.starrailexpress.game.GameUtils.WinStatus;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RoundSettlementRegressionTest {
    private static final String SRE = "io/wifi/starrailexpress/";
    private static final String MODES = "org/agmas/noellesroles/game/modes/";

    private static String source(String relative) throws Exception {
        return Files.readString(Path.of("src/main/java", relative + ".java"));
    }

    @Test
    void tournamentRecordsParticipantsBeforeFadeAndOnlyTheSurvivorWins() throws Exception {
        String finish = source(MODES + "rival_blades_tournament/RivalBladesTournamentGameMode");
        int winner = finish.indexOf("roundEnd.CustomWinnerPlayers.add(winner.getUUID())");
        int rows = finish.indexOf("roundEnd.setRoundEndData(level.players()", winner);
        int stop = finish.indexOf("GameUtils.stopGame(level)", winner);
        assertTrue(winner >= 0 && rows > winner && stop > rows);
        UUID alive = UUID.randomUUID(), dead = UUID.randomUUID(), observer = UUID.randomUUID();
        var round = new VtuberStoreManager.RewardRound(UUID.randomUUID(), Set.of(alive, dead));
        var rates = new VtuberStoreConfig.Rewards();
        int total = List.of(alive, dead, observer).stream()
                .filter(id -> round.canReward(id, WinStatus.CUSTOM_COMPONENT))
                .mapToInt(id -> rates.amountForRound(id.equals(alive), !id.equals(dead))).sum();
        assertEquals(7, total);
    }

    @Test
    void rouletteAndThiefAwardSurvivorOnlyEvenWhenPlayersShareTheRole() throws Exception {
        UUID winner = UUID.randomUUID();
        for (String mode : List.of("SREDevilRouletteGameMode", "SREThiefWarGameMode")) {
            String src = source(SRE + "game/modes/funny/" + mode);
            assertTrue(src.contains("RoleUtils.individualWinnerWin("), mode);
            assertTrue(src.contains("lastSurvivor.getUUID()"), mode);
            assertFalse(src.contains("RoleUtils.customWinnerWin("), mode);
            String role = mode.contains("Thief") ? "thief" : "dirt";
            var result = new CustomWinner(role, winner);
            var rates = new VtuberStoreConfig.Rewards();
            assertEquals(6, rates.amountForRound(result.matches(role, winner), true));
            assertEquals(1, rates.amountForRound(result.matches(role, UUID.randomUUID()), false));
        }
    }

    @Test
    void disconnectDuringFadePreservesResultBeforeAnyForcedDeath() throws Exception {
        String discard = source(SRE + "mixin/server/PlayerDiscard");
        int fade = discard.indexOf("GameStatus.STOPPING");
        int capture = discard.indexOf("captureLeavingResult", fade);
        int forcedDeath = discard.indexOf("GameUtils.forceKillPlayer", capture);
        assertTrue(fade >= 0 && capture > fade && forcedDeath > capture);
        assertTrue(discard.substring(capture, forcedDeath).contains("return;"));
        String component = source(SRE + "cca/SREGameRoundEndComponent");
        assertTrue(component.contains("game.getGameMode().isPlayerWinning("));
        assertTrue(component.contains("detail.setHasWin("));
    }

    @Test
    void voidReportIsPreservedWithoutPayoutOrLossAndNormalStatsAreNotDuplicated() throws Exception {
        String echo = source(MODES + "echo/result/EchoResultAdapter");
        assertTrue(echo.contains("snapshot.outcome() == EchoResultSnapshot.Outcome.VOID"));
        String lifecycle = source(SRE + "game/GameLifecycle");
        assertTrue(lifecycle.contains("!gameComponent.getGameMode().shouldRecordWinStats()"));
        assertTrue(lifecycle.contains("!gameComponent.getGameMode().shouldRecordParticipationStats()"));
        assertTrue(lifecycle.contains("!roundEnd.isVoided()"));
        String mode = source(MODES + "echo/EchoGameMode");
        assertTrue(mode.contains("allowsFallbackPlayerStats() { return false; }"));
        assertEquals(2, lifecycle.lines().filter(line -> line.contains(".allowsFallbackPlayerStats()")).count());
        assertTrue(source(MODES + "echo/runtime/EchoMatch").contains("EchoMatchReportStore.save("));
        String store = source(SRE + "vtuberstore/VtuberStoreManager");
        int cleanup = store.indexOf("ACTIVE_ROUNDS.remove(world.dimension())");
        int skip = store.indexOf("roundEnd.isVoided()", cleanup);
        assertTrue(cleanup >= 0 && skip > cleanup && skip < store.indexOf("pending.add(", cleanup));
    }
}
