package org.agmas.noellesroles.client.screen;

import io.wifi.starrailexpress.api.RoleSkill;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RoleSkillKeysTest {
    private static final RoleSkillKeys KEYS = new RoleSkillKeys(
            Component.literal("G"), Component.literal("Y"), Component.literal("Shift"));

    private static RoleSkill.Definition skill(String id, boolean shifted, boolean switchMode) {
        return RoleSkill.skill(ResourceLocation.fromNamespaceAndPath("starrailexpress", id),
                "test.name", ctx -> true).shifted(shifted).modeSwitch(switchMode).build();
    }

    @Test
    void shortcutUsesActualBindingsIncludingReboundSneak() {
        var normal = skill("ordinary", false, false);
        var alt = skill("alternate", true, false);
        var mappings = new RoleSkillKeys(Component.literal("K"), Component.literal("P"), Component.literal("Ctrl"));
        var group = List.of(normal, alt);
        assertTrue(mappings.trigger(normal, group).getString().contains("[K]"));
        assertTrue(mappings.trigger(alt, group).getString().contains("[Ctrl + K]"));
        assertEquals("Ctrl + K", mappings.wheelShortcut(alt).getString());
    }

    @Test
    void modeSwitchIsTheNextAbilityKeyEvenWhenItsPacketHasTheShiftFlag() {
        for (boolean shiftFlag : List.of(true, false)) {
            var cast = skill("cast", false, false);
            var mode = skill("change_mode", shiftFlag, true);
            var group = List.of(cast, mode);
            var hint = KEYS.trigger(mode, group).getString();
            assertTrue(hint.contains("[Y]"), hint);
            assertFalse(hint.contains("Shift") || hint.contains("[G]"), hint);
            assertEquals("Y", KEYS.wheelShortcut(mode).getString());
            assertFalse(KEYS.trigger(cast, group).getString().contains("[Y]"));
        }
        var voice = skill("voice_changer_switch", true, true);
        var hint = KEYS.trigger(voice, List.of(voice)).getString();
        assertTrue(hint.contains("[Y]") && hint.contains("[Shift + Y]"), hint);
    }

    @Test
    void selectableSkillsAndMushroomScholarSwitchBeforeCasting() {
        var ordinary = List.of(skill("first", false, false), skill("second", false, false));
        var scholar = List.of(skill("mushroom_scholar_cultivate", false, false),
                skill("mushroom_scholar_essence", true, false));
        for (var group : List.of(ordinary, scholar)) {
            for (var skill : group) {
                var hint = KEYS.trigger(skill, group).getString();
                assertTrue(hint.contains("[Y]") && hint.indexOf("[Y]") < hint.indexOf("[G]"), hint);
                assertFalse(hint.contains("Shift"), hint);
                assertEquals("", KEYS.wheelShortcut(skill).getString());
            }
        }
    }

    @Test
    void theHunterKeepsOnlyOneIdentitySkillAfterAwakening() {
        var allIdentities = List.of("noisemaker", "agent47").stream()
                .map(id -> RoleSkill.skill(ResourceLocation.fromNamespaceAndPath("noellesroles",
                        "bio_ghost_hunter_identity_" + id), "test.name", ctx -> true).build())
                .toList();
        for (var identity : allIdentities) {
            var hint = KEYS.trigger(identity, allIdentities).getString();
            assertTrue(hint.contains("[G]"), hint);
            assertFalse(hint.contains("[Y]"), hint);
        }
    }

    @Test
    void aPurchaseCooldownIsNotACastableWheelAction() {
        var timer = skill("lin_family_machine", true, false);
        var collector = skill("lin_family_collector", true, false);
        assertFalse(RoleSkillKeys.castable(timer));
        assertTrue(RoleSkillKeys.castable(collector));
        assertFalse(KEYS.trigger(timer, List.of(collector, timer)).getString().contains("["));
        assertEquals("Shift + G", KEYS.wheelShortcut(collector).getString());
    }
}
