package io.wifi.starrailexpress.client.gui.screen;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BackpackLayoutTest {
    @Test
    void titleRowsAndCancelStaySeparateAtEachGuiScale() {
        for (int[] size : new int[][]{{320, 240}, {427, 240}, {640, 360}, {960, 540}}) {
            var layout = BackpackLayout.forScreen(size[0], size[1], 6);
            assertTrue(layout.x() >= 0 && layout.x() + layout.width() <= size[0]);
            assertTrue(layout.y() >= 0 && layout.y() + layout.height() <= size[1]);
            assertTrue(layout.rowY(0) > layout.y() + 35);
            for (int i = 0; i < 5; i++) {
                assertTrue(layout.rowY(i) + layout.rowHeight() < layout.rowY(i + 1));
            }
            assertTrue(layout.rowHeight() >= 24);
            assertTrue(layout.rowY(5) + layout.rowHeight() < layout.cancelY());
            assertTrue(layout.cancelY() + 20 <= layout.y() + layout.height());
            assertTrue(layout.cancelX() + 76 <= layout.x() + layout.width());
        }
    }
}
