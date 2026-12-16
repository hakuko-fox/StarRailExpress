package io.wifi.starrailexpress.backpack;

import com.google.gson.Gson;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class VtuberWalletPersistenceTest {
    private static final Gson GSON = new Gson();
    private static final String SKIN = "skin:sample:one";

    @Test
    void displayedBalanceAndAdministratorAdjustmentsIncludeReservesAndDebt() {
        var state = wallet(Integer.MAX_VALUE);
        assertTrue(state.adjustCoins(7));
        long expected = Integer.MAX_VALUE + 7L;
        String json = BackpackManager.snapshotIfLoaded(state, 8, true);
        assertEquals(expected, GSON.fromJson(json, BackpackState.class).normalized().coinBalance());
        assertTrue(state.adjustCoins(Integer.MIN_VALUE));
        assertEquals(6, state.coinBalance());
        assertFalse(state.adjustCoins(-7));
        assertEquals(6, state.coinBalance());
        state.setCoinBalance(-10);
        assertFalse(state.adjustCoins(-1));
        assertTrue(state.adjustCoins(6));
        assertEquals(-4, state.coinBalance());
        assertTrue(state.adjustCoins(10));
        assertEquals(6, state.vtuberCoins);
        state.setCoinBalance(Long.MAX_VALUE);
        assertFalse(state.adjustCoins(1));
        assertEquals(Long.MAX_VALUE, state.coinBalance());
    }

    @Test
    void twoServersBuyingTheSamePermanentSkinOnlyChargeTheFirstPurchase() {
        for (int balance : new int[] {8, 20, 100}) {
            BackpackReplica replica = new BackpackReplica(wallet(balance));
            BackpackState local = purchased(balance, 8);
            var attempt = replica.beginAttempt(local);
            BackpackState first = purchased(balance, 6);
            BackpackState merged = replica.receive(first, "someone-else", local);
            assertEquals(balance - 6, merged.vtuberCoins);
            assertEquals(0, merged.vtuberCoinDebt);
            assertEquals(Set.of(SKIN), merged.purchasedSkins);
            assertEquals(balance - 6, replica.receive(first, attempt.token(), merged).vtuberCoins);
        }
    }

    @Test
    void duplicatePurchaseDoesNotUndoOtherSpendingOrCreditTheAcknowledgedWrite() {
        BackpackReplica replica = new BackpackReplica(wallet(25));
        BackpackState local = purchased(25, 8);
        local.vtuberCoins -= 12;
        BackpackState remote = purchased(25, 10);
        remote.vtuberCoins += 4;
        var merged = replica.receive(remote, null, local);
        assertEquals(7, merged.vtuberCoins);
        assertEquals(7, replica.receive(remote, null, merged).vtuberCoins);
        var sent = replica.beginAttempt(merged);
        assertEquals(7, replica.receive(sent.sent(), sent.token(), merged).vtuberCoins);
    }

    @Test
    void oldBackpackWithoutPriceHistoryDoesNotInventARefund() {
        BackpackState legacy = wallet(12);
        legacy.purchasedSkins.add(SKIN);
        var replica = new BackpackReplica(wallet(20));
        assertEquals(4, replica.receive(purchased(20, 8), null, legacy).vtuberCoins);
    }

    @Test
    void largeBackpackSurvivesRealCompressedNbtAndOlderSmallBackpacksStayReadable() throws Exception {
        var store = new BackpackSavedData();
        UUID id = UUID.randomUUID();
        UUID small = UUID.randomUUID();
        BackpackState state = wallet(73);
        for (int i = 0; i < 1800; i++) state.appliedQueuedVtuberRewards.add(new UUID(1L, i).toString());
        state.purchasedSkins.add("skin:cat:白狐⭐");
        String json = GSON.toJson(state);
        store.put(id, json);
        store.put(small, "{\"vtuberCoins\":12}");
        CompoundTag tag = store.save(new CompoundTag(), null);
        assertTrue(tag.getCompound("Players").contains(small.toString(), Tag.TAG_STRING));
        var out = new ByteArrayOutputStream();
        NbtIo.writeCompressed(tag, out);
        var read = NbtIo.readCompressed(new ByteArrayInputStream(out.toByteArray()), NbtAccounter.unlimitedHeap());
        var restored = BackpackSavedData.load(read, null);
        assertEquals(json.length(), restored.get(id).length());
        assertEquals(json, restored.get(id));
        assertEquals("{\"vtuberCoins\":12}", restored.get(small));
    }

    @Test
    void blankLegacyDataBlocksOverwriteButValidJournalCanRecoverIt(@TempDir Path dir) {
        UUID id = UUID.randomUUID();
        var tag = new CompoundTag();
        var players = new CompoundTag();
        players.putString(id.toString(), "");
        tag.put("Players", players);
        var damaged = BackpackSavedData.load(tag, null);
        assertTrue(damaged.isUnreadable(id));
        assertThrows(UncheckedIOException.class, () -> damaged.put(id, "{}"));
        var journal = new BackpackSavedData();
        journal.attach(dir);
        journal.putReplica(id, GSON.toJson(wallet(73)), "{}", true);
        damaged.attach(dir);
        assertFalse(damaged.isUnreadable(id));
        assertEquals(73, GSON.fromJson(damaged.get(id), BackpackState.class).vtuberCoins);
    }

    @Test
    void clientSnapshotContainsOwnershipButNoInternalReceiptsOrPurchaseHistory() {
        var state = purchased(25, 8);
        String receipt = UUID.randomUUID().toString();
        state.appliedQueuedVtuberRewards.add(receipt);
        String json = BackpackManager.snapshotIfLoaded(state, 42, true);
        assertFalse(json.contains(receipt));
        assertFalse(json.contains("skinPurchasePrices"));
        assertTrue(state.appliedQueuedVtuberRewards.contains(receipt));
        var snapshot = GSON.fromJson(json, BackpackState.class);
        assertTrue(snapshot.purchasedSkins.contains(SKIN));
        assertEquals(17, snapshot.vtuberCoins);
        assertEquals(42, snapshot.version);
    }

    @Test
    void countsModifiedUtf8BytesAtTheBoundary() {
        assertTrue(BackpackSavedData.fitsNbtString("a".repeat(65535)));
        assertFalse(BackpackSavedData.fitsNbtString("a".repeat(65534) + "\0"));
        assertTrue(BackpackSavedData.fitsNbtString("狐".repeat(21845)));
        assertFalse(BackpackSavedData.fitsNbtString("狐".repeat(21845) + "a"));
        assertFalse(BackpackSavedData.fitsNbtString("🦊".repeat(10923)));
    }

    @Test
    void queuedWinsAtIntegerLimitPersistAndRefillAfterSpending() {
        var state = wallet(Integer.MAX_VALUE - 1);
        UUID first = UUID.randomUUID();
        assertEquals(6, state.applyRoundReward(first, 6, true, true));
        assertEquals(Integer.MAX_VALUE, state.vtuberCoins);
        assertEquals(5L, state.vtuberCoinReserve);
        assertEquals(6, state.applyRoundReward(UUID.randomUUID(), 6, true, true));
        assertEquals(8, state.applyRoundReward(UUID.randomUUID(), 6, true, true));
        state = GSON.fromJson(GSON.toJson(state), BackpackState.class).normalized();
        assertEquals(-1, state.applyRoundReward(first, 6, true, true));
        assertEquals(3, state.vtuberWinStreak);
        assertTrue(state.buyStoreSkin(SKIN, 40));
        assertEquals(Integer.MAX_VALUE - 21, state.vtuberCoins);
        assertEquals(0, state.vtuberCoinReserve);
        assertFalse(state.buyStoreSkin(SKIN, 8));
        assertEquals(Integer.MAX_VALUE - 21, state.vtuberCoins);
    }

    @Test
    void streakBonusOverIntegerLimitAndIndependentGrantSurviveReconciliation() {
        var local = wallet(10);
        local.vtuberWinStreak = 2;
        BackpackReplica replica = new BackpackReplica(local);
        assertEquals(2_684_354_559L, local.applyRoundReward(UUID.randomUUID(), Integer.MAX_VALUE, true, false));
        var merged = replica.receive(wallet(20), null, local);
        assertEquals(2_684_354_579L, merged.coinBalance());
        assertEquals(Integer.MAX_VALUE, merged.vtuberCoins);
        assertEquals(2_684_354_579L, replica.receive(wallet(20), null, merged).coinBalance());
    }

    @Test
    void debtIsRepaidFirstAndLossBonusRoundsUpOnce() {
        var state = wallet(0);
        state.vtuberCoinDebt = 4;
        state.vtuberWinStreak = 3;
        for (int amount : new int[]{2, 2, 3}) {
            assertEquals(amount, state.applyRoundReward(UUID.randomUUID(), 2, false, false));
        }
        assertEquals(0, state.vtuberCoinDebt);
        assertEquals(3, state.vtuberCoins);
        assertEquals(0, state.vtuberWinStreak);
        assertEquals(3, state.vtuberLossStreak);
    }

    private static BackpackState wallet(int balance) {
        var state = BackpackState.createDefault();
        state.vtuberCoins = balance;
        return state;
    }

    private static BackpackState purchased(int balance, int price) {
        var state = wallet(balance);
        assertTrue(state.buyStoreSkin(SKIN, price));
        return GSON.fromJson(GSON.toJson(state), BackpackState.class).normalized();
    }

    @Test
    void twoDisconnectedWinsRepriceTheThirdWinAndKeepIndependentPurchases() {
        var base = wallet(20);
        base.vtuberWinStreak = 1;
        var replica = new BackpackReplica(base);
        var local = replica.baseline();
        var remote = replica.baseline();
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        assertEquals(6, local.applyRoundReward(a, 6, true, false));
        assertEquals(6, remote.applyRoundReward(b, 6, true, true));
        assertTrue(local.buyStoreSkin(SKIN, 8));
        assertTrue(remote.adjustCoins(8));
        var merged = replica.receive(remote, null, GSON.fromJson(GSON.toJson(local), BackpackState.class));
        assertEquals(3, merged.vtuberWinStreak);
        assertEquals(34, merged.coinBalance());
        assertTrue(merged.hasRoundReward(a));
        assertTrue(merged.hasRoundReward(b));
        assertEquals(34, replica.receive(remote, null, merged).coinBalance());
        assertEquals(-1, merged.applyRoundReward(a, 6, true, true));
    }

    @Test
    void duplicateOfflineResultIsNotASecondRewardOrASecondWin() {
        var base = wallet(20);
        base.vtuberWinStreak = 2;
        var replica = new BackpackReplica(base);
        var local = replica.baseline();
        var remote = replica.baseline();
        UUID id = UUID.randomUUID();
        local.applyRoundReward(id, 6, true, true);
        remote.applyRoundReward(id, 6, true, false);
        var merged = replica.receive(remote, null, local);
        assertEquals(28, merged.coinBalance());
        assertEquals(3, merged.vtuberWinStreak);
        assertEquals(28, replica.receive(remote, null, merged).coinBalance());
    }

    @Test
    void delayedLossBreaksAWinningStreakInRoundOrderInEitherMergeDirection() {
        var base = wallet(20);
        base.vtuberWinStreak = 2;
        var a = new BackpackReplica(base);
        var b = new BackpackReplica(base);
        var late = a.baseline();
        var first = b.baseline();
        UUID loss = UUID.randomUUID();
        UUID win = UUID.randomUUID();
        late.applyRoundReward(win, 6, true, false, 2000);
        first.applyRoundReward(loss, 2, false, true, 1000);
        var merged = a.receive(late, null, first);
        for (var result : java.util.List.of(merged, b.receive(first, null, late))) {
            assertEquals(28, result.coinBalance());
            assertEquals(1, result.vtuberWinStreak);
            assertEquals(0, result.vtuberLossStreak);
            assertEquals(win.toString(), result.lastVtuberCoinRoundId);
            assertTrue(result.hasRoundReward(loss));
        }
        assertEquals(28, a.receive(late, null, merged).coinBalance());
    }
}
