package org.agmas.noellesroles.role.vtuber;

import io.wifi.starrailexpress.api.NormalRole;
import io.wifi.starrailexpress.api.RoleTeam;
import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.api.SRERole.MoodType;
import io.wifi.starrailexpress.cca.SREGameRoundEndComponent.CustomWinner;
import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.agmas.noellesroles.role.vtuber.ShenwuBingfengRole.ShenwuDamageGroup;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VtuberSoloVictoryTest {
    private final UUID claimant = UUID.randomUUID();
    private final UUID sameRole = UUID.randomUUID();

    @Test void eachSoloRoleSettlesOnlyItsClaimantEvenIfAnotherCopyIsCheckedFirst() {
        for (var role : List.of(
                new SeptemberOneRole(id("nine_one"), 0, false, false, MoodType.NONE, 100, false),
                new ShenwuBingfengRole(id("kamikiri_ice"), 0, false, false, MoodType.REAL, 100, false),
                new MaolunRole(id("meowlen"), 0, false, false, MoodType.REAL, 100, false))) {
            String path = role.identifier().getPath();
            CustomWinner winner = role.winnerFor(claimant);
            assertFalse(winner.matches(path, sameRole), path);
            assertTrue(winner.matches(path, claimant), path);
            assertFalse(winner.matches("other", claimant), path);
            assertFalse(winner.matches(path, sameRole), path);
            CompoundTag tag = new CompoundTag();
            winner.write(tag);
            assertEquals(winner, CustomWinner.read(tag), path);
        }
    }

    @Test void roleWideWinsAndLegacyDataWithoutAPlayerIdStillShareVictory() {
        CompoundTag tag = new CompoundTag();
        tag.putString("winner_id", "godfather");
        CustomWinner shared = CustomWinner.read(tag);
        assertTrue(shared.matches("godfather", claimant));
        assertTrue(shared.matches("godfather", sameRole));
        assertFalse(shared.matches("other", claimant));
        new CustomWinner("nine_one", claimant).write(tag);
        shared.write(tag);
        assertEquals(shared, CustomWinner.read(tag));
    }

    @Test void maolunDoesNotCountSelfDeadPlayersOrPlayersExcludedFromIndependentWins() {
        Player self = new Player(true, false, RoleTeam.NEUTRAL);
        Player dead = new Player(false, false, RoleTeam.SHERIFF);
        Player excluded = new Player(true, true, RoleTeam.NEUTRAL);
        assertFalse(VtuberSoloWinnerRole.hasOtherSurvivor(self, List.of(self, dead, excluded),
                Player::alive, Player::excluded, other -> true));
        Player rival = new Player(true, false, RoleTeam.NEUTRAL);
        assertTrue(VtuberSoloWinnerRole.hasOtherSurvivor(self, List.of(self, rival),
                Player::alive, Player::excluded, other -> true));
    }

    @Test void shenwuUsesTheCopiesRealCampAndIgnoresExcludedSurvivors() {
        Player self = new Player(true, false, RoleTeam.NEUTRAL);
        Player copiedSheriff = new Player(true, false, RoleTeam.KILLER);
        Player excluded = new Player(true, true, RoleTeam.NEUTRAL);
        Player sheriff = new Player(true, false, RoleTeam.SHERIFF);
        Player civilian = new Player(true, false, RoleTeam.CIVILIAN);
        assertEquals(ShenwuDamageGroup.KILLER, ShenwuBingfengRole.getShenwuDamageGroup(copiedSheriff.allegiance));
        assertEquals(ShenwuDamageGroup.SHERIFF, ShenwuBingfengRole.getShenwuDamageGroup(sheriff.allegiance));
        assertEquals(ShenwuDamageGroup.CIVILIAN, ShenwuBingfengRole.getShenwuDamageGroup(civilian.allegiance));
        assertNull(ShenwuBingfengRole.getShenwuDamageGroup(self.allegiance));
        assertFalse(VtuberSoloWinnerRole.hasOtherSurvivor(self, List.of(self, copiedSheriff, excluded),
                Player::alive, Player::excluded, other -> ShenwuBingfengRole.isNonKiller(other.allegiance)));
        assertTrue(VtuberSoloWinnerRole.hasOtherSurvivor(self, List.of(self, copiedSheriff, sheriff),
                Player::alive, Player::excluded, other -> ShenwuBingfengRole.isNonKiller(other.allegiance)));
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("noellesroles", path);
    }

    private record Player(boolean alive, boolean excluded, SRERole allegiance) {
        Player(boolean alive, boolean excluded, RoleTeam team) {
            this(alive, excluded, new NormalRole(id("test"), 0, team, MoodType.NONE, 100, false));
        }
    }
}
