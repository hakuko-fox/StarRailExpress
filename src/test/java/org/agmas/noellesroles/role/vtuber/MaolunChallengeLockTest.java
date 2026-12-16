package org.agmas.noellesroles.role.vtuber;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MaolunChallengeLockTest {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void cleanupRemovesOnlyTheExamInstance() {
        var existing = new MobEffectInstance(MobEffects.GLOWING, 200);
        assertSame(existing, MaolunChallengeLock.afterExam(existing));
        assertNull(MaolunChallengeLock.afterExam(new MaolunChallengeLock(MobEffects.GLOWING, 1200)));
        assertNull(MaolunChallengeLock.afterExam(null));
    }

    @Test
    void aShorterRestrictionAppliedDuringTheExamKeepsOnlyItsUnexpiredTicks() {
        // Vanilla's passive glowing effect exercises the same merge and countdown rules.
        var exam = new MaolunChallengeLock(MobEffects.GLOWING, 1200);
        exam.update(new MobEffectInstance(MobEffects.GLOWING, 200, 0, false, false, true));
        for (int i = 0; i < 60; i++) assertTrue(exam.tick(null, () -> {}));
        assertEquals(1140, exam.getDuration());
        assertEquals(140, MaolunChallengeLock.afterExam(exam).getDuration());
        for (int i = 0; i < 140; i++) assertTrue(exam.tick(null, () -> {}));
        assertNull(MaolunChallengeLock.afterExam(exam));
    }

    @Test
    void aStrongerRestrictionCanOutlastTheExam() {
        var exam = new MaolunChallengeLock(MobEffects.GLOWING, 10);
        exam.update(new MobEffectInstance(MobEffects.GLOWING, 40, 2));
        for (int i = 0; i < 10; i++) assertTrue(exam.tick(null, () -> {}));
        var other = MaolunChallengeLock.afterExam(exam);
        assertEquals(30, other.getDuration());
        assertEquals(2, other.getAmplifier());
    }
}
