package io.wifi.starrailexpress.game.data;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ModifierRotationTest {
    @Test
    void recordsDistinctAppearancesAcrossTransformationsAndRestarts() {
        var data = new ModifierRotationSavedData();
        data.advanceRound();
        data.markPlayed("a");
        data.markPlayed("b");
        data.markPlayed("a");
        assertEquals(1L, data.getCurrentRound());
        assertEquals(1, data.getTrack("a").playedCount);
        assertEquals(1, data.getTrack("b").playedCount);

        var restored = ModifierRotationSavedData.load(data.save(new CompoundTag(), null), null);
        restored.advanceRound();
        restored.markPlayed("b");
        assertEquals(2L, restored.getCurrentRound());
        assertEquals(2, restored.getTrack("b").playedCount);
        assertEquals(1L, restored.getTrack("a").lastPlayedRound);
    }

    @Test
    void disablingOrResettingCannotCreditAReplayToThePreviousRound() {
        var data = new ModifierRotationSavedData();
        data.advanceRound();
        data.markPlayed("a");
        data.setEnabled(false);
        data.advanceRound();
        data.setEnabled(true);
        data.markPlayed("b");
        assertEquals(1L, data.getCurrentRound());
        assertNull(data.getTrackOrNull("b"));
        data.resetAll();
        data.markPlayed("a");
        assertEquals(0L, data.getCurrentRound());
        assertNull(data.getTrackOrNull("a"));
    }

    @Test
    void modeEntryPointsKeepForcedAssignmentsAheadOfTheSpawnRoll() throws Exception {
        var modes = Path.of("src/main/java/io/wifi/starrailexpress/game/modes");
        String flagged = Files.readString(modes.resolve("funny/SREFlaggedRoleGameMode.java"));
        assertTrue(flagged.contains("assignModifiers(modifierCount, serverWorld"));
        assertFalse(flagged.contains("FORCED_MODDED_MODIFIER.clear()"));
        String classChange = Files.readString(modes.resolve("funny/SREClassChangeGameMode.java"));
        assertTrue(classChange.contains("gameWorldComponent, transformablePlayers, false)"));
        String murder = Files.readString(modes.resolve("SREMurderGameMode.java"));
        String loop = murder.substring(murder.indexOf("for (var mod : allModifiers)"));
        int disabled = loop.indexOf("SREDisableManager.isModifierDisabled(mod, serverWorld)");
        int forced = loop.indexOf("forcedPlayers.containsKey(mod)");
        assertTrue(disabled >= 0 && disabled < forced);
        assertTrue(forced < loop.indexOf("ModifierAssignments.drawLimit("));
        assertFalse(loop.substring(0, forced).contains("isModifierRotationEligible"));
    }
}
