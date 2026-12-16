package org.agmas.noellesroles.game.roles.vtuber;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.agmas.noellesroles.game.scanner.IdentityScannerLedger;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FoxCorpsePrivacyTest {
    @Test void aReplacementBodyKeepsItsOwnerAndPrivacyWithoutLosingServerOnlyClues() {
        var saved = new CompoundTag();
        var role = ResourceLocation.fromNamespaceAndPath("noellesroles", "doomed_sinner");
        FoxCorpsePrivacy.writeForStorage(saved, true, "Victim", role, "starrailexpress:knife_stab");
        assertTrue(saved.getBoolean("FoxHidden"));
        assertEquals("Victim", saved.getString("oname"));
        assertEquals(role.toString(), saved.getString("playerRole"));
        assertEquals("starrailexpress:knife_stab", saved.getString("DeathReason"));

        var tracked = new CompoundTag();
        FoxCorpsePrivacy.writeForTracking(tracked, saved.getBoolean("FoxHidden"),
                ResourceLocation.parse(saved.getString("playerRole")), saved.getString("DeathReason"));
        assertTrue(tracked.getBoolean("FoxHidden"));
        assertFalse(tracked.contains("playerRole"));
        assertFalse(tracked.contains("DeathReason"));
    }

    @Test void cluesAreGuardedBeforeTrackingOrLearningAnAbility() throws Exception {
        var root = Path.of("src/main/java/org/agmas/noellesroles");
        String wayfarer = Files.readString(root.resolve("role_data/neutral/WayfarerRoleData.java"));
        String roles = Files.readString(root.resolve("role/ModRoles.java"));
        String imitator = Files.readString(root.resolve("role_data/killer/ImitatorRoleData.java"));
        assertGuardBefore(wayfarer, "FoxCorpsePrivacy.denyReading(be, player)", "be.getKillerUuid()");
        assertGuardBefore(roles, "FoxCorpsePrivacy.denyReading(body, sp)", "comp.startCharging(body.getUUID())");
        assertGuardBefore(imitator, "FoxCorpsePrivacy.denyReading(corpse, sp)", "corpse.getPlayerUuid()");
    }

    private static void assertGuardBefore(String source, String guard, String action) {
        int start = source.indexOf(guard);
        assertTrue(start >= 0 && start < source.indexOf(action), guard);
    }

    @Test void concealedTrackingDataDropsBothCluesAndKeepsTheOwner() {
        var tag = new CompoundTag();
        var role = ResourceLocation.fromNamespaceAndPath("noellesroles", "baiyu");
        tag.putString("oname", "Victim");
        FoxCorpsePrivacy.writeForTracking(tag, false, role, "starrailexpress:knife_stab");
        assertFalse(tag.getBoolean("FoxHidden"));
        assertEquals(role.toString(), tag.getString("playerRole"));
        assertEquals("starrailexpress:knife_stab", tag.getString("DeathReason"));

        FoxCorpsePrivacy.writeForTracking(tag, true, role, "starrailexpress:knife_stab");
        assertTrue(tag.getBoolean("FoxHidden"));
        assertFalse(tag.contains("playerRole"));
        assertFalse(tag.contains("DeathReason"));
        assertEquals("Victim", tag.getString("oname"));
    }

    @Test void concealedDeathReplacesAnOlderVisibleScanWithoutLeakingRoleOrColor() {
        var ledger = new IdentityScannerLedger();
        var victim = UUID.randomUUID();
        var viewer = UUID.randomUUID();
        ledger.recordDeath(new IdentityScannerLedger.Identity(victim, "Victim", "noellesroles:baiyu", 0xAA1122));
        ledger.recordDeath(IdentityScannerLedger.Identity.concealed(victim, "Victim"));

        var candidates = ledger.candidates(viewer, id -> true);
        assertEquals(1, candidates.size());
        var identity = candidates.getFirst();
        assertEquals(victim, identity.player());
        assertEquals("Victim", identity.name());
        assertEquals("", identity.roleId());
        assertEquals(0xAAAAAA, identity.color());
    }
}
