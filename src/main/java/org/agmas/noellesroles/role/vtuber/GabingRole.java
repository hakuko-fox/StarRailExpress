package org.agmas.noellesroles.role.vtuber;

import io.wifi.starrailexpress.SRE;
import io.wifi.starrailexpress.api.NormalRole;
import io.wifi.starrailexpress.api.RoleSkill;
import io.wifi.starrailexpress.api.TMMRoles;
import io.wifi.starrailexpress.game.GameUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import org.agmas.noellesroles.init.ModEffects;
import org.agmas.noellesroles.role.ModRoles;

public class GabingRole extends NormalRole {
    private static final int PHASE_TICKS = 5 * 20;

    public GabingRole(ResourceLocation id) {
        super(id, 0x8FD6FF, true, false, MoodType.NONE, TMMRoles.CIVILIAN.getMaxSprintTime(), false);
        setCanSeeCoin(true);
    }

    public static void registerSkills() {
        RoleSkill.register(ModRoles.GABING,
                RoleSkill.skill(SRE.id("gabing_freeze"), "skill.noellesroles.gabing.freeze",
                        context -> freezeNearby(context.player())).charges(2).showOnHud(true).build());
    }

    private static boolean freezeNearby(ServerPlayer caster) {
        if (!VtuberRoleSupport.deduct(caster, 150)) {
            return false;
        }
        caster.addEffect(new MobEffectInstance(ModEffects.INFINITE_STAMINA, PHASE_TICKS, 0));
        caster.addEffect(new MobEffectInstance(ModEffects.GABING_SLOW, PHASE_TICKS, 0));
        for (ServerPlayer target : caster.serverLevel().players()) {
            if (target != caster && GameUtils.isPlayerAliveAndSurvival(target)
                    && caster.distanceToSqr(target) <= 100.0D) {
                target.addEffect(new MobEffectInstance(ModEffects.MOVE_BANED, PHASE_TICKS, 0));
                target.addEffect(new MobEffectInstance(ModEffects.GABING_THAW, PHASE_TICKS, 0, false, false, false));
            }
        }
        return true;
    }
}
