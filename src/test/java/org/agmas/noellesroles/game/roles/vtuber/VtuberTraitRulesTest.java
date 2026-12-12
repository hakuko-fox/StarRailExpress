package org.agmas.noellesroles.game.roles.vtuber;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VtuberTraitRulesTest {
    private static final float EPSILON = 1.0e-6F;

    @Test void theActiveRoleAdjustsBothWalkAndSprint() {
        assertEquals(0.014F, 0.07F * VtuberV21Rules.movementMultiplier("ziyuan", false, false, false), EPSILON);
        assertEquals(0.020F, 0.10F * VtuberV21Rules.movementMultiplier("ziyuan", true, false, false), EPSILON);
        assertEquals(0.0525F, 0.07F * VtuberV21Rules.movementMultiplier("lavanaii", false, false, false), EPSILON);
        assertEquals(0.20F, 0.10F * VtuberV21Rules.movementMultiplier("lavanaii", true, false, false), EPSILON);
        assertEquals(1F, VtuberV21Rules.movementMultiplier("civilian", true, false, false));
    }

    @Test void slowEffectsFollowTheirRecipientAndMultiplyExactlyOnce() {
        assertEquals(0.13F, VtuberV21Rules.movementMultiplier("gabing", false, true, false), EPSILON);
        assertEquals(0.13F, VtuberV21Rules.movementMultiplier("civilian", true, true, false), EPSILON);
        assertEquals(0.5F, VtuberV21Rules.movementMultiplier("civilian", false, false, true), EPSILON);
        assertEquals(0.013F, VtuberV21Rules.movementMultiplier("ziyuan", true, true, true), EPSILON);
        assertEquals(1F, VtuberV21Rules.movementMultiplier("lavanaii", true, false, true), EPSILON);
        assertEquals(1F, VtuberV21Rules.movementMultiplier("gabing", false, false, false));
    }

    @Test void staminaUsesTheHigherOfTheDemonPassiveAndTheActiveBoost() {
        assertEquals(1F, VtuberV21Rules.staminaMultiplier(false, -1));
        assertEquals(1.2F, VtuberV21Rules.staminaMultiplier(true, -1));
        assertEquals(1.35F, VtuberV21Rules.staminaMultiplier(true, 0), EPSILON);
        assertEquals(1.35F, VtuberV21Rules.staminaMultiplier(false, 0), EPSILON);
        assertEquals(1.70F, VtuberV21Rules.staminaMultiplier(true, 1), EPSILON);
    }

    @Test void luckyCatsUseTheActualMinigamePayoutWithIntegerRounding() {
        for (String id : new String[]{"mochen", "xianmiao", "yoru", "yozora", "ziyuan", "meowlen"}) {
            assertEquals(90, VtuberV21Rules.taskReward(id, 60));
            assertEquals(15, VtuberV21Rules.taskReward(id, 10));
            assertEquals(91, VtuberV21Rules.taskReward(id, 61));
        }
        assertEquals(60, VtuberV21Rules.taskReward("civilian", 60));
        assertEquals(10, VtuberV21Rules.taskReward("", 10));
    }

    @Test void katanaAndOrdinaryKnifeQualifyForTheSameDelayedDeath() {
        assertTrue(VtuberV21Rules.isKnifeDeath("katana"));
        assertTrue(VtuberV21Rules.isKnifeDeath("knife_stab"));
        assertFalse(VtuberV21Rules.isKnifeDeath("gun_shot"));
        assertFalse(VtuberV21Rules.isKnifeDeath("fall_damage"));
    }
}
