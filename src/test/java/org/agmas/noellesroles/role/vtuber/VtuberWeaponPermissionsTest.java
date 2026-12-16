package org.agmas.noellesroles.role.vtuber;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.agmas.noellesroles.game.roles.vtuber.VtuberV21Rules;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VtuberWeaponPermissionsTest {
    private static final String ROLES = "org/agmas/noellesroles/";
    private static final String SRE = "io/wifi/starrailexpress/";

    @Test void aDecoyWaivesEveryLinkedCooldownForThisHitOnly() {
        UUID attacker = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        VtuberWeaponCooldowns.afterHit(attacker, true, () -> {
            assertEquals(0, cooldown(attacker, 100));
            assertEquals(0, cooldown(attacker, 200));
            assertEquals(100, cooldown(other, 100));
            VtuberWeaponCooldowns.afterHit(attacker, false, () -> assertEquals(100, cooldown(attacker, 100)));
            assertEquals(0, cooldown(attacker, 60));
        });
        assertEquals(60, cooldown(attacker, 60));
        assertThrows(IllegalStateException.class, () -> VtuberWeaponCooldowns.afterHit(attacker, true, () -> {
            throw new IllegalStateException();
        }));
        assertEquals(60, cooldown(attacker, 60));
    }

    @Test void revolverSharedCooldownAndFinalCooldownUseTheSameHitScope() throws IOException {
        String gun = source(SRE + "network/original/GunShootPayload");
        int hit = gun.indexOf("decoy.playerHurt(player)");
        int scope = gun.indexOf("VtuberWeaponCooldowns.afterHit(player.getUUID(), hitHalicDecoy");
        int event = gun.indexOf("OnRevolverUsed.EVENT.invoker().onPlayerShoot");
        int finish = gun.indexOf("finishShot(player, mainHandStack, killedUndead)");
        assertTrue(hit >= 0 && hit < scope && scope < event && event < finish && finish < gun.indexOf("});", scope));
        String events = source(ROLES + "init/events/NRCombatEvents");
        int guard = events.indexOf("if (!VtuberWeaponCooldowns.hitDecoy(player.getUUID()))");
        assertTrue(guard >= 0 && guard < events.indexOf("handleUniversalGunCooldown(player)"));
    }

    @Test void axeAndIncendiaryGrenadeFollowWeaponRegistrationForUsePickupAndCooldown() throws IOException {
        String items = source(ROLES + "init/ModItems");
        assertTrue(items.matches("(?s).*\"throwing_axe\",\\s*WEAPONS_GROUP\\).*"));
        assertTrue(items.matches("(?s).*\"incendiary_grenade\",\\s*WEAPONS_GROUP\\).*"));
        assertTrue(items.contains("WEAPON_ITEMS.add(registeredItem)"));
        String support = source(ROLES + "role/vtuber/VtuberRoleSupport");
        assertTrue(support.contains("ModItems.isRegisteredWeapon(item)"));
        assertTrue(support.contains("item instanceof TrainWeapon"));
        assertTrue(support.contains("!isWeapon(stack.getItem())"));
        assertTrue(support.contains("player instanceof ServerPlayer"));
        assertTrue(support.contains("UseItemCallback.EVENT.register(phase"));
        assertTrue(support.contains("AttackEntityCallback.EVENT.register(phase"));
        for (String role : new String[]{"SeptemberOneRole", "ShenwuBingfengRole", "MaolunRole", "HoshizoraRole"}) {
            assertTrue(source(ROLES + "role/vtuber/" + role).contains("VtuberRoleSupport.isWeapon(item.getItem())"), role);
        }
        assertTrue(source(ROLES + "role/vtuber/VtuberWeaponCooldowns").contains("VtuberRoleSupport.isWeapon(item)"));
        assertEquals(42, VtuberV21Rules.weaponCooldown(60, "yuzu_fengling", false, false));
        assertEquals(0, VtuberV21Rules.weaponCooldown(60, "ayers", true, false));
    }

    @Test void theWhiteFoxSealGuardsThePaidSkillBeforeDebitingOrFreezing() throws IOException {
        String role = source(ROLES + "role_data/vtuber/HakukoFoxRoleData");
        String freeze = role.substring(role.indexOf("public boolean useFreezeSkill("), role.indexOf("private void removeBeastEffects"));
        int seal = freeze.indexOf("if (cultivating ||");
        assertTrue(seal >= 0 && seal < freeze.indexOf("MoneyUtils.addToBalance"));
        assertTrue(seal < freeze.indexOf("ModEffects.MOVE_BANED"));
    }

    @Test void nunchuckHitsTheDecoyBeforeSpendingAnyMoveOrComboCooldown() throws IOException {
        String item = source(SRE + "content/item/NunchuckItem");
        assertTrue(item.contains("findTarget(user)"));
        assertTrue(item.contains("PuppeteerBodyEntity.isActiveHalicDecoy(entity)"));
        String receiver = source(SRE + "network/original/NunchuckHitPayload");
        assertTrue(receiver.contains("NunchuckItem.findTarget(context.player())"));
        int strike = receiver.indexOf("decoy.playerHurt(attacker)");
        assertTrue(strike > receiver.indexOf("attackerComponent.isMoveOnCooldown"));
        int exit = receiver.indexOf("return;", strike);
        assertTrue(exit > strike && exit < receiver.indexOf("attackerComponent.recordMoveUse"));
        assertTrue(exit < receiver.indexOf("attackerComponent.incrementAttackCount"));
    }

    private static int cooldown(UUID attacker, int ticks) {
        return VtuberV21Rules.weaponCooldown(ticks, "civilian", false, VtuberWeaponCooldowns.hitDecoy(attacker));
    }

    private static String source(String name) throws IOException {
        return Files.readString(Path.of("src/main/java", name + ".java"));
    }
}
