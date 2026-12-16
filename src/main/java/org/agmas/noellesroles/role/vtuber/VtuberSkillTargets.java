package org.agmas.noellesroles.role.vtuber;

import java.util.Collection;
import java.util.Comparator;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

final class VtuberSkillTargets {
    private VtuberSkillTargets() {}

    static <T> T nearest(Collection<T> players, Predicate<T> eligible, ToDoubleFunction<T> distance) {
        return players.stream().filter(eligible).min(Comparator.comparingDouble(distance)).orElse(null);
    }

    /** 两名目标都有效才触发一次技能前事件，避免只启动一场考试。 */
    static <T> boolean startPair(T first, T second, Predicate<T> eligible,
            BooleanSupplier beforeUse, Consumer<T> start) {
        if (first == null || second == null || Objects.equals(first, second)
                || !eligible.test(first) || !eligible.test(second) || !beforeUse.getAsBoolean()) return false;
        start.accept(first);
        start.accept(second);
        return true;
    }
}
