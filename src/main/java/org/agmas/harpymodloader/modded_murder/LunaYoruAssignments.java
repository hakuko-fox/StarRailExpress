package org.agmas.harpymodloader.modded_murder;

import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.api.TMMRoles;
import io.wifi.starrailexpress.cca.SRERoleWorldComponent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.agmas.harpymodloader.Harpymodloader;
import org.agmas.noellesroles.role.ModRoles;
import org.agmas.noellesroles.role.vtuber.LunaRole;
import org.agmas.noellesroles.role.vtuber.YoruRole;

/** Keep natural pairs intact when a later selection step changes or drops seats. */
public final class LunaYoruAssignments {
    private LunaYoruAssignments() {}

    public static boolean isMember(SRERole role) {
        return role instanceof LunaRole || role instanceof YoruRole;
    }

    public static int replacementPriority(SRERole role) {
        if (isMember(role)) return 1;
        return role.hasOccupationRoleRelation() ? 2 : 0;
    }

    public static void finishDraw(Map<Player, SRERole> roles) {
        balance(roles, player -> true,
                player -> Harpymodloader.FORCED_MODDED_ROLE.get(player.getUUID()) == roles.get(player),
                ModRoles.LUNA, ModRoles.YORU, TMMRoles.CIVILIAN);
    }

    public static void finishDraft(ServerLevel level, Map<UUID, SRERole> roles) {
        // Only online participants will actually receive the selected role.
        balance(roles, id -> level.getPlayerByUUID(id) instanceof ServerPlayer player && !player.isRemoved(),
                id -> Harpymodloader.FORCED_MODDED_ROLE.get(id) == roles.get(id),
                ModRoles.LUNA, ModRoles.YORU, TMMRoles.CIVILIAN);
    }

    public static void finishCustom(ServerLevel level, SRERoleWorldComponent component) {
        // Custom picks are committed immediately. Include existing offline assignments on reconnect.
        var roles = new HashMap<>(component.getRoles());
        balance(roles, id -> true, id -> level.getPlayerByUUID(id) == null
                        || Harpymodloader.FORCED_MODDED_ROLE.get(id) == roles.get(id),
                ModRoles.LUNA, ModRoles.YORU, TMMRoles.CIVILIAN);
        roles.forEach((id, role) -> {
            if (role != component.getRole(id)) component.addRole(id, role, false);
        });
    }

    static <P> void balance(Map<P, SRERole> roles, Predicate<P> assigned, Predicate<P> fixed,
            SRERole luna, SRERole yoru, SRERole civilian) {
        var lunas = new ArrayList<P>();
        var yorus = new ArrayList<P>();
        var spare = new ArrayList<P>();
        int difference = 0;
        for (var entry : roles.entrySet()) {
            P player = entry.getKey();
            SRERole role = entry.getValue();
            if (role != luna && role != yoru && role != civilian) continue;
            if (!assigned.test(player)) continue;
            if (role == luna) difference++;
            if (role == yoru) difference--;
            if (fixed.test(player)) continue;
            if (role == luna) lunas.add(player);
            else if (role == yoru) yorus.add(player);
            else spare.add(player);
        }
        // A single administrator override may intentionally stand alone. Only repair
        // imbalances also present among the freely assigned seats.
        int freeDifference = lunas.size() - yorus.size();
        if (Integer.signum(difference) != Integer.signum(freeDifference)) return;
        var surplus = difference > 0 ? lunas : yorus;
        SRERole missing = difference > 0 ? yoru : luna;
        int repairs = Math.min(Math.abs(difference), Math.abs(freeDifference));
        for (int i = 0; i < repairs; i++) {
            if (!spare.isEmpty()) roles.put(spare.removeLast(), missing);
            else roles.put(surplus.removeLast(), civilian);
        }
    }
}
