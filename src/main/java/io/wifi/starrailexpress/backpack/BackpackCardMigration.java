package io.wifi.starrailexpress.backpack;

import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;

import java.util.Map;
import java.util.function.BooleanSupplier;

/** Retryable move: persist the destination before deleting the legacy counts. */
final class BackpackCardMigration {
    private BackpackCardMigration() {
    }

    static boolean migrate(BackpackState destination, Map<FactionCardType, Integer> source,
            BooleanSupplier persistDestination) {
        // 没有旧卡时无需在登录线程等待两次写入，也不能提前消耗唯一的迁移标记。
        if (source.entrySet().stream().noneMatch(card -> card.getKey() != FactionCardType.NONE
                && card.getValue() != null && card.getValue() > 0)) return false;
        if (!destination.migrated) {
            for (FactionCardType type : FactionCardType.values()) {
                if (type != FactionCardType.NONE) {
                    Integer count = source.get(type);
                    if (count == null || count <= 0) continue;
                    long grant = count;
                    destination.migrationGrant.put(type, grant);
                    long previous = destination.cardBalance(type);
                    destination.setCardBalance(type, Math.min(previous, Long.MAX_VALUE - grant) + grant);
                }
            }
            // Keep the in-memory marker on failure so a retry cannot merge twice.
            destination.migrated = true;
        }
        if (!persistDestination.getAsBoolean()) {
            return false;
        }
        for (FactionCardType type : FactionCardType.values()) {
            if (type != FactionCardType.NONE) {
                source.put(type, 0);
            }
        }
        return true;
    }
}
