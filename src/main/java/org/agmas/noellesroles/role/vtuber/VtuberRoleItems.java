package org.agmas.noellesroles.role.vtuber;

import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.index.TMMItems;
import java.util.List;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.agmas.noellesroles.init.ModItems;
import org.agmas.noellesroles.role.ModRoles;

public final class VtuberRoleItems {
    private VtuberRoleItems() {}

    /** 只构建介绍页预览，发放时仍由职业处理玩家专属状态。 */
    public static List<ItemStack> getInitialItemPreview(SRERole role) {
        if (role == ModRoles.HAKUKO_FOX || role == ModRoles.YUZU_FENGLING || role == ModRoles.AYERS) {
            return List.of(TMMItems.KNIFE.getDefaultInstance());
        }
        if (role == ModRoles.EVERLY || role == ModRoles.YOZORA || role == ModRoles.BAIYU) {
            return List.of(TMMItems.REVOLVER.getDefaultInstance());
        }
        if (role == ModRoles.HOSHIZORA) {
            return List.of(HoshizoraRole.createInitialRifle());
        }
        if (role == ModRoles.SHENWU_BINGFENG) {
            return List.of(ModItems.FAKE_REVOLVER.getDefaultInstance(), ModItems.FAKE_KNIFE.getDefaultInstance());
        }
        if (role == ModRoles.XIANMIAO) {
            return List.of(ModItems.FAKE_REVOLVER.getDefaultInstance());
        }
        if (role == ModRoles.YOUXI) {
            return List.of(ModItems.YOUXI_CORNFLOWER.getDefaultInstance());
        }
        return List.of();
    }

    public static boolean giveInitialItems(Player player, SRERole role) {
        if (role == ModRoles.HAKUKO_FOX) { HakukoFoxRole.giveInitialItems(player); return true; }
        if (role == ModRoles.EVERLY) { EverlyRole.giveInitialItems(player); return true; }
        if (role == ModRoles.HOSHIZORA) { HoshizoraRole.giveInitialItems(player); return true; }
        if (role == ModRoles.SHENWU_BINGFENG) { ShenwuBingfengRole.giveInitialItems(player); return true; }
        if (role == ModRoles.YOZORA) { YozoraRole.giveInitialItems(player); return true; }
        if (role == ModRoles.XIANMIAO) { XianmiaoRole.giveInitialItems(player); return true; }
        if (role == ModRoles.YUZU_FENGLING) { YuzuFenglingRole.giveInitialItems(player); return true; }
        if (role == ModRoles.BAIYU) { BaiyuRole.giveInitialItems(player); return true; }
        if (role == ModRoles.AYERS) { AyersRole.giveInitialItems(player); return true; }
        if (role == ModRoles.YOUXI && player instanceof net.minecraft.server.level.ServerPlayer owner) {
            YouxiRole.giveInitialItems(owner);
            return true;
        }
        return false;
    }
}
