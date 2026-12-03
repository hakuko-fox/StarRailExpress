package io.wifi.starrailexpress.client.gui.screen;

import io.wifi.starrailexpress.client.data.ClientPlayerDataCache;
import io.wifi.starrailexpress.client.data.ClientVtuberStoreCache;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class VtuberStoreScreenTest {
    private final UUID playerId = UUID.randomUUID();

    @BeforeEach
    void receiveEmptyBackpack() {
        ClientPlayerDataCache.update(playerId, "backpack", "{}", 1L);
    }

    @AfterEach
    void clearCaches() {
        ClientPlayerDataCache.clear();
        ClientVtuberStoreCache.clear();
    }

    @Test
    void purchaseWaitsForThePlayersBackpackEvenForFreeProducts() {
        ClientPlayerDataCache.clear();
        VtuberStoreScreen store = open(320, 240);
        Button buy = button(store, "screen.sre.vtuber_store.buy");
        assertFalse(buy.active);
        buy.onPress();
        assertFalse(button(store, "gui.no").visible, "the purchase confirmation must stay closed");

        int x = button(store, "screen.sre.vtuber_store.filter.knife").getX() + 10;
        int y = buy.getY() - 20;
        ClientPlayerDataCache.update(playerId, "backpack", "{}", 1L);
        assertTrue(store.mouseClicked(x, y, 0));
        assertTrue(buy.active);
        assertTrue(store.mouseScrolled(x, y, 0, -1));
        assertTrue(store.mouseClicked(x, y, 0));
        assertFalse(buy.active);

        ClientPlayerDataCache.update(playerId, "backpack", "{\"vtuberCoins\":1}", 2L);
        assertTrue(store.mouseClicked(x, y, 0));
        assertTrue(buy.active);
        buy.onPress();
        assertTrue(button(store, "gui.yes").visible);
    }

    @Test
    void purchaseControlsFitInsideSmallScaledWindows() {
        for (int width : new int[] {320, 427, 640}) {
            VtuberStoreScreen store = open(width, 240);
            Button buy = button(store, "screen.sre.vtuber_store.buy");
            assertTrue(buy.active);
            assertOnScreen(store, buy);
            assertOnScreen(store, button(store, "gui.back"));
            buy.onPress();
            assertOnScreen(store, button(store, "gui.yes"));
            assertOnScreen(store, button(store, "gui.no"));
        }
    }

    @Test
    void scrollingOnSmallWindowsSelectsTheVisibleProduct() {
        VtuberStoreScreen store = open(320, 240);
        Button buy = button(store, "screen.sre.vtuber_store.buy");
        int x = button(store, "screen.sre.vtuber_store.filter.knife").getX() + 10;
        int y = buy.getY() - 20;
        assertTrue(store.mouseClicked(x, y, 0));
        assertTrue(buy.active);
        assertTrue(store.mouseScrolled(x, y, 0, -1));
        assertTrue(store.mouseClicked(x, y, 0));
        assertFalse(buy.active);
        assertTrue(store.mouseScrolled(x, y, 0, 1));
        assertTrue(store.mouseClicked(x, y, 0));
        assertTrue(buy.active);
    }

    @Test
    void confirmationBlocksClicksOnProductsBehindIt() {
        VtuberStoreScreen store = open(640, 360);
        Button buy = button(store, "screen.sre.vtuber_store.buy");
        buy.onPress();
        Button yes = button(store, "gui.yes");
        assertTrue(yes.visible);
        // This point is inside the dialog and over a different, unaffordable product.
        int x = yes.getX() + yes.getWidth() / 2;
        int y = yes.getY() + yes.getHeight() + 1;
        store.mouseClicked(x, y, 0);
        button(store, "gui.no").onPress();
        assertTrue(buy.active, "clicking the open dialog changed the selected product");
        assertTrue(store.mouseClicked(x, y, 0));
        assertFalse(buy.active, "the same click should select the other product after cancel");
    }

    private VtuberStoreScreen open(int width, int height) {
        String products = IntStream.range(0, 6)
                .mapToObj(i -> """
                        {"id":"knife%d","kind":"SKIN","subtype":"knife","value":"v%d",
                         "translationKey":"product%d","rarity":"COMMON","enabled":true,"price":%d}
                        """.formatted(i, i, i, i))
                .collect(Collectors.joining(","));
        ClientVtuberStoreCache.update("{\"products\":[" + products + "]}");
        VtuberStoreScreen store = new VtuberStoreScreen(null, () -> ClientPlayerDataCache.backpackIfLoaded(playerId));
        store.width = width;
        store.height = height;
        store.init();
        return store;
    }

    private static Button button(VtuberStoreScreen store, String key) {
        return store.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.getMessage().equals(Component.translatable(key))).findFirst().orElseThrow();
    }

    private static void assertOnScreen(VtuberStoreScreen store, Button button) {
        assertTrue(button.visible);
        assertTrue(button.getX() >= 0 && button.getRight() <= store.width,
                () -> "button x=" + button.getX() + ".." + button.getRight() + ", width=" + store.width);
        assertTrue(button.getY() >= 0 && button.getBottom() <= store.height,
                () -> "button y=" + button.getY() + ".." + button.getBottom() + ", height=" + store.height);
    }
}
