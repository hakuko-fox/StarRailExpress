package io.wifi.starrailexpress.game.modes;

import io.wifi.starrailexpress.game.data.ModifierRotationSavedData;
import org.agmas.harpymodloader.modifiers.SREModifier;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/** Shared by the initial draw and the partial redraw in class change mode. */
final class ModifierAssignments {
    private ModifierAssignments() {}

    static Map<SREModifier, Set<UUID>> takeForced(Map<UUID, List<SREModifier>> pending, boolean startingRound) {
        // A request made during play belongs to the next round, even if a redraw happens first.
        if (!startingRound) return Map.of();
        Map<SREModifier, Set<UUID>> byModifier = new HashMap<>();
        pending.forEach((player, modifiers) -> {
            if (modifiers != null) {
                for (var modifier : modifiers) {
                    byModifier.computeIfAbsent(modifier, ignored -> new HashSet<>()).add(player);
                }
            }
        });
        pending.clear();
        return byModifier;
    }

    static Map<SREModifier, Integer> retainedCounts(Collection<Set<SREModifier>> remaining) {
        Map<SREModifier, Integer> counts = new HashMap<>();
        for (var modifiers : remaining) {
            for (var modifier : modifiers) counts.merge(modifier, 1, Integer::sum);
        }
        return counts;
    }

    static int drawLimit(int desired, int maximum, int retained) {
        if (maximum == -2) return desired;
        return Math.min(desired, Math.max(0, maximum - retained));
    }

    static void finish(Runnable adjustForMode, ModifierRotationSavedData rotation,
            Map<UUID, Set<SREModifier>> assignments, Collection<UUID> players, Predicate<SREModifier> enabled) {
        adjustForMode.run();
        if (!rotation.isEnabled()) return;
        Set<SREModifier> finalModifiers = new HashSet<>();
        for (var player : players) finalModifiers.addAll(assignments.getOrDefault(player, Set.of()));
        for (var modifier : finalModifiers) {
            if (enabled.test(modifier)) rotation.markPlayed(modifier.identifier().toString());
        }
    }
}
