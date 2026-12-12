package org.agmas.noellesroles.role_data.vtuber;

import io.wifi.starrailexpress.SRE;
import io.wifi.starrailexpress.api.RoleSkill.RoleSkillContext;
import io.wifi.starrailexpress.api.data.RoleData;
import io.wifi.starrailexpress.api.data.RoleDataContext;
import io.wifi.starrailexpress.api.impl.SimpleRoleData;
import io.wifi.starrailexpress.cca.SREAbilityPlayerComponent;
import io.wifi.starrailexpress.game.GameUtils;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.agmas.noellesroles.game.roles.vtuber.VtuberV21Rules;

/** 玖璃：企鹅充能每秒1%，石化每秒消耗4%，切换后冷却5秒。 */
public class NineMuiRoleData extends SimpleRoleData {
    private int energy = VtuberV21Rules.MAX_STONE_ENERGY;
    private boolean petrified;
    public NineMuiRoleData(RoleDataContext context) { super(context); }
    public boolean isPetrified() { return petrified; }
    public static boolean isPetrified(Player player) {
        return RoleData.test(NineMuiRoleData.class, player, data -> data.petrified);
    }
    public boolean useBlessingSkill(ServerPlayer player, RoleSkillContext context) {
        return GameUtils.isPlayerAliveAndSurvival(player) && toggleForm();
    }
    boolean toggleForm() {
        if (!petrified && energy == 0) return false;
        setPetrified(!petrified);
        return true;
    }
    boolean tickEnergy() {
        energy = VtuberV21Rules.stoneEnergy(energy, petrified, 1);
        if (!petrified || energy > 0) return false;
        setPetrified(false);
        return true;
    }
    private void setPetrified(boolean value) {
        petrified = value;
        sync();
    }
    @Override public void clear() {
        petrified = false;
    }
    @Override public void serverTick() {
        if (!(player instanceof ServerPlayer sp) || !GameUtils.isPlayerAliveAndSurvival(sp)) return;
        if (tickEnergy()) {
            SREAbilityPlayerComponent.KEY.get(sp).setSkillCooldown(SRE.id("9muimui_blessing"), 5 * 20);
        }
        if (sp.tickCount % 20 == 0) {
            sp.displayClientMessage(Component.translatable("hud.noellesroles.9muimui.energy", energy / 20), true);
            sync();
        }
    }
    @Override public void writeToSyncNbt(CompoundTag tag, HolderLookup.Provider provider) {
        tag.putInt("Energy", energy); tag.putBoolean("Petrified", petrified);
    }
    @Override public void readFromSyncNbt(CompoundTag tag, HolderLookup.Provider provider) {
        energy = tag.getInt("Energy"); petrified = tag.getBoolean("Petrified");
    }
}
