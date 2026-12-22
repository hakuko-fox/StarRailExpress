package org.agmas.noellesroles.role.vtuber;

import io.wifi.starrailexpress.SRE;
import io.wifi.starrailexpress.api.NormalRole;
import io.wifi.starrailexpress.api.RoleSkill;
import io.wifi.starrailexpress.api.TMMRoles;
import io.wifi.starrailexpress.api.data.RoleData;
import io.wifi.starrailexpress.api.data.RoleDataContext;
import io.wifi.starrailexpress.api.impl.SimpleRoleData;
import io.wifi.starrailexpress.game.GameUtils;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import org.agmas.noellesroles.game.roles.vtuber.VtuberRoleRuntime;
import org.agmas.noellesroles.init.ModEffects;
import org.agmas.noellesroles.role.ModRoles;

public class LaozhangRole extends NormalRole {
    private static final int HOWL_TICKS = 15 * 20;
    private static final int CONNECTION_INTERVAL = 60 * 20;
    private static final int CONNECTION_LOSS_TICKS = 5 * 20;
    private static final int REWIND_SECONDS = 10;

    public LaozhangRole(ResourceLocation id) {
        super(id, 0xA94C43, true, false, MoodType.REAL, TMMRoles.CIVILIAN.getMaxSprintTime(), false);
        setCanSeeCoin(true);
        setRoleData(ConnectionData::new);
    }

    public static void registerSkills() {
        RoleSkill.register(ModRoles.LAOZHANG,
                RoleSkill.skill(SRE.id("laozhang_howl"), "skill.noellesroles.laozhang.howl", context -> {
                    ServerPlayer player = context.player();
                    if (!VtuberRoleSupport.deduct(player, 100)) {
                        return false;
                    }
                    player.addEffect(new MobEffectInstance(ModEffects.LAOZHANG_HOWL, HOWL_TICKS, 0));
                    return true;
                }).cooldownSeconds(30).showOnHud(true).build());
    }

    public static float voiceRangeMultiplier(LivingEntity entity) {
        return entity.hasEffect(ModEffects.LAOZHANG_HOWL) ? 4.0F : 1.0F;
    }

    @Override
    public void serverTick(ServerPlayer player) {
        ConnectionData data = RoleData.getNullable(ConnectionData.class, player);
        if (data == null) {
            return;
        }
        long now = player.level().getGameTime();
        boolean alive = GameUtils.isPlayerAliveAndSurvival(player);
        if (data.consumeRewind(now, alive)) {
            VtuberRoleRuntime.rewindLivingPlayer(player, REWIND_SECONDS);
        }
        if (alive && now >= data.nextConnectionCheck) {
            data.nextConnectionCheck = now + CONNECTION_INTERVAL;
            if (player.getRandom().nextFloat() < 0.3F) {
                data.scheduleRewind(now);
                player.addEffect(new MobEffectInstance(ModEffects.MOVE_BANED, CONNECTION_LOSS_TICKS, 0));
                player.addEffect(new MobEffectInstance(ModEffects.VOICE_SILENCE, CONNECTION_LOSS_TICKS, 0));
                player.addEffect(new MobEffectInstance(ModEffects.DEAFNESS, CONNECTION_LOSS_TICKS, 0));
            }
        }
    }

    static final class ConnectionData extends SimpleRoleData {
        private long nextConnectionCheck;
        private long rewindAt = Long.MAX_VALUE;

        ConnectionData(RoleDataContext context) {
            super(context);
        }

        @Override
        public void init() {
            nextConnectionCheck = player.level().getGameTime() + CONNECTION_INTERVAL;
            rewindAt = Long.MAX_VALUE;
        }

        void scheduleRewind(long now) {
            rewindAt = now + CONNECTION_LOSS_TICKS;
        }

        boolean consumeRewind(long now, boolean alive) {
            if (now < rewindAt) return false;
            boolean due = now == rewindAt && alive;
            rewindAt = Long.MAX_VALUE;
            return due;
        }

        @Override public void writeToSyncNbt(CompoundTag tag, HolderLookup.Provider provider) {}
        @Override public void readFromSyncNbt(CompoundTag tag, HolderLookup.Provider provider) {}
    }
}
