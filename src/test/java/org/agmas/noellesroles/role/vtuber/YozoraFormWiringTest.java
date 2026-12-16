package org.agmas.noellesroles.role.vtuber;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class YozoraFormWiringTest {
    @Test void meleeAndForcedNinthDeathUseTheWhiteCatForm() throws Exception {
        var root = Path.of("src/main/java/org/agmas/noellesroles");
        String attack = Files.readString(root.resolve("mixin/roles/hakukofox/HakukoFoxAttackBlockMixin.java"));
        String role = Files.readString(root.resolve("role/vtuber/YozoraRole.java"));
        String support = Files.readString(root.resolve("role/vtuber/VtuberRoleSupport.java"));
        assertTrue(attack.contains("VtuberRoleSupport.blocksAnimalAttack(self)"));
        assertTrue(support.contains("HakukoFoxRoleData.isDisguised(player) || VtuberRoleRuntime.isAnimalDisguised(player)"));
        assertTrue(support.contains("AttackEntityCallback.EVENT.addPhaseOrdering(phase, Event.DEFAULT_PHASE)"));
        assertTrue(support.contains("blocksAnimalAttack(player) || blocksWeaponUse(player, player.getItemInHand(hand))"));
        assertFalse(attack.contains("INVISIBILITY"));
        assertTrue(role.contains("data.getDisguise() == VtuberRoleData.YOZORA_CAT"));
        assertTrue(role.contains("|| !isWhiteCat(observer)"));
        assertTrue(role.contains("if (notices == 9)"));
        assertTrue(role.contains("GameUtils.forceKillPlayer(observer, true, null, Noellesroles.id(\"yozora_nine_lives\"))"));
    }
}
