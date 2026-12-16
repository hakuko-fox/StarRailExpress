package io.wifi.starrailexpress.client.gui.screen;

import io.wifi.starrailexpress.client.data.ClientPlayerDataCache;
import io.wifi.starrailexpress.client.data.ClientVtuberStoreCache;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class VtuberStoreScreenTest {
    private final UUID playerId = UUID.randomUUID();
    private final ArrayList<ClientVtuberStoreCache.PendingPurchase> sent = new ArrayList<>();
    private BooleanSupplier skinInstalled = () -> true;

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

    @Test
    void clearingPlayerDataDropsThePreviousServersCatalogAndRewards() {
        ClientVtuberStoreCache.update("""
                {"products":[{"id":"old"}],"rewards":{"winnerAlive":77}}
                """);
        assertEquals(77, ClientVtuberStoreCache.rewards().winnerAlive());
        ClientPlayerDataCache.clear();
        assertTrue(ClientVtuberStoreCache.products().isEmpty());
        assertEquals(6, ClientVtuberStoreCache.rewards().winnerAlive());
    }

    @Test
    void confirmationRechecksTheBalanceEvenBetweenFrames() {
        ClientPlayerDataCache.update(playerId, "backpack", "{\"vtuberCoins\":40}", 2L);
        VtuberStoreScreen store = openCards(40);
        button(store, "screen.sre.vtuber_store.buy").onPress();
        Button yes = button(store, "gui.yes");
        assertTrue(yes.active);
        ClientPlayerDataCache.update(playerId, "backpack", "{}", 3L);
        yes.onPress();
        assertFalse(yes.active);
        assertTrue(button(store, "gui.no").visible);
    }

    @Test
    void replacingTheOfferRequiresFreshConfirmation() {
        ClientPlayerDataCache.update(playerId, "backpack", "{\"vtuberCoins\":100}", 2L);
        VtuberStoreScreen store = openCards(40);
        button(store, "screen.sre.vtuber_store.buy").onPress();
        Button yes = button(store, "gui.yes");
        setCardPrice(41);
        yes.onPress();
        assertFalse(yes.active);
        ClientVtuberStoreCache.update("{}");
        yes.onPress();
        assertFalse(yes.active);
        button(store, "gui.no").onPress();
        assertFalse(button(store, "screen.sre.vtuber_store.buy").active);
    }

    @Test
    void aFullStackCannotBePurchasedEvenIfFree() {
        ClientPlayerDataCache.update(playerId, "backpack", "{\"roleChoiceCards\":2147483647}", 2L);
        VtuberStoreScreen store = openCards(0);
        assertFalse(button(store, "screen.sre.vtuber_store.buy").active);
    }

    @Test
    void missingAssetsAndAlreadyOwnedSkinsBlockTheLastClick() {
        skinInstalled = () -> false;
        VtuberStoreScreen store = open(320, 240);
        Button buy = button(store, "screen.sre.vtuber_store.buy");
        assertFalse(buy.active);
        skinInstalled = () -> true;
        buy.onPress();
        Button yes = button(store, "gui.yes");
        assertTrue(yes.active);
        skinInstalled = () -> false;
        yes.onPress();
        assertFalse(yes.active);
        skinInstalled = () -> true;
        ClientPlayerDataCache.update(playerId, "backpack", "{\"purchasedSkins\":[\"skin:knife:v0\"]}", 2L);
        yes.onPress();
        assertFalse(yes.active);
        assertTrue(sent.isEmpty());
    }

    @Test
    void newDebtRequiresASeparateConfirmationBeforePayment() {
        VtuberStoreScreen store = openCards(0);
        button(store, "screen.sre.vtuber_store.buy").onPress();
        Button yes = button(store, "gui.yes");
        ClientPlayerDataCache.update(playerId, "backpack", "{\"roleChoiceCardDebt\":1}", 2L);
        yes.onPress();
        assertFalse(yes.active);
        assertTrue(sent.isEmpty());
        button(store, "gui.no").onPress();
        button(store, "screen.sre.vtuber_store.buy").onPress();
        yes.onPress();
        assertTrue(sent.getFirst().repaysDebt());
    }

    @Test
    void reopeningWaitsForExactlyOnePurchaseAndRejectsAnEarlierSuccess() {
        VtuberStoreScreen store = openCards(0);
        button(store, "screen.sre.vtuber_store.buy").onPress();
        Button yes = button(store, "gui.yes");
        yes.onPress();
        yes.onPress();
        store.onClose();
        var first = sent.getFirst();
        VtuberStoreScreen reopened = openCards(0);
        Button buy = button(reopened, "screen.sre.vtuber_store.buy");
        assertFalse(buy.active);
        buy.onPress();
        assertEquals(1, sent.size());
        assertSame(first, ClientVtuberStoreCache.finishPurchase(first.product().id(), first.requestId()));
        reopened.applyPurchaseResult(first, true, "purchased", 1);
        button(reopened, "gui.ok").onPress();
        assertTrue(buy.active);
        buy.onPress();
        button(reopened, "gui.yes").onPress();
        var second = sent.getLast();
        assertEquals(2, sent.size());
        assertNotEquals(first.requestId(), second.requestId());
        reopened.applyPurchaseResult(first, true, "purchased", 1);
        assertFalse(button(reopened, "gui.ok").visible);
        assertSame(second, ClientVtuberStoreCache.finishPurchase(second.product().id(), second.requestId()));
        reopened.applyPurchaseResult(second, false, "insufficient", -1);
        assertTrue(button(reopened, "gui.ok").visible);
    }

    @Test
    void failedSendReleasesTheUnsentOrder() {
        setCardPrice(0);
        VtuberStoreScreen store = new VtuberStoreScreen(null, () -> ClientPlayerDataCache.backpackIfLoaded(playerId),
                product -> true, order -> { throw new IllegalStateException("offline"); });
        store.width = 320;
        store.height = 240;
        store.init();
        button(store, "screen.sre.vtuber_store.tab.cards").onPress();
        button(store, "screen.sre.vtuber_store.buy").onPress();
        button(store, "gui.yes").onPress();
        assertNull(ClientVtuberStoreCache.pendingPurchase());
        button(store, "gui.ok").onPress();
        assertTrue(button(store, "screen.sre.vtuber_store.buy").active);
    }

    @Test
    void missingReplyOffersTheSameOrderAfterReopeningWithoutNewCharge() {
        VtuberStoreScreen store = openCards(0);
        button(store, "screen.sre.vtuber_store.buy").onPress();
        button(store, "gui.yes").onPress();
        for (int i = 0; i < 200; ++i) store.tick();
        store.onClose();
        VtuberStoreScreen reopened = openCards(0);
        var request = sent.getFirst();
        assertEquals(1, sent.size());
        assertFalse(button(reopened, "screen.sre.vtuber_store.buy").active);
        Button retry = button(reopened, "screen.sre.vtuber_store.retry");
        assertOnScreen(reopened, retry);
        retry.onPress();
        retry.onPress();
        assertEquals(2, sent.size());
        assertSame(request, sent.getLast());
        assertSame(request, ClientVtuberStoreCache.finishPurchase(request.product().id(), request.requestId()));
        reopened.applyPurchaseResult(request, true, "success", 1);
        button(reopened, "gui.ok").onPress();
        assertTrue(button(reopened, "screen.sre.vtuber_store.buy").active);
    }

    @Test
    void missingLegacyReplyNeverResendsAnUntaggedPurchase() {
        VtuberStoreScreen store = open(320, 240);
        button(store, "screen.sre.vtuber_store.buy").onPress();
        button(store, "gui.yes").onPress();
        for (int i = 0; i < 12000; ++i) store.tick();
        assertEquals(1, sent.size());
        assertEquals(0L, sent.getFirst().requestId());
        assertTrue(button(store, "gui.ok").visible);
        assertTrue(button(store, "gui.ok").active);
        assertNotNull(ClientVtuberStoreCache.pendingPurchase());
    }

    private void setCardPrice(int price) {
        ClientVtuberStoreCache.update("""
                {"quotedPurchases":true,"products":[{"id":"card:role_choice","kind":"ROLE_CHOICE_CARD","subtype":"role_choice",
                   "value":"role_choice","translationKey":"product","rarity":"","enabled":true,"price":%d}]}
                """.formatted(price));
    }

    private VtuberStoreScreen openCards(int price) {
        setCardPrice(price);
        VtuberStoreScreen store = createScreen();
        store.width = 320;
        store.height = 240;
        store.init();
        button(store, "screen.sre.vtuber_store.tab.cards").onPress();
        return store;
    }

    private VtuberStoreScreen createScreen() {
        return new VtuberStoreScreen(null, () -> ClientPlayerDataCache.backpackIfLoaded(playerId),
                product -> skinInstalled.getAsBoolean(), sent::add);
    }

    private VtuberStoreScreen open(int width, int height) {
        String products = IntStream.range(0, 6)
                .mapToObj(i -> """
                        {"id":"knife%d","kind":"SKIN","subtype":"knife","value":"v%d",
                         "translationKey":"product%d","rarity":"COMMON","enabled":true,"price":%d}
                        """.formatted(i, i, i, i))
                .collect(Collectors.joining(","));
        ClientVtuberStoreCache.update("{\"products\":[" + products + "]}");
        VtuberStoreScreen store = createScreen();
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

    @Test
    void failedRetryKeepsOriginalOrderUntilTheServerReplies() {
        setCardPrice(0);
        VtuberStoreScreen store = new VtuberStoreScreen(null, () -> ClientPlayerDataCache.backpackIfLoaded(playerId),
                product -> true, order -> {
                    if (!sent.isEmpty()) throw new IllegalStateException("retry interrupted");
                    sent.add(order);
                });
        store.width = 320;
        store.height = 240;
        store.init();
        button(store, "screen.sre.vtuber_store.tab.cards").onPress();
        button(store, "screen.sre.vtuber_store.buy").onPress();
        button(store, "gui.yes").onPress();
        for (int i = 0; i < 200; ++i) store.tick();
        button(store, "screen.sre.vtuber_store.retry").onPress();
        var order = sent.getFirst();
        assertSame(order, ClientVtuberStoreCache.pendingPurchase());
        assertFalse(button(store, "screen.sre.vtuber_store.buy").active);
        assertSame(order, ClientVtuberStoreCache.finishPurchase(order.product().id(), order.requestId()));
        store.applyPurchaseResult(order, true, "success", 1);
        button(store, "gui.ok").onPress();
        assertTrue(button(store, "screen.sre.vtuber_store.buy").active);
    }
}
