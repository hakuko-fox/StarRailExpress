package org.agmas.noellesroles.role.vtuber;

import net.minecraft.core.Holder;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;

/**
 * An exam only supplies a missing restriction. Vanilla merges later effects of
 * the same type into the active instance, even when the exam outlasts them.
 * Keep their own countdown so closing the exam can release just its share.
 * Only used for the three passive input restrictions.
 */
final class MaolunChallengeLock extends MobEffectInstance {
    private MobEffectInstance other;

    MaolunChallengeLock(Holder<MobEffect> type, int duration) {
        super(type, duration, 0, false, false, true);
    }

    @Override
    public boolean update(MobEffectInstance incoming) {
        if (other == null) other = new MobEffectInstance(incoming);
        else other.update(incoming);
        return super.update(incoming);
    }

    @Override
    public boolean tick(LivingEntity target, Runnable changed) {
        if (other != null && !other.tick(target, () -> {})) other = null;
        return super.tick(target, changed);
    }

    static MobEffectInstance afterExam(MobEffectInstance active) {
        return active instanceof MaolunChallengeLock lock ? lock.other : active;
    }
}
