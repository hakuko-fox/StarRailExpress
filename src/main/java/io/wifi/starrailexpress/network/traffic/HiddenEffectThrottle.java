package io.wifi.starrailexpress.network.traffic;

import java.util.HashMap;
import java.util.Map;

/** Renewal history for one recipient, discarded when that connection closes. */
public final class HiddenEffectThrottle {
    private record Update(int amplifier, long nextRenewal) {}

    private final Map<Integer, Map<Integer, Update>> entities = new HashMap<>();

    public synchronized boolean allow(int entityId, int effectId, int amplifier, long now, int intervalTicks,
            int durationTicks) {
        Map<Integer, Update> effects = entities.computeIfAbsent(entityId, ignored -> new HashMap<>());
        Update last = effects.get(effectId);
        if (last != null && last.amplifier() == amplifier && now < last.nextRenewal()) return false;
        int interval = durationTicks < 0 ? intervalTicks : Math.min(intervalTicks, Math.max(1, durationTicks / 2));
        effects.put(effectId, new Update(amplifier, now + interval * 50L));
        return true;
    }

    public synchronized void remove(int entityId, int effectId) {
        Map<Integer, Update> effects = entities.get(entityId);
        if (effects == null) return;
        effects.remove(effectId);
        if (effects.isEmpty()) entities.remove(entityId);
    }

    public synchronized void forgetEntity(int entityId) {
        entities.remove(entityId);
    }
}
