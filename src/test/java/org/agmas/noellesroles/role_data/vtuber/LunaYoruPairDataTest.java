package org.agmas.noellesroles.role_data.vtuber;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LunaYoruPairDataTest {
    private final UUID luna1 = new UUID(1, 1);
    private final UUID luna2 = new UUID(1, 2);
    private final UUID yoru1 = new UUID(2, 1);
    private final UUID yoru2 = new UUID(2, 2);

    @Test void pairsAreUniqueReciprocalAndIndependentOfIterationOrder() {
        var pairs = LunaYoruPairData.pairRoster(List.of(luna2, luna1), List.of(yoru1, yoru2), Map.of());
        assertEquals(Map.of(luna1, yoru1, yoru1, luna1, luna2, yoru2, yoru2, luna2), pairs);
        assertEquals(pairs, LunaYoruPairData.pairRoster(List.of(luna1, luna2), List.of(yoru2, yoru1), pairs));
    }

    @Test void addingAnEarlierSortedPairAndRemovingARolePreserveOtherBonds() {
        var original = LunaYoruPairData.pairRoster(List.of(luna2), List.of(yoru1), Map.of());
        var expanded = LunaYoruPairData.pairRoster(List.of(luna1, luna2), List.of(yoru2, yoru1), original);
        assertEquals(yoru1, expanded.get(luna2));
        assertEquals(yoru2, expanded.get(luna1));
        var afterChange = LunaYoruPairData.pairRoster(List.of(luna1, luna2), List.of(yoru2), expanded);
        assertEquals(Map.of(luna1, yoru2, yoru2, luna1), afterChange);
    }
}
