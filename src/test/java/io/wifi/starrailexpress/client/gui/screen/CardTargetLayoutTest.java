package io.wifi.starrailexpress.client.gui.screen;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CardTargetLayoutTest {
    @Test
    void allThirtyTargetsFitAboveTheFooterAndCanBeReachedExactlyOnce() {
        for (int height : new int[]{240, 270, 300, 480}) {
            for (int footer : new int[]{30, 40}) {
                var layout = CardTargetLayout.fit(320, height, footer);
                assertTrue(layout.panelWidth() <= 312);
                assertTrue(layout.panelHeight() <= height - 8);
                int expected = 0;
                for (int page = 0; page < layout.pageCount(30); page++) {
                    for (int i = 0; i < layout.pageSize(); i++) {
                        int index = layout.index(page, i);
                        if (index >= 30) break;
                        assertEquals(expected++, index);
                        assertTrue(layout.rowOffset(i / 2) + CardTargetLayout.ROW_H
                                <= layout.panelHeight() - footer);
                    }
                }
                assertEquals(30, expected);
            }
        }
        assertEquals(10, CardTargetLayout.fit(320, 240, 30).pageSize());
        assertEquals(16, CardTargetLayout.fit(720, 480, 30).pageSize());
    }
}
