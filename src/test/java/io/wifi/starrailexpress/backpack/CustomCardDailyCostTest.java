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

import static io.wifi.starrailexpress.progression.ProgressionState.FactionCardType.CUSTOM;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 自定义卡当日使用次数超过 5 次后消耗翻倍。 */
class CustomCardDailyCostTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final long TODAY = CustomCardRolePool.dayIndex(NOW);

    @Test
    void firstFiveUsesPerDayCostOneThenEveryUseCostsTwo() {
        BackpackState state = BackpackState.createDefault().normalized();
        for (int used = 1; used <= BackpackManager.CUSTOM_CARD_DAILY_NORMAL_USES; used++) {
            assertEquals(1, BackpackManager.cardCost(state, FactionCardType.CUSTOM, NOW), "第 " + used + " 次仍为原价");
            assertEquals(used, state.addCustomCardDailyUse(TODAY, 1));
        }
        assertEquals(BackpackManager.CUSTOM_CARD_DOUBLED_COST, BackpackManager.cardCost(state, FactionCardType.CUSTOM, NOW));
        assertEquals(BackpackManager.CUSTOM_CARD_DOUBLED_COST, BackpackManager.cardCost(state, FactionCardType.CUSTOM, NOW + 60_000L));
        // 固定阵营卡不受自定义卡次数影响
        assertEquals(1, BackpackManager.cardCost(state, FactionCardType.KILLER, NOW));
        assertEquals(1, BackpackManager.cardCost(null, FactionCardType.CUSTOM, NOW));
    }

    @Test
    void refundRollsBackTheCountAndNextDayResets() {
        BackpackState state = BackpackState.createDefault().normalized();
        for (int i = 0; i < BackpackManager.CUSTOM_CARD_DAILY_NORMAL_USES; i++) {
            state.addCustomCardDailyUse(TODAY, 1);
        }
        assertEquals(BackpackManager.CUSTOM_CARD_DOUBLED_COST, BackpackManager.cardCost(state, FactionCardType.CUSTOM, NOW));

        // 退卡回滚一次后回到原价
        assertEquals(4, state.addCustomCardDailyUse(TODAY, -1));
        assertEquals(1, BackpackManager.cardCost(state, FactionCardType.CUSTOM, NOW));

        // 跨日后重新从 0 计，翻倍解除
        for (int i = 0; i < BackpackManager.CUSTOM_CARD_DAILY_NORMAL_USES; i++) {
            state.addCustomCardDailyUse(TODAY, 1);
        }
        long tomorrow = NOW + CustomCardRolePool.DAY_MS;
        assertEquals(0, state.customCardDailyUses(CustomCardRolePool.dayIndex(tomorrow)));
        assertEquals(1, BackpackManager.cardCost(state, FactionCardType.CUSTOM, tomorrow));
        assertEquals(1, state.addCustomCardDailyUse(CustomCardRolePool.dayIndex(tomorrow), 1));
        assertEquals(0, state.customCardDailyUses(TODAY));
    }

    @Test
    void countIsClampedAndCopied() {
        BackpackState state = BackpackState.createDefault().normalized();
        state.addCustomCardDailyUse(TODAY, -1);
        assertEquals(0, state.customCardDailyUses(TODAY));

        state.addCustomCardDailyUse(TODAY, 6);
        BackpackState copy = BackpackState.createDefault().normalized();
        copy.copyFrom(state);
        assertEquals(6, copy.customCardDailyUses(TODAY));
    }

    @Test
    void externalRefreshKeepsTheHigherCountOfTheSameDay() {
        BackpackState local = BackpackState.createDefault().normalized();
        BackpackState loaded = BackpackState.createDefault().normalized();
        local.addCustomCardDailyUse(TODAY, 5);
        loaded.addCustomCardDailyUse(TODAY, 3);

        var replica = new BackpackReplica(BackpackState.createDefault());
        loaded = replica.receive(loaded, null, local);

        assertEquals(5, loaded.customCardDailyUses(TODAY));
        assertTrue(replica.hasChanges(loaded));

        // 数据库已进入新一天时，不把旧一天的次数带过去
        BackpackState nextDayLoaded = BackpackState.createDefault().normalized();
        nextDayLoaded.addCustomCardDailyUse(TODAY + 1, 1);
        nextDayLoaded = replica.receive(nextDayLoaded, null, local);
        assertEquals(1, nextDayLoaded.customCardDailyUses(TODAY + 1));
        assertEquals(0, nextDayLoaded.customCardDailyUses(TODAY));
    }

    @Test
    void bothActivationPathsChargeOnlyForDeliveredReservations() {
        for (boolean roleTarget : new boolean[] {true, false}) {
            var state = BackpackState.createDefault();
            state.cards.put(CUSTOM, 3);
            state.addCustomCardDailyUse(TODAY, 4);
            assertTrue(state.reserveCustomRole("test:doctor", 1, NOW));
            assertEquals(1, state.pendingFactionCardCost());
            assertEquals(CardSettlement.Result.SUCCESS, CardSettlement.settle(state, "test:doctor", 1));
            assertEquals(5, state.customCardDailyUses(TODAY));
            for (boolean matches : new boolean[] {false, true}) {
                assertTrue(roleTarget ? state.reserveCustomRole("test:target", 1, NOW + 1)
                        : state.reserveFactionCard(CUSTOM, 1, NOW + 1));
                assertEquals(2, state.pendingFactionCardCost());
                assertEquals(0, state.cards.get(CUSTOM));
                assertEquals(6, state.customCardDailyUses(TODAY));
                var reservation = CardSettlement.Reservation.capture(state);
                assertEquals(matches ? CardSettlement.Result.SUCCESS : CardSettlement.Result.FACTION_REFUNDED,
                        reservation.settleIfCurrent(state, matches ? "test:target" : "test:other", matches ? 1 : 4));
                assertEquals(CardSettlement.Result.NONE, reservation.settleIfCurrent(state, null, -1));
                assertEquals(matches ? 0 : 2, state.cards.get(CUSTOM));
                assertEquals(matches ? 6 : 5, state.customCardDailyUses(TODAY));
                assertEquals(matches ? NOW + 1 : NOW, state.lastUsedAt(CUSTOM));
            }
        }
    }

    @Test
    void costIsCheckedBeforeDebitAndRefundSpaceIsReserved() {
        var state = BackpackState.createDefault();
        state.addCustomCardDailyUse(TODAY, 5);
        state.cards.put(CUSTOM, 1);
        assertFalse(state.reserveCustomRole("test:doctor", 1, NOW));
        assertFalse(state.reserveFactionCard(CUSTOM, 1, NOW));
        assertEquals(1, state.cards.get(CUSTOM));
        assertEquals(5, state.customCardDailyUses(TODAY));
        assertEquals(0L, state.lastUsedAt(CUSTOM));
        state.cards.put(CUSTOM, Integer.MAX_VALUE);
        assertTrue(state.reserveCustomRole("test:doctor", 1, NOW));
        assertTrue(state.previewFactionCard(CUSTOM).atLimit());
        assertFalse(state.buyFactionCard(CUSTOM, 0));
        assertFalse(state.adjustCardCount(CUSTOM, 1));
        assertFalse(state.setCardCount(CUSTOM, Integer.MAX_VALUE - 1));
        state.addCustomCardDailyUse(TODAY + 1, 3);
        assertTrue(state.refundFactionCard(CUSTOM));
        assertEquals(Integer.MAX_VALUE, state.cards.get(CUSTOM));
        assertEquals(3, state.customCardDailyUses(TODAY + 1));
    }

    @Test
    void lostAcknowledgementAndRepeatedRefreshDoNotReapplyDoubledReservationAfterRefund() {
        var state = BackpackState.createDefault();
        state.cards.put(CUSTOM, 2);
        state.addCustomCardDailyUse(TODAY, 5);
        var replica = new BackpackReplica(state);
        assertTrue(state.reserveCustomRole("test:target", 1, NOW));
        var attempt = replica.beginAttempt(state);
        var gson = new com.google.gson.Gson();
        var restarted = gson.fromJson(gson.toJson(replica), BackpackReplica.class);
        var local = gson.fromJson(gson.toJson(state), BackpackState.class).normalized();
        assertEquals(2, local.pendingFactionCardCost());
        assertTrue(local.refundFactionCard(CUSTOM));
        var remote = attempt.sent();
        assertTrue(remote.adjustCardCount(CUSTOM, 1));
        for (int read = 0; read < 2; read++) {
            local = restarted.receive(remote, attempt.token(), local);
            assertEquals(3, local.cards.get(CUSTOM));
            assertEquals(5, local.customCardDailyUses(TODAY));
            assertEquals(FactionCardType.NONE, local.pendingFactionCard);
            assertFalse(local.refundFactionCard(CUSTOM));
        }
    }

    @Test
    void clientCostUsesServerDayAndLegacyReservationRefundsOneCard() {
        var state = BackpackState.createDefault();
        state.addCustomCardDailyUse(TODAY, 5);
        state.cooldownClock = new FactionCardCooldown.ClientClock(NOW, 0, net.minecraft.Util.getMillis());
        assertEquals(2, state.cardCost(CUSTOM));
        state.pendingFactionCard = CUSTOM;
        state.markUsed(CUSTOM, NOW);
        assertTrue(state.normalized().refundFactionCard(CUSTOM));
        assertEquals(1, state.cards.get(CUSTOM));
        assertEquals(5, state.customCardDailyUses(TODAY));
    }
}
