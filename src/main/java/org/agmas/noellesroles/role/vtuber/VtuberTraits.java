package org.agmas.noellesroles.role.vtuber;

import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.api.data.RoleData;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import io.wifi.starrailexpress.cca.SREPlayerTaskComponent;
import io.wifi.starrailexpress.SREConfig;
import io.wifi.starrailexpress.game.GameConstants;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.player.Player;
import org.agmas.noellesroles.Noellesroles;
import org.agmas.noellesroles.game.roles.vtuber.VtuberV21Rules;
import org.agmas.noellesroles.init.ModEffects;
import org.agmas.noellesroles.role_data.vtuber.VtuberRoleData;
import org.agmas.noellesroles.utils.MoneyUtils;

/** v2.1 共同种族被动，只有列出的角色会应用。 */
public final class VtuberTraits {
    private static final Set<String> FOXES = Set.of("amimi", "fu_tai", "yuyue", "blood_fox", "hakukofox");
    private static final Set<String> DEMONS = Set.of("xiaoye", "tinalis", "ayers");
    private static final Set<String> ELVES = Set.of("youjin", "kamikiri_ice", "youxi");
    private VtuberTraits() {}
    private static String role(Player player) {
        return roleId(SREGameWorldComponent.KEY.get(player.level()).getRole(player));
    }
    private static String roleId(SRERole role) {
        return role != null && Noellesroles.MOD_ID.equals(role.identifier().getNamespace())
                ? role.identifier().getPath() : "";
    }
    public static boolean isDemon(Player player) { return DEMONS.contains(role(player)); }
    public static boolean isFox(SRERole role) { return role != null && FOXES.contains(role.identifier().getPath()); }
    public static float movementMultiplier(Player player) {
        return VtuberV21Rules.movementMultiplier(role(player), player.isSprinting(),
                player.hasEffect(ModEffects.GABING_SLOW), player.hasEffect(ModEffects.HALIC_DECOY_SLOW));
    }
    public static float speedMultiplier(Player player) {
        var data = RoleData.getNullable(VtuberRoleData.class, player);
        return VtuberRoleData.speedMultiplier(data == null ? VtuberRoleData.NONE : data.getDisguise(),
                player.getEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED));
    }
    public static int taskReward(SRERole role, int base) {
        return VtuberV21Rules.taskReward(roleId(role), base);
    }
    public static void tick(ServerPlayer player) {
        if (player.tickCount % 5 != 0) return;
        String id = role(player);
        if (VtuberV21Rules.isCat(id)) effect(player, ModEffects.FOOTSTEP_VANISH);
        if (ELVES.contains(id)) effect(player, ModEffects.FAIRYLAND_FILTER);
        if (id.equals("halic")) effect(player, ModEffects.VOICE_ROBOT);
        if (id.equals("baiyu") || id.equals("laozhang")) {
            effect(player, ModEffects.VOICE_CHORUS);
            effect(player, ModEffects.VOICE_ECHO);
        }
        if (id.equals("fu_tai")) effect(player, ModEffects.SKIN_MASK);
        if (id.equals("ayers") && AyersRole.isEvil(player)) {
            for (var stack : player.getInventory().items) if (VtuberRoleSupport.isWeapon(stack.getItem())) player.getCooldowns().removeCooldown(stack.getItem());
        }
    }
    private static void effect(ServerPlayer player, Holder<MobEffect> effect) {
        player.addEffect(new MobEffectInstance(effect, 10, 0, false, false, false));
    }
    public static void catTaskBonus(Player player) {
        if (!(player instanceof ServerPlayer sp)) return;
        var mode = SREGameWorldComponent.KEY.get(sp.level()).getGameMode();
        if (mode != null && !mode.shouldGrantDefaultQuestMoneyOnFinish()) return;
        int streak = SREPlayerTaskComponent.KEY.get(sp).taskStreak;
        int reward = SREConfig.instance().civilianTaskReward + Math.min(streak * GameConstants.STREAK_BONUS_PER_LEVEL, GameConstants.MAX_STREAK_BONUS);
        MoneyUtils.addToBalance(sp, reward / 2);
    }
}
