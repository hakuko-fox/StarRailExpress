package io.wifi.starrailexpress.backpack;

import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BackpackExternalRefreshTest {
    @Test void cleanCacheAcceptsTenWebsiteCardsWithoutReaddingOldBalance() {
        BackpackState local = BackpackState.createDefault();
        local.cards.put(FactionCardType.KILLER, 1);
        BackpackState remote = BackpackState.createDefault();
        remote.cards.put(FactionCardType.KILLER, 11);
        BackpackState merged = new BackpackReplica(local).receive(remote, null, local);
        assertEquals(11, merged.cards.get(FactionCardType.KILLER));
    }
    @Test void consumptionAndLocalGrantDuringReadArePreservedOnceWithCooldown() {
        BackpackState base = BackpackState.createDefault();
        base.cards.put(FactionCardType.KILLER, 1);
        BackpackState local = BackpackState.createDefault();
        local.cards.put(FactionCardType.KILLER, 0); // consumed one of the old cached cards
        local.cards.put(FactionCardType.CIVILIAN, 3); // local grant during async read
        local.markUsed(FactionCardType.KILLER, 200L);
        BackpackState remote = BackpackState.createDefault();
        remote.cards.put(FactionCardType.KILLER, 11);
        remote.cards.put(FactionCardType.CIVILIAN, 5);
        remote.markUsed(FactionCardType.KILLER, 100L);
        BackpackState merged = new BackpackReplica(base).receive(remote, null, local);
        assertEquals(10, merged.cards.get(FactionCardType.KILLER));
        assertEquals(8, merged.cards.get(FactionCardType.CIVILIAN));
        assertEquals(200L, merged.lastUsedAt(FactionCardType.KILLER));
    }
}
