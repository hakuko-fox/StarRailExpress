package org.agmas.noellesroles.role.vtuber;

import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import org.agmas.noellesroles.game.roles.vtuber.VtuberV21Rules;

/** A decoy waives all weapon cooldowns written by that hit, including linked knife cooldowns. */
public final class VtuberWeaponCooldowns {
    private static final ThreadLocal<UUID> DECOY_ATTACKER = new ThreadLocal<>();
    private VtuberWeaponCooldowns() {}

    public static void afterHit(UUID attacker, boolean decoy, Runnable cooldowns) {
        UUID previous = DECOY_ATTACKER.get();
        DECOY_ATTACKER.set(decoy ? attacker : null);
        try {
            cooldowns.run();
        } finally {
            if (previous == null) DECOY_ATTACKER.remove();
            else DECOY_ATTACKER.set(previous);
        }
    }

    public static boolean hitDecoy(UUID attacker) {
        return attacker.equals(DECOY_ATTACKER.get());
    }

    public static int adjust(ServerPlayer player, Item item, int ticks) {
        if (!VtuberRoleSupport.isWeapon(item)) return ticks;
        var game = SREGameWorldComponent.KEY.get(player.level());
        var role = game.getRole(player);
        return VtuberV21Rules.weaponCooldown(ticks,
                game.isRunning() && role != null ? role.identifier().getPath() : "",
                AyersRole.isEvil(player), hitDecoy(player.getUUID()));
    }
}
