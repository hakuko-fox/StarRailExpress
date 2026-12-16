package org.agmas.noellesroles.role.vtuber;

import io.wifi.starrailexpress.api.CustomWinnerRole;
import io.wifi.starrailexpress.api.VictoryExclusionApi;
import io.wifi.starrailexpress.cca.SREGameRoundEndComponent.CustomWinner;
import io.wifi.starrailexpress.game.GameUtils;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.agmas.noellesroles.utils.RoleUtils;

/** Only the player who satisfied the role's objective claims this victory. */
abstract class VtuberSoloWinnerRole extends CustomWinnerRole {
    VtuberSoloWinnerRole(ResourceLocation id, int color, boolean innocent, boolean killer,
            MoodType mood, int sprint, boolean seeTime) {
        super(id, color, innocent, killer, mood, sprint, seeTime);
    }

    final CustomWinner winnerFor(UUID playerId) {
        return new CustomWinner(identifier().getPath(), playerId);
    }

    @Override
    public final void win(ServerPlayer player) {
        RoleUtils.individualWinnerWin(player.serverLevel(), winnerFor(player.getUUID()), color());
    }

    final boolean hasOtherSurvivor(ServerPlayer self, Predicate<ServerPlayer> qualifies) {
        return hasOtherSurvivor(self, self.serverLevel().players(), GameUtils::isPlayerAliveAndSurvival,
                other -> VictoryExclusionApi.isExcluded(other, identifier()), qualifies);
    }

    static <P> boolean hasOtherSurvivor(P self, Iterable<P> players, Predicate<P> alive,
            Predicate<P> excluded, Predicate<P> qualifies) {
        for (P other : players) {
            if (other != self && alive.test(other) && !excluded.test(other) && qualifies.test(other)) {
                return true;
            }
        }
        return false;
    }
}
