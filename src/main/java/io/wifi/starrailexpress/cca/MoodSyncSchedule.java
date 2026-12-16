package io.wifi.starrailexpress.cca;

/** Coalesce small explicit mood changes without depending on the task tick or regeneration. */
final class MoodSyncSchedule {
    private long nextSmallUpdate;
    private boolean pending;

    boolean changed(float previous, float current, int tick) {
        if (previous == current) return false;
        pending = true;
        return current == 0f || Math.abs(previous - current) > 0.01f || due(tick);
    }

    boolean due(int tick) {
        return pending && tick >= nextSmallUpdate;
    }

    void sent(int tick) {
        nextSmallUpdate = tick + 5L;
        pending = false;
    }
}
