package io.wifi.starrailexpress.backpack;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BackpackConnectionRecoveryTest {
    @Test
    void sendsRealZeroBalanceOnlyAfterTheFirstLoadCompletes() {
        BackpackState empty = BackpackState.createDefault();
        assertNull(BackpackManager.snapshotIfLoaded(empty, 0, false));

        String snapshot = BackpackManager.snapshotIfLoaded(empty, 0, true);
        assertNotNull(snapshot);
        assertEquals(0, JsonParser.parseString(snapshot).getAsJsonObject().get("vtuberCoins").getAsInt());
    }

}
