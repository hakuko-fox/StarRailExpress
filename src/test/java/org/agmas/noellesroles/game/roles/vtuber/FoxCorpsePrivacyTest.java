package org.agmas.noellesroles.game.roles.vtuber;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.agmas.noellesroles.game.scanner.IdentityScannerLedger;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FoxCorpsePrivacyTest {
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
