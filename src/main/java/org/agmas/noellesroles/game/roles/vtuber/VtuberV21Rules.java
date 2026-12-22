package org.agmas.noellesroles.game.roles.vtuber;

import java.util.Set;

/** v2.1 的纯数值规则，供运行逻辑和边界测试共用。 */
public final class VtuberV21Rules {
    public static final int MAX_STONE_ENERGY = 2000;
    private static final Set<String> CATS = Set.of("xianmiao", "mochen", "meowlen", "yozora", "yoru", "ziyuan");

    private VtuberV21Rules() {}
    public static float movementMultiplier(String role, boolean sprinting, boolean gabingSlow, boolean decoySlow) {
        float multiplier = switch (role) {
            case "ziyuan" -> 0.2F;
            case "lavanaii" -> sprinting ? 2F : 0.75F;
            default -> 1F;
        };
        if (gabingSlow) multiplier *= 0.13F;
        if (decoySlow) multiplier *= 0.5F;
        return multiplier;
    }
    public static float staminaMultiplier(boolean demon, int boostAmplifier) {
        return Math.max(demon ? 1.2F : 1F, 1F + 0.35F * (boostAmplifier + 1));
    }
    /** 修饰符与外部药水取较高等级，不修改药水本身或延长其持续时间。 */
    public static float staminaMultiplier(boolean demon, int potion, boolean vigorous, boolean neutralUnyielding) {
        int modifier = neutralUnyielding ? 1 : vigorous ? 0 : -1;
        return staminaMultiplier(demon, Math.max(potion, modifier));
    }
    public static float recoveryMultiplier(int potion, boolean vigorous) {
        int amplifier = Math.max(potion, vigorous ? 0 : -1);
        return 1F + 0.75F * (amplifier + 1);
    }
    public static boolean isCat(String role) { return CATS.contains(role); }
    public static int taskReward(String role, int base) { return isCat(role) ? base + base / 2 : base; }
    public static boolean isKnifeDeath(String path) { return path.contains("knife") || path.equals("katana"); }

    public static boolean openingBlocksKill(long elapsedTicks, boolean otherPlayer) {
        return otherPlayer && elapsedTicks < 30 * 20;
    }

    public static int stoneEnergy(int energy, boolean petrified, int ticks) {
        return (int) Math.max(0L, Math.min(MAX_STONE_ENERGY, (long) energy + (petrified ? -4L : 1L) * ticks));
    }
    public static int taskGoal(int players) { return (players * 7 + 9) / 10; }
    public static int weaponCooldown(int ticks, String role, boolean evil, boolean decoyHit) {
        if (decoyHit || (role.equals("ayers") && evil)) return 0;
        return role.equals("yuzu_fengling") ? Math.round(ticks * 0.7F) : ticks;
    }
    /** 只延后直接命中。误杀惩罚和反噬须立即结算，即使已有待结算的伤害。 */
    public static long fatalDeadline(long current, long now, String reason) {
        return switch (reason) {
            case "revolver_shot", "derringer_shot", "gun_shot", "sniper_rifle", "short_shotgun",
                    "zero_one_five_shot", "execute", "halloween_fright_gun" -> fatalDeadline(current, now, true);
            default -> isKnifeDeath(reason) ? fatalDeadline(current, now, false) : 0L;
        };
    }
    public static long fatalDeadline(long current, long now, boolean gun) {
        long candidate = now + fatalDelayTicks(gun);
        return current == 0 ? candidate : Math.min(current, candidate);
    }
    public static int fatalDelayTicks(boolean gun) { return (gun ? 10 : 15) * 20; }
}
