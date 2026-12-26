/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package io.wifi.starrailexpress.backpack;

import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CustomCardRoleCooldownTest {
    private static final String ROLE_A = "starrailexpress:doctor";
    private static final String ROLE_B = "starrailexpress:detective";
    private static final long SIXTY_MINUTES = 60L * 60_000L;

    @Test
    void defaultCooldownIsSixtyMinutesAfterSuccess() {
        BackpackState state = BackpackState.createDefault().normalized();
        assertNull(state.customCardCooldownMinutes);
        assertEquals(60, FactionCardCooldown.effectiveCustomRoleCooldownMinutes(state, FactionCardCooldown.DEFAULT_CUSTOM_CARD_COOLDOWN_MINUTES));
        state.markCustomCardRoleUsed(ROLE_A, 1_000L);
        assertEquals(SIXTY_MINUTES,
                FactionCardCooldown.remainingCustomRoleMs(state, ROLE_A, 1_000L, FactionCardCooldown.DEFAULT_CUSTOM_CARD_COOLDOWN_MINUTES));
        assertEquals(1L,
                FactionCardCooldown.remainingCustomRoleMs(state, ROLE_A, 1_000L + SIXTY_MINUTES - 1L, FactionCardCooldown.DEFAULT_CUSTOM_CARD_COOLDOWN_MINUTES));
        assertEquals(0L,
                FactionCardCooldown.remainingCustomRoleMs(state, ROLE_A, 1_000L + SIXTY_MINUTES, FactionCardCooldown.DEFAULT_CUSTOM_CARD_COOLDOWN_MINUTES));
        // 没有成功兑现记录的职业不进入冷却
        assertEquals(0L,
                FactionCardCooldown.remainingCustomRoleMs(state, ROLE_B, 1_000L, FactionCardCooldown.DEFAULT_CUSTOM_CARD_COOLDOWN_MINUTES));
    }

    @Test
    void playerOverrideAndResetOnlyAffectThatPlayerState() {
        BackpackState state = BackpackState.createDefault().normalized();
        state.customCardCooldownMinutes = 12;
        state.markCustomCardRoleUsed(ROLE_A, 1_000L);
        assertEquals(12, FactionCardCooldown.effectiveCustomRoleCooldownMinutes(state, 35));
        assertEquals(12L * 60_000L,
                FactionCardCooldown.remainingCustomRoleMs(state, ROLE_A, 1_000L, 35));

        state.customCardCooldownMinutes = 0;
        assertEquals(0L, FactionCardCooldown.remainingCustomRoleMs(state, ROLE_A, 1_000L, 35));

        state.markUsed(FactionCardType.CUSTOM, 9_000L);
        assertEquals(1, state.clearCustomCardCooldowns());
        assertEquals(0L, state.customCardRoleLastUsedAt(ROLE_A));
        assertEquals(0L, state.lastUsedAt(FactionCardType.CUSTOM));
        assertEquals(0, state.customCardCooldownMinutes);
    }

    @Test
    void externalRefreshKeepsLocalCooldownChangesAndRemoteRecords() {
        BackpackState local = BackpackState.createDefault().normalized();
        local.customCardCooldownMinutes = 12;
        local.markCustomCardRoleUsed(ROLE_A, 500L);
        BackpackState loaded = BackpackState.createDefault().normalized();
        loaded.customCardCooldownMinutes = 99;
        loaded.markCustomCardRoleUsed(ROLE_A, 100L);
        loaded.markCustomCardRoleUsed(ROLE_B, 100L);

        var replica = new BackpackReplica(BackpackState.createDefault());
        loaded = replica.receive(loaded, null, local);

        assertTrue(replica.hasChanges(loaded));
        assertEquals(12, loaded.customCardCooldownMinutes);
        assertEquals(500L, loaded.customCardRoleLastUsedAt(ROLE_A));
        assertEquals(100L, loaded.customCardRoleLastUsedAt(ROLE_B));
    }

    @Test
    void externalRefreshPreservesResetAndDefaultDurationChangesDuringRead() {
        BackpackState local = BackpackState.createDefault().normalized();
        BackpackState before = BackpackState.createDefault().normalized();
        before.customCardCooldownMinutes = 50;
        local.customCardCooldownMinutes = null;
        before.markCustomCardRoleUsed(ROLE_A, 200L);
        local.clearCustomCardCooldowns();
        BackpackState loaded = BackpackState.createDefault().normalized();
        loaded.customCardCooldownMinutes = 50;
        loaded.markCustomCardRoleUsed(ROLE_A, 150L);

        var replica = new BackpackReplica(before);
        loaded = replica.receive(loaded, null, local);

        assertTrue(replica.hasChanges(loaded));
        assertNull(loaded.customCardCooldownMinutes);
        assertEquals(0L, loaded.customCardRoleLastUsedAt(ROLE_A));
    }

    @Test
    void roleSettingsAndCooldownSurviveLostWriteAcknowledgement() {
        var local = BackpackState.createDefault();
        var replica = new BackpackReplica(local);
        local.customCardDailyRoleCount = 12;
        assertTrue(replica.hasChanges(local));
        var attempt = replica.beginAttempt(local);
        var remote = attempt.sent();
        remote.customCardDailyRoleCount = 20;
        local.customCardCooldownMinutes = 45;
        var merged = replica.receive(remote, attempt.token(), local);
        assertEquals(20, merged.customCardDailyRoleCount);
        assertEquals(45, merged.customCardCooldownMinutes);
        assertTrue(replica.hasChanges(merged));
        replica.beginAttempt(merged);
        replica.acknowledge();
        assertFalse(replica.hasChanges(merged));

        merged.markCustomCardRoleUsed(ROLE_A, 1000L);
        assertTrue(replica.hasChanges(merged));
        var recording = replica.beginAttempt(merged);
        merged.clearCustomCardCooldowns();
        var reset = replica.receive(recording.sent(), recording.token(), merged);
        assertTrue(replica.hasChanges(reset));
        assertEquals(0L, reset.customCardRoleLastUsedAt(ROLE_A));
    }

    @Test
    void resetDuringDraftDoesNotBreakSettlementOrRestoreOldCooldown() {
        var state = BackpackState.createDefault();
        state.cards.put(FactionCardType.CUSTOM, 1);
        state.markUsed(FactionCardType.CUSTOM, 100L);
        assertTrue(state.reserveCustomRole(ROLE_A, 1, 500L));
        var reservation = CardSettlement.Reservation.capture(state);
        state.clearCustomCardCooldowns();
        assertEquals(CardSettlement.Result.FACTION_REFUNDED, reservation.settleIfCurrent(state, ROLE_B, 1));
        assertEquals(0L, state.lastUsedAt(FactionCardType.CUSTOM));
        assertEquals(1, state.cards.get(FactionCardType.CUSTOM));
    }
}
