package io.wifi.starrailexpress.client.data;

import io.wifi.starrailexpress.backpack.BackpackManager;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CustomCardPoolSyncTest {
    @Test
    void openPickerReceivesTheNewPoolAndHonorsAnExplicitlyEmptyServerList() {
        UUID id = UUID.randomUUID();
        String part = BackpackManager.CARD_PART;
        try {
            assertNull(ClientPlayerDataCache.dailyCardPool(id));
            ClientPlayerDataCache.update(id, part, "{\"dailyPool\":[\"test:old\"]}", 100);
            assertEquals(List.of("test:old"), ClientPlayerDataCache.dailyCardPool(id));
            ClientPlayerDataCache.update(id, part, "{\"dailyPool\":[\"test:new\"]}", 200);
            assertEquals(List.of("test:new"), ClientPlayerDataCache.dailyCardPool(id));
            ClientPlayerDataCache.update(id, part, "{\"dailyPool\":[]}", 300);
            ClientPlayerDataCache.update(id, part, "{\"dailyPool\":[\"test:old\"]}", 100);
            assertEquals(List.of(), ClientPlayerDataCache.dailyCardPool(id));
        } finally {
            ClientPlayerDataCache.clear();
        }
    }
}
