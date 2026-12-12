package org.agmas.noellesroles.role.vtuber;

import io.wifi.starrailexpress.api.NormalRole;
import io.wifi.starrailexpress.api.data.RoleData;
import io.wifi.starrailexpress.game.GameUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.agmas.noellesroles.role_data.vtuber.VtuberRoleData;
import org.agmas.noellesroles.Noellesroles;

/** 紫苑：稀有老人角色，开局掷一次自杀概率。 */
public class ZiyuanRole extends NormalRole {
    public ZiyuanRole(ResourceLocation id, int color, boolean innocent, boolean killer,
            MoodType mood, int sprint, boolean seeTime) {
        super(id, color, innocent, killer, mood, sprint, seeTime);
        setRoleData(VtuberRoleData::new);
        setDefaultEnableChance(100);
    }
    @Override public void serverTick(ServerPlayer player) {
        if (!GameUtils.isPlayerAliveAndSurvival(player)) return;
        var data = RoleData.getNullable(VtuberRoleData.class, player);
        if (data == null) return;
        long now = player.level().getGameTime();
        if (!data.ziyuanRolled) {
            data.ziyuanRolled = true;
            data.ziyuanWillDie = player.getRandom().nextFloat() < 0.8F;
            data.ziyuanDeathAt = now + 180 * 20L;
        }
        if (data.ziyuanWillDie && now >= data.ziyuanDeathAt) GameUtils.forceKillPlayer(player, true, null, Noellesroles.id("ziyuan_old_age"));
    }
    @Override public void onFinishQuest(Player player, String quest) {
        super.onFinishQuest(player, quest);
        VtuberTraits.catTaskBonus(player);
    }
}
