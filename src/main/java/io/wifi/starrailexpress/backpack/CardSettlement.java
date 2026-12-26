package io.wifi.starrailexpress.backpack;

import io.wifi.starrailexpress.game.modes.funny.FactionCardUtils;
import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;

/** Settle reservations against the role actually assigned, never the requested role. */
final class CardSettlement {
    enum Result { NONE, SUCCESS, FACTION_REFUNDED, ROLE_REFUNDED }

    /** Match only the reservation present when this player entered the draft, even after a database refresh. */
    record Reservation(String choice, FactionCardType card, int faction, String customRole, long activatedAt,
                       java.util.UUID reservationId) {
        static Reservation capture(BackpackState state) {
            if (state.pendingRoleId.isBlank() && state.pendingFactionCard == FactionCardType.NONE) return null;
            return new Reservation(state.pendingRoleId, state.pendingFactionCard, state.pendingFactionCardRoleType(),
                    state.pendingCustomRoleId, state.lastUsedAt(state.pendingFactionCard), state.pendingReservationId);
        }

        Result settleIfCurrent(BackpackState state, String actualRoleId, int actualRoleType) {
            return settleIfCurrent(state, actualRoleId, actualRoleType, System.currentTimeMillis());
        }

        Result settleIfCurrent(BackpackState state, String actualRoleId, int actualRoleType, long assignedAt) {
            return equals(capture(state)) ? settle(state, actualRoleId, actualRoleType, assignedAt) : Result.NONE;
        }
    }

    static Result settle(BackpackState state, String actualRoleId, int actualRoleType) {
        return settle(state, actualRoleId, actualRoleType, System.currentTimeMillis());
    }

    private static Result settle(BackpackState state, String actualRoleId, int actualRoleType, long assignedAt) {
        if (!state.pendingRoleId.isBlank()) {
            boolean matches = state.pendingRoleId.equals(actualRoleId);
            state.pendingRoleId = "";
            state.pendingReservationId = null;
            if (!matches) {
                state.roleChoiceCards = (int) Math.min(Integer.MAX_VALUE, (long) state.roleChoiceCards + 1);
            }
            return matches ? Result.SUCCESS : Result.ROLE_REFUNDED;
        }
        FactionCardType card = state.pendingFactionCard;
        if (card == FactionCardType.NONE) return Result.NONE;
        boolean matches = state.pendingCustomRoleId.isBlank()
                ? actualRoleId != null && FactionCardUtils.cardMatchesRoleType(state.pendingFactionCardRoleType(), actualRoleType)
                : state.pendingCustomRoleId.equals(actualRoleId);
        if (matches) {
            // 与消耗卡片写入同一份背包日志，失败时一并回滚。
            if (card == FactionCardType.CUSTOM) {
                state.markCustomCardRoleUsed(actualRoleId, assignedAt);
            }
            state.consumeFactionCard();
            return Result.SUCCESS;
        }
        state.refundFactionCard(card);
        return Result.FACTION_REFUNDED;
    }

    private CardSettlement() {}
}
