package io.wifi.starrailexpress.game.modes.funny;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class FakeSteveClassChangeTest {
    @Test
    void aLivingReplacedCivilianIsExcludedFromClassAndModifierChanges() {
        assertTrue(SREClassChangeGameMode.canChangeClass(true, false, false));
        assertFalse(SREClassChangeGameMode.canChangeClass(true, false, true));
        assertFalse(SREClassChangeGameMode.canChangeClass(true, true, false));
        assertFalse(SREClassChangeGameMode.canChangeClass(false, false, false));
    }

    @Test
    void thePeriodicScanAndTheTwoMinuteShuffleBothCheckPossessionBeforeChangingPlayers() throws Exception {
        var source = Files.readString(Path.of(
                "src/main/java/io/wifi/starrailexpress/game/modes/funny/SREClassChangeGameMode.java"));
        int scan = source.indexOf("FakeSteveDirector.isReplaced(player)", source.indexOf("void tickServerGameLoop("));
        assertTrue(scan >= 0 && scan < source.indexOf("replaceAutoResetDisabledPlayer(player,"));
        int shuffle = source.indexOf("FakeSteveDirector.isReplaced(player)", source.indexOf("void performRoleTransformation("));
        assertTrue(shuffle >= 0 && shuffle < source.indexOf("transformablePlayers.add(player)"));
    }
}
