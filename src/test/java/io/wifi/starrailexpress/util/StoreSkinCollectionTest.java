package io.wifi.starrailexpress.util;

import io.wifi.starrailexpress.client.data.ClientPlayerDataCache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class StoreSkinCollectionTest {
    private final UUID player = UUID.randomUUID();

    @AfterEach
    void clear() {
        ClientPlayerDataCache.clear();
    }

    @Test
    void randomPoolAndStatsIncludeStorePurchasesAndCountOverlappingGrantsOnce() {
        ClientPlayerDataCache.update(player, "backpack", """
                {"purchasedSkins":["skin:knife:store","skin:knife:both","skin:knife:removed","skin:bat:other"]}
                """, 10);
        ClientPlayerDataCache.update(player, "economy", """
                {"unlocked":{"knife":{"both":true,"legacy":true,"locked":false}}}
                """, 10);
        var collection = ItemSkinManager.SkinCollection.collect(
                Set.of("store", "both", "legacy", "locked", "other", "default", "random", ""),
                skin -> ClientPlayerDataCache.isSkinUnlocked(player, "knife", skin));
        assertEquals(5, collection.total());
        assertEquals(3, collection.unlocked().size());
        assertEquals(Set.of("store", "both", "legacy"), Set.copyOf(collection.unlocked()));
    }

    @Test
    void aShopOnlySkinIsTheOnlyRandomCandidate() {
        ClientPlayerDataCache.update(player, "backpack", "{\"purchasedSkins\":[\"skin:knife:vtuber\"]}", 1);
        var collection = ItemSkinManager.SkinCollection.collect(Set.of("default", "random", "vtuber"),
                skin -> ClientPlayerDataCache.isSkinUnlocked(player, "knife", skin));
        assertEquals(1, collection.total());
        assertEquals(List.of("vtuber"), collection.unlocked());
    }
}
