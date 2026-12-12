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

    /** World saves keep the true identity. Tracking clients receive only the permitted fields. */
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
