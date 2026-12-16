package org.agmas.noellesroles.role_data.vtuber;

import io.netty.buffer.Unpooled;
import io.wifi.starrailexpress.api.data.RoleDataContext;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import org.agmas.noellesroles.client.gunfx.GunTracerS2CPacket;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VtuberFormLifecycleTest {
    private static final Path SRE = Path.of("src/main/java/io/wifi/starrailexpress");
    private static final Path NR = Path.of("src/main/java/org/agmas/noellesroles");

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // 使用真实角色数据和 NBT 序列化，替代需要世界实例的玩家效果与尺寸刷新。
    private static final class ObservedData extends VtuberRoleData {
        private final List<Integer> refreshedForms = new ArrayList<>();
        private int visionGrants;
        private int sent;
        private ObservedData recipient;

        ObservedData() {
            super(new RoleDataContext(null, null, null, null));
        }

        @Override void grantBlindVision() { visionGrants++; }
        @Override void refreshDimensions() { refreshedForms.add(getDisguise()); }
        @Override public void sync() {
            sent++;
            var tag = new CompoundTag();
            writeToSyncNbt(tag, null);
            if (recipient != null) recipient.readFromSyncNbt(tag, null);
        }
    }

    @Test void ayersRevivalRestoresOnlyEvilVisionAndNeverChangesThePersonality() throws IOException {
        var data = new ObservedData();
        data.recipient = new ObservedData();
        data.restoreAyersVision();
        assertEquals(0, data.visionGrants);
        data.ayersEvil = true;
        data.sync();
        data.restoreAyersVision();
        assertEquals(1, data.visionGrants);
        assertTrue(data.ayersEvil);
        assertTrue(data.recipient.ayersEvil);
        data.clear();
        data.restoreAyersVision();
        assertEquals(1, data.visionGrants);

        String death = Files.readString(SRE.resolve("game/GameDeath.java"));
        for (String method : List.of("revivePlayerToItsRoom", "revivePlayer")) {
            int start = death.indexOf("static void " + method + "(");
            String body = death.substring(start, death.indexOf("\n    }", start));
            int allow = body.indexOf("ALLOW_REVIVE.invoker()");
            int revived = body.indexOf("player.setGameMode(GameType.ADVENTURE)");
            assertTrue(allow >= 0 && revived > allow && body.indexOf("AFTER_REVIVE.invoker()") > revived);
        }
        String role = Files.readString(NR.resolve("role/vtuber/AyersRole.java"));
        assertTrue(role.contains("GameUtilityEvents.AFTER_REVIVE.register"));
        assertTrue(role.contains("VtuberRoleData::restoreAyersVision"));
    }

    @Test void hoshizoraSyncsEntryAndReleaseButNotEveryExtension() {
        var server = new ObservedData();
        var client = server.recipient = new ObservedData();
        server.updateHoshizoraProximity(90, false);
        assertFalse(client.isHoshizoraBlocked());
        for (long tick = 100; tick <= 180; tick++) {
            server.updateHoshizoraProximity(tick, true);
            assertTrue(server.isHoshizoraBlocked());
            assertTrue(client.isHoshizoraBlocked());
        }
        server.updateHoshizoraProximity(199, false);
        assertTrue(client.isHoshizoraBlocked());
        server.updateHoshizoraProximity(199, true);
        server.updateHoshizoraProximity(218, false);
        assertTrue(client.isHoshizoraBlocked());
        assertEquals(1, server.sent);
        server.updateHoshizoraProximity(219, false);
        assertFalse(server.isHoshizoraBlocked());
        assertFalse(client.isHoshizoraBlocked());
        assertEquals(2, server.sent);
        assertEquals(0, client.sent);
    }

    @Test void localEffectsAndCooldownWaitForAcceptedHoshizoraAction() throws IOException {
        String item = Files.readString(SRE.resolve("content/item/SniperRifleItem.java"));
        int guard = item.indexOf("if (waitForConfirmation) return;");
        assertTrue(item.contains("role instanceof HoshizoraRole"));
        assertTrue(guard > item.indexOf("ClientPlayNetworking.send(new SniperShootPayload(SniperShootPayload.Action.SHOOT"));
        assertTrue(item.indexOf("showShot(user,") > guard);
        assertTrue(item.indexOf("addCooldown(stack.getItem(), 80)") > guard);
        String server = Files.readString(SRE.resolve("network/original/SniperShootPayload.java"));
        int allowed = server.indexOf("!shooterRole.onUseGun(player)");
        int consumed = server.indexOf("SniperRifleItem.consumeAmmo(mainHandStack)");
        assertTrue(allowed > 0 && consumed > allowed && server.indexOf("new GunTracerS2CPacket(") > consumed);

        for (int style : List.of(GunTracerS2CPacket.STYLE_SNIPER_CONFIRMED,
                GunTracerS2CPacket.STYLE_SNIPER_CONFIRMED_HIT)) {
            var packet = new GunTracerS2CPacket(15, 1, 2, 3, 4, 5, 6, style);
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
            try {
                GunTracerS2CPacket.CODEC.encode(buffer, packet);
                assertEquals(packet, GunTracerS2CPacket.CODEC.decode(buffer));
                assertEquals(0, buffer.readableBytes());
            } finally {
                buffer.release();
            }
        }
    }

    @Test void bothAnimalFormsRefreshAfterTheNewStateIsVisibleOnServerAndClient() {
        for (int form : List.of(VtuberRoleData.BLOOD_FOX, VtuberRoleData.YOZORA_CAT)) {
            var server = new ObservedData();
            var client = server.recipient = new ObservedData();
            server.setDisguise(form);
            server.sync();
            server.setDisguise(VtuberRoleData.NONE);
            server.setDisguise(form);
            client.clear();
            server.clear();
            var expected = List.of(form, VtuberRoleData.NONE, form, VtuberRoleData.NONE);
            assertEquals(expected, server.refreshedForms);
            assertEquals(expected, client.refreshedForms);
            assertEquals(0, client.sent);
        }
    }

    @Test void kanaReleasesOnlyHerInstanceAndLeavesOtherSourcesIntact() {
        var granted = new MobEffectInstance(MobEffects.MOVEMENT_SPEED, -1, 0, false, false, true);
        var other = new MobEffectInstance(MobEffects.JUMP, 1200);
        var voices = new ArrayList<>(List.of(granted, other));
        var kana = new VtuberRoleData.KanaVoice(granted);
        kana.release(granted, 15, () -> voices.remove(granted), voices::add);
        assertEquals(List.of(other), voices);
        var replacement = new MobEffectInstance(granted);
        kana.release(replacement, 15, () -> fail("Replaced instance removed"), voices::add);
        kana.release(null, 15, () -> fail("Already cleared instance removed"), voices::add);
        assertEquals(List.of(other), voices);
    }

    @Test void sameVoicePreservesRemainingTimeAndDropsThePermanentFallback() {
        var granted = new MobEffectInstance(MobEffects.MOVEMENT_SPEED, -1, 0, false, false, true);
        var kana = new VtuberRoleData.KanaVoice(granted);
        kana.noteTemporaryVoice(granted, 30, 1200);
        granted.update(new MobEffectInstance(granted.getEffect(), 1200, 0, false, false, true));
        assertTrue(granted.isInfiniteDuration());
        var voices = new ArrayList<>(List.of(granted));
        kana.release(granted, 230, voices::clear, voices::add);
        assertEquals(1, voices.size());
        assertEquals(1000, voices.getFirst().getDuration());
        kana.release(granted, 1230, voices::clear, voices::add);
        assertTrue(voices.isEmpty());

        granted.update(new MobEffectInstance(granted.getEffect(), 300, 2, false, false, true));
        assertTrue(assertInstanceOf(CompoundTag.class, granted.save()).contains("hidden_effect"));
        kana.release(granted, 1300, voices::clear, voices::add);
        assertEquals(1, voices.size());
        assertEquals(2, voices.getFirst().getAmplifier());
        assertEquals(300, voices.getFirst().getDuration());
        assertFalse(assertInstanceOf(CompoundTag.class, voices.getFirst().save()).contains("hidden_effect"));
    }

    @Test void sleepDeadlineSynchronizesEveryTransitionIncludingWakingUpAndRoleRemoval() {
        var server = new ObservedData();
        var client = server.recipient = new ObservedData();
        server.yuzuSleepDeadline = 2000;
        assertFalse(server.updateYuzuSleep(1999, false));
        assertEquals(0, server.sent);
        assertTrue(server.updateYuzuSleep(2000, false));
        assertTrue(client.isYuzuSleepWeaponBlocked());
        assertTrue(server.updateYuzuSleep(2001, false));
        assertEquals(1, server.sent);
        assertFalse(server.updateYuzuSleep(2002, true));
        assertFalse(client.isYuzuSleepWeaponBlocked());
        assertFalse(server.updateYuzuSleep(2003, false));
        assertEquals(2, server.sent);
        assertTrue(server.updateYuzuSleep(4002, false));
        assertTrue(client.isYuzuSleepWeaponBlocked());
        server.clear();
        server.sync();
        assertFalse(client.isYuzuSleepWeaponBlocked());
        client.readFromSyncNbt(new CompoundTag(), null);
        assertFalse(client.isYuzuSleepWeaponBlocked());
    }

    @Test void transformationsUseTheStrongerSpeedWithoutOwningTheCandyEffect() {
        for (int form : List.of(VtuberRoleData.BLOOD_FOX, VtuberRoleData.YOZORA_CAT)) {
            var server = new ObservedData();
            var client = server.recipient = new ObservedData();
            var candy = new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 400, 2, false, true, true);
            var weak = new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 200, 0);
            server.setDisguise(form);
            float formSpeed = form == VtuberRoleData.BLOOD_FOX ? 1.5F : 1.75F;
            assertEquals(formSpeed, VtuberRoleData.speedMultiplier(client.getDisguise(), null));
            assertEquals(formSpeed, VtuberRoleData.speedMultiplier(client.getDisguise(), weak));
            assertEquals(1.75F, VtuberRoleData.speedMultiplier(client.getDisguise(), candy));
            server.setDisguise(VtuberRoleData.NONE);
            assertEquals(1.75F, VtuberRoleData.speedMultiplier(client.getDisguise(), candy));
            assertEquals(400, candy.getDuration());
            assertEquals(1.25F, VtuberRoleData.speedMultiplier(client.getDisguise(), weak));
            assertEquals(1.0F, VtuberRoleData.speedMultiplier(client.getDisguise(), null));
        }
    }
}
