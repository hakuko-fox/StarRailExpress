package org.agmas.noellesroles.role;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 只保存已经通过防御判定的结算，期满后取出一次，不重新发起攻击。 */
final class LastGasp {
    private static final Logger LOGGER = LoggerFactory.getLogger(LastGasp.class);
    static final int DURATION = 60;
    private record Pending(long deadline, Consumer<ServerPlayer> finish) {}
    private final Map<UUID, Pending> waiting = new ConcurrentHashMap<>();

    boolean begin(UUID id, long now, Consumer<ServerPlayer> finish) {
        return waiting.putIfAbsent(id, new Pending(now + DURATION, finish)) == null;
    }

    boolean active(UUID id) {
        return waiting.containsKey(id);
    }

    Consumer<ServerPlayer> takeDue(UUID id, long now) {
        Pending pending = waiting.get(id);
        if (pending == null || now < pending.deadline() || !waiting.remove(id, pending)) return null;
        return pending.finish();
    }

    /** 通知失败不影响死亡结算。已经开始的结算不能重放，以免重复触发其他角色的事件。 */
    void finishDue(UUID id, long now, ServerPlayer player, Runnable notifyPlayer) {
        var finish = takeDue(id, now);
        if (finish == null) return;
        try {
            notifyPlayer.run();
        } catch (RuntimeException failure) {
            LOGGER.warn("无法通知玩家 {} 回光返照已结束", id, failure);
        }
        try {
            finish.accept(player);
        } catch (RuntimeException failure) {
            LOGGER.error("玩家 {} 的回光返照结算出现异常", id, failure);
        }
    }

    void cancel(UUID id) {
        waiting.remove(id);
    }

    void clear() {
        waiting.clear();
    }
}
