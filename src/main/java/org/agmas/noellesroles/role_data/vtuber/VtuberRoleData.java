package org.agmas.noellesroles.role_data.vtuber;

import io.wifi.starrailexpress.api.data.RoleData;
import io.wifi.starrailexpress.api.data.RoleDataContext;
import io.wifi.starrailexpress.api.impl.SimpleRoleData;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import io.wifi.starrailexpress.game.GameUtils;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import org.agmas.noellesroles.init.ModEffects;

/** Synced visual state shared by VTuber roles with animal forms. */
public class VtuberRoleData extends SimpleRoleData {
    public static final int NONE = 0;
    public static final int BLOOD_FOX = 1;
    public static final int YOZORA_CAT = 2;

    private int disguise;
    private long menuCooldownUntil;
    private String markedTargetName = "";
    private java.util.UUID knifeGrant;
    public boolean ayersEvil;
    private boolean hoshizoraBlocked;
    private boolean yuzuSleepWeaponBlocked;

    // Server-only state belongs to the current role and is never broadcast.
    public long weaponBlockedUntil;
    public long nextAllianceRoll;
    public long nextTremble;
    public long nextMoveReverse;
    public long nextMouseReverse;
    public long sleepDeadline;
    public OldAge ziyuanOldAge;
    public long yuzuSleepDeadline;
    public int passerbyTicks;
    public int yozoraDeathNotices;
    public long ayersNextSwitch;
    public Boolean ayersFastMode;
    public long bloodFoxLastConsume;
    private long hoshizoraWeaponBlockedUntil;
    public boolean kanaParty;
    public int kanaInitialPlayers;
    public final Map<UUID, KanaVoice> kanaAffected = new HashMap<>();
    public java.util.UUID baiyuMarkedTarget;

    public void restoreAyersVision() {
        if (ayersEvil) grantBlindVision();
    }

    void grantBlindVision() {
        player.addEffect(new MobEffectInstance(ModEffects.BLIND_VISION, -1, 0, false, false, true));
    }

    /** 只有佳奈亲自添加的实例才归她清理。原版会把同类变声合并到这个实例中。 */
    public static final class KanaVoice {
        private final MobEffectInstance effect;
        private long temporaryUntil;

        public KanaVoice(MobEffectInstance effect) {
            this.effect = effect;
        }

        public static void beforeTemporaryVoice(ServerPlayer target, MobEffectInstance voice) {
            if (voice.getAmplifier() != 0) return;
            var current = target.getEffect(voice.getEffect());
            if (current == null) return;
            for (ServerPlayer owner : target.serverLevel().players()) {
                var data = RoleData.getNullable(VtuberRoleData.class, owner);
                var kana = data == null ? null : data.kanaAffected.get(target.getUUID());
                if (kana != null) kana.noteTemporaryVoice(current, target.tickCount, voice.getDuration());
            }
        }

        void noteTemporaryVoice(MobEffectInstance current, int tick, int duration) {
            if (effect == current) temporaryUntil = Math.max(temporaryUntil, (long) tick + duration);
        }

        private void release(ServerPlayer target) {
            var voice = effect.getEffect();
            release(target.getEffect(voice), target.tickCount, () -> target.removeEffect(voice), target::addEffect);
        }

        void release(MobEffectInstance current, int tick, Runnable remove, Consumer<MobEffectInstance> restore) {
            if (current != effect) return;
            // 高等级变声覆盖时，原版会把佳奈的永久效果藏在下层。只还原仍生效的外来层。
            MobEffectInstance stronger = current.getAmplifier() > 0 ? new MobEffectInstance(current) : null;
            remove.run();
            // 同级限时效果会被永久效果吞掉，按原到期时间补回剩余时长。
            if (temporaryUntil > tick) {
                restore.accept(new MobEffectInstance(effect.getEffect(), (int) (temporaryUntil - tick),
                        0, false, false, true));
            }
            if (stronger != null) restore.accept(stronger);
        }
    }

    /** Keep the completed roll through revival. Only a fresh role state can roll again. */
    public static final class OldAge {
        private long deathAt;

        public OldAge(long now, float roll) {
            if (roll < 0.8F) deathAt = now + 180 * 20L;
        }

        public boolean consume(long now) {
            if (deathAt == 0 || now < deathAt) return false;
            deathAt = 0;
            return true;
        }
    }

    public long getMenuCooldownUntil() { return menuCooldownUntil; }

    public long getMenuCooldownSeconds() {
        return Math.max(0L, (menuCooldownUntil - GameUtils.getTicksFromGameStart(player.level()) + 19L) / 20L);
    }

    public void setMenuCooldownUntil(long until) {
        menuCooldownUntil = until;
        sync();
    }

    public String getMarkedTargetName() {
        return markedTargetName;
    }

    public void setMarkedTargetName(String name) {
        markedTargetName = name;
        sync();
    }

    public java.util.UUID getKnifeGrant() {
        return knifeGrant;
    }

    public void setKnifeGrant(java.util.UUID grant) {
        knifeGrant = grant;
        sync();
    }

    public VtuberRoleData(RoleDataContext context) {
        super(context);
        // 服务端由组件挂载后调用 init()。客户端只读取同步状态。
    }

    @Override
    public boolean shouldSyncWith(ServerPlayer other) {
        return this instanceof AnimalFormRoleData || other == player;
    }

    public int getDisguise() {
        return disguise;
    }

    public boolean isDisguised() {
        return disguise != NONE;
    }

    public void setDisguise(int disguise) {
        if (applyDisguise(disguise)) sync();
    }

    private boolean applyDisguise(int next) {
        if (disguise == next) return false;
        disguise = next;
        refreshDimensions();
        return true;
    }

    void refreshDimensions() {
        player.refreshDimensions();
    }

    /** 变身提供速度等级下限，不添加或移除糖果和其他角色给予的速度效果。 */
    public static float speedMultiplier(int disguise, MobEffectInstance speed) {
        int formLevel = switch (disguise) {
            case BLOOD_FOX -> 2;
            case YOZORA_CAT -> 3;
            default -> 0;
        };
        return 1.0F + 0.25F * Math.max(formLevel, speed == null ? 0 : speed.getAmplifier() + 1);
    }

    public boolean isYuzuSleepWeaponBlocked() {
        return yuzuSleepWeaponBlocked;
    }

    public boolean updateYuzuSleep(long now, boolean sleeping) {
        if (sleeping) yuzuSleepDeadline = now + org.agmas.noellesroles.role.vtuber.YuzuFenglingRole.SLEEP_DEADLINE_TICKS;
        boolean blocked = !sleeping && now >= yuzuSleepDeadline;
        if (blocked != yuzuSleepWeaponBlocked) {
            yuzuSleepWeaponBlocked = blocked;
            sync();
        }
        return blocked;
    }

    public boolean isHoshizoraBlocked() {
        return hoshizoraBlocked;
    }

    /** 仅同步禁用和解禁两个状态变化，持续靠近时由服务端延长计时。 */
    public void updateHoshizoraProximity(long now, boolean nearby) {
        if (nearby) hoshizoraWeaponBlockedUntil = now + 20L;
        boolean blocked = now < hoshizoraWeaponBlockedUntil;
        if (hoshizoraBlocked != blocked) {
            hoshizoraBlocked = blocked;
            sync();
        }
    }

    @Override
    public void init() {
        menuCooldownUntil = 0L;
        markedTargetName = "";
        knifeGrant = null;
        applyDisguise(NONE);
        resetServerState();
    }

    @Override
    public void clear() {
        if (player instanceof ServerPlayer serverPlayer) {
            kanaAffected.forEach((uuid, voice) -> {
                ServerPlayer target = serverPlayer.getServer().getPlayerList().getPlayer(uuid);
                if (target != null) voice.release(target);
            });
        }
        applyDisguise(NONE);
        yuzuSleepWeaponBlocked = false;
        hoshizoraBlocked = false;
        hoshizoraWeaponBlockedUntil = 0;
        ayersEvil = false;
        kanaAffected.clear();
        knifeGrant = null;
        markedTargetName = "";
        menuCooldownUntil = 0;
        if (player instanceof ServerPlayer) sync();
    }

    private void resetServerState() {
        long now = player.level().getGameTime();
        nextAllianceRoll = now;
        nextTremble = now + 15 * 20L;
        nextMoveReverse = now + 50 * 20L;
        nextMouseReverse = now + 60 * 20L;
        ziyuanOldAge = null;
        sleepDeadline = now + 60 * 20L;
        ayersEvil = false;
        yuzuSleepDeadline = now + org.agmas.noellesroles.role.vtuber.YuzuFenglingRole.SLEEP_DEADLINE_TICKS;
        bloodFoxLastConsume = now;
        ayersNextSwitch = 0;
        ayersFastMode = null;
        weaponBlockedUntil = 0;
        yuzuSleepWeaponBlocked = false;
        passerbyTicks = 0;
        yozoraDeathNotices = 0;
        hoshizoraBlocked = false;
        hoshizoraWeaponBlockedUntil = 0;
        kanaParty = false;
        kanaInitialPlayers = SREGameWorldComponent.KEY.get(player.level()).getPlayerCount();
        baiyuMarkedTarget = null;
    }

    @Override
    public void writeToSyncNbt(CompoundTag tag, HolderLookup.Provider provider) {
        tag.putBoolean("AyersEvil", ayersEvil);
        tag.putBoolean("HoshizoraBlocked", hoshizoraBlocked);
        tag.putBoolean("YuzuSleepWeaponBlocked", yuzuSleepWeaponBlocked);
        tag.putInt("Disguise", disguise);
        tag.putLong("MenuCooldownUntil", menuCooldownUntil);
        tag.putString("MarkedTargetName", markedTargetName);
        if (knifeGrant != null) {
            tag.putUUID("KnifeGrant", knifeGrant);
        }
    }

    @Override
    public void readFromSyncNbt(CompoundTag tag, HolderLookup.Provider provider) {
        ayersEvil = tag.getBoolean("AyersEvil");
        hoshizoraBlocked = tag.getBoolean("HoshizoraBlocked");
        yuzuSleepWeaponBlocked = tag.getBoolean("YuzuSleepWeaponBlocked");
        applyDisguise(tag.getInt("Disguise"));
        menuCooldownUntil = tag.getLong("MenuCooldownUntil");
        markedTargetName = tag.getString("MarkedTargetName");
        knifeGrant = tag.hasUUID("KnifeGrant") ? tag.getUUID("KnifeGrant") : null;
    }

}
