package org.agmas.noellesroles.game.roles.vtuber;

import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.content.entity.PlayerBodyEntity;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import org.agmas.noellesroles.init.ModEffects;
import org.agmas.noellesroles.role.vtuber.VtuberTraits;
import org.agmas.noellesroles.utils.RoleUtils;
import org.jetbrains.annotations.Nullable;

public final class FoxCorpsePrivacy {
    private FoxCorpsePrivacy() {}

    public static boolean applies(SRERole victimRole, @Nullable Player killer) {
        return VtuberTraits.isFox(victimRole)
                || (killer != null && VtuberTraits.isFox(RoleUtils.getPlayerRole(killer)));
    }

    public static void mark(PlayerBodyEntity body) {
        body.addEffect(ModEffects.of(ModEffects.FOX_BODY_HIDDEN, -1, 0, false, false, false));
    }

    public static Component hiddenText() {
        return Component.translatable("message.noellesroles.vtuber.fox_hidden");
    }

    /** For skills whose result would identify the hidden killer, role or death reason. */
    public static boolean denyReading(PlayerBodyEntity body, Player viewer) {
        if (!body.getComponent().isFoxHidden()) return false;
        viewer.displayClientMessage(Component.translatable("message.noellesroles.vtuber.fox_unreadable"), true);
        return true;
    }

    /** Saves and replacement bodies copy this tag, without relying on the original entity's effects. */
    public static void writeForStorage(CompoundTag tag, boolean hidden, @Nullable String owner,
            ResourceLocation role, String reason) {
        if (owner != null) tag.putString("oname", owner);
        tag.putBoolean("FoxHidden", hidden);
        tag.putString("playerRole", role.toString());
        tag.putString("DeathReason", reason);
    }

    /** Tracking clients receive only the permitted fields. */
    public static void writeForTracking(CompoundTag tag, boolean hidden, ResourceLocation role, String reason) {
        tag.putBoolean("FoxHidden", hidden);
        if (hidden) {
            tag.remove("playerRole");
            tag.remove("DeathReason");
        } else {
            if (role != null) tag.putString("playerRole", role.toString());
            if (reason != null) tag.putString("DeathReason", reason);
        }
    }
}
