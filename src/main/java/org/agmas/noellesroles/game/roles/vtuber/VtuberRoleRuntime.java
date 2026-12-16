package org.agmas.noellesroles.game.roles.vtuber;

import io.wifi.starrailexpress.api.RoleSkill;
import io.wifi.starrailexpress.api.data.RoleData;
import io.wifi.starrailexpress.cca.AreasWorldComponent;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import io.wifi.starrailexpress.content.block_entity.PlateTrayBlockEntity;
import io.wifi.starrailexpress.content.entity.PlayerBodyEntity;
import io.wifi.starrailexpress.event.AllowPlayerDeath;
import io.wifi.starrailexpress.event.AllowPlayerDeathWithKiller;
import io.wifi.starrailexpress.event.GameplayExtensionEvents;
import io.wifi.starrailexpress.event.ItemGameplayEvents;
import io.wifi.starrailexpress.event.OnGameEnd;
import io.wifi.starrailexpress.event.OnGameTrueStarted;
import io.wifi.starrailexpress.event.OnPlayerDeath;
import io.wifi.starrailexpress.event.OnPlayerDeathWithKiller;
import io.wifi.starrailexpress.game.GameUtils;
import io.wifi.starrailexpress.index.SREDataComponentTypes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.agmas.noellesroles.Noellesroles;
import org.agmas.noellesroles.content.entity.PuppeteerBodyEntity;
import org.agmas.noellesroles.init.ModEffects;
import org.agmas.noellesroles.role.ModRoles;
import org.agmas.noellesroles.role.vtuber.BloodFoxRole;
import org.agmas.noellesroles.role.vtuber.KanaRole;
import org.agmas.noellesroles.role.vtuber.MaolunRole;
import org.agmas.noellesroles.role.vtuber.VtuberRoleSupport;
import org.agmas.noellesroles.role_data.vtuber.VtuberRoleData;
import org.agmas.noellesroles.utils.MoneyUtils;

/** Shared round runtime for the VTuber roster's server-only passives and skills. */
public final class VtuberRoleRuntime {
    private static final Map<UUID, ForcedMovement> FORCED_MOVEMENTS = new HashMap<>();
    private static final Map<UUID, Long> LAST_DEATH_TICK = new HashMap<>();
    private static final Map<UUID, Deque<PlayerSnapshot>> PLAYER_SNAPSHOTS = new HashMap<>();
    private static final Map<GlobalPos, UUID> FOOD_TRAPS = new HashMap<>();
    private static final Set<UUID> SYMBIOSIS_GUARD = new HashSet<>();
    private static final ResourceLocation SYMBIOSIS =
            ResourceLocation.fromNamespaceAndPath(Noellesroles.MOD_ID, "luna_yoru_symbiosis");
    // Poison, pushes and similar recent damage must not supply an inferred killer either.
    static final GameplayExtensionEvents.KillGate ALLOW_KILLER_RESOLUTION =
            (victim, body, killer, reason, forced) -> !SYMBIOSIS.equals(reason);
    private static boolean registered;

    record ForcedMovement(UUID source, ResourceKey<Level> dimension, boolean toward, long expiresAt) {
        static boolean canMove(boolean immobilized, boolean petrified) {
            return !immobilized && !petrified;
        }

        static boolean canMove(ServerPlayer player) {
            return canMove(player.hasEffect(ModEffects.MOVE_BANED),
                    org.agmas.noellesroles.role_data.vtuber.NineMuiRoleData.isPetrified(player));
        }

        static Vec3 stopHorizontal(Vec3 current) {
            return new Vec3(0, current.y, 0);
        }

        boolean active(long now, ResourceKey<Level> sourceDimension, ResourceKey<Level> targetDimension) {
            return now < expiresAt && dimension.equals(sourceDimension) && dimension.equals(targetDimension);
        }

        Vec3 horizontalVelocity(Vec3 sourcePos, Vec3 targetPos, float sourceYaw) {
            double dx = targetPos.x - sourcePos.x;
            double dz = targetPos.z - sourcePos.z;
            double distance = Math.hypot(dx, dz);
            if (distance == 0.0D) {
                return toward ? Vec3.ZERO : Vec3.directionFromRotation(0, sourceYaw).scale(0.23D);
            }
            double speed = toward ? -0.23D : 0.23D;
            return new Vec3(dx / distance * speed, 0, dz / distance * speed);
        }
    }

    record PlayerSnapshot(long tick, Vec3 position, float yRot, float xRot, float health,
            boolean alive) {
        boolean coversDeath(Long deathTick, long now) {
            return alive && deathTick != null && tick <= deathTick && deathTick <= now;
        }
    }

    private VtuberRoleRuntime() {
    }

    public static void register() {
        if (registered) {
            return;
        }
        registered = true;
        ServerTickEvents.END_SERVER_TICK.register(VtuberRoleRuntime::serverTick);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                PLAYER_SNAPSHOTS.remove(handler.getPlayer().getUUID()));
        OnGameTrueStarted.EVENT.register(VtuberRoleRuntime::resetRound);
        OnGameEnd.EVENT.register((level, game) -> resetRound(level));
        GameplayExtensionEvents.ALLOW_KILLER_RESOLUTION.register(ALLOW_KILLER_RESOLUTION);
        OnPlayerDeath.EVENT.register((victim, reason) -> handleDeath(victim));
        OnPlayerDeathWithKiller.EVENT.register((victim, killer, reason) -> {
            handleDeath(victim);
            KanaRole.handleKanaKill(killer);
        });
        AllowPlayerDeath.EVENT.register((victim, reason) -> BloodFoxRole.allowAnimalFormDeath(victim));
        AllowPlayerDeathWithKiller.EVENT.register((victim, killer, reason) -> BloodFoxRole.allowAnimalFormDeath(victim));
        ItemGameplayEvents.TRAY_SERVING.register((level, pos, serving) -> {
            markTrappedServing(FOOD_TRAPS, GlobalPos.of(level.dimension(), pos), serving, SREDataComponentTypes.OWNER);
        });
    }

    static void markTrappedServing(Map<GlobalPos, UUID> traps, GlobalPos tray, ItemStack serving,
            DataComponentType<String> ownerType) {
        UUID owner = traps.remove(tray);
        if (owner != null) serving.set(ownerType, owner.toString());
    }

    public static boolean isWeaponBlocked(Player player) {
        VtuberRoleData data = player == null ? null : RoleData.getNullable(VtuberRoleData.class, player);
        return data != null && (data.weaponBlockedUntil > player.level().getGameTime()
                || data.isYuzuSleepWeaponBlocked() || data.isDisguised());
    }

    public static boolean isAnimalDisguised(Player player) {
        return player != null && RoleData.getOptional(VtuberRoleData.class, player)
                .map(VtuberRoleData::isDisguised).orElse(false);
    }

    public static boolean useRewind(ServerPlayer caster, int seconds) {
        return useRewind(caster, seconds, 200);
    }

    public static boolean useRewind(ServerPlayer caster, int seconds, int cost) {
        return useRewind(caster, seconds, cost, true, -1, 0);
    }

    public static boolean useRewind(ServerPlayer caster, int seconds, int cost, boolean revive, int radius, int freezeTicks) {
        if (!GameUtils.isPlayerAliveAndSurvival(caster)) {
            return false;
        }
        int casterBalance = MoneyUtils.getBalance(caster);
        if (casterBalance < cost) {
            caster.displayClientMessage(Component.translatable(
                    "message.noellesroles.vtuber.not_enough_coins", cost), true);
            return false;
        }
        long now = caster.level().getGameTime();
        long targetTick = now - 20L * seconds;
        java.util.Set<UUID> freezeTargets = new java.util.HashSet<>();
        for (ServerPlayer target : caster.serverLevel().players()) {
            if (target != caster && GameUtils.isPlayerAliveAndSurvival(target)
                    && (radius < 0 || target.distanceToSqr(caster) <= radius * radius)) freezeTargets.add(target.getUUID());
        }
        int restored = 0;
        for (ServerPlayer player : caster.serverLevel().players()) {
            PlayerSnapshot snapshot = findSnapshot(player.getUUID(), targetTick);
            if (snapshot == null || !snapshot.alive()) {
                continue;
            }
            boolean wasDead = GameUtils.isPlayerEliminated(player);
            if (wasDead && (!revive || !snapshot.coversDeath(LAST_DEATH_TICK.get(player.getUUID()), now))) continue;
            boolean freeze = !wasDead && freezeTargets.contains(player.getUUID());
            if (!restoreSnapshot(player, snapshot, wasDead)) continue;
            if (freeze && freezeTicks > 0) player.addEffect(new MobEffectInstance(ModEffects.MOVE_BANED, freezeTicks, 0, false, false, true));
            restored++;
        }
        if (restored == 0) {
            return false;
        }
        MoneyUtils.addToBalance(caster, -cost);
        caster.displayClientMessage(Component.translatable(
                "message.noellesroles.time_rewind.restored", seconds, restored), true);
        return restored > 0;
    }

    public static boolean useFoodTrap(ServerPlayer player) {
        if (!(player.pick(5.0D, 0.0F, false) instanceof BlockHitResult hit)
                || !(player.level().getBlockEntity(hit.getBlockPos()) instanceof PlateTrayBlockEntity)) {
            player.displayClientMessage(Component.translatable("message.noellesroles.youjin.invalid_tray"), true);
            return false;
        }
        GlobalPos pos = GlobalPos.of(player.level().dimension(), hit.getBlockPos());
        if (FOOD_TRAPS.containsKey(pos) || !VtuberRoleSupport.deduct(player, 10)) {
            return false;
        }
        FOOD_TRAPS.put(pos, player.getUUID());
        player.displayClientMessage(Component.translatable("message.noellesroles.youjin.trap_set"), true);
        return true;
    }

    public static void onConsume(Player consumer, ItemStack stack) {
        if (!(consumer instanceof ServerPlayer player)) {
            return;
        }
        SREGameWorldComponent game = SREGameWorldComponent.KEY.get(player.level());
        if (game.isRole(player, ModRoles.BLOOD_FOX)) {
            RoleData.getOptional(VtuberRoleData.class, player)
                    .ifPresent(data -> data.bloodFoxLastConsume = player.level().getGameTime());
        }
        String ownerText = stack.get(SREDataComponentTypes.OWNER);
        if (ownerText == null || !stack.getOrDefault(SREDataComponentTypes.TRAY_ITEM, false)) {
            return;
        }
        try {
            UUID ownerUuid = UUID.fromString(ownerText);
            stack.remove(SREDataComponentTypes.OWNER);
            ServerPlayer owner = player.getServer().getPlayerList().getPlayer(ownerUuid);
            if (owner == null || !GameUtils.isPlayerAliveAndSurvival(owner)
                    || !SREGameWorldComponent.KEY.get(owner.level()).isRole(owner, ModRoles.YOUJIN)) {
                return;
            }
            int duration = 20 * 5;
            player.addEffect(new MobEffectInstance(MobEffects.CONFUSION, duration, 0,
                    false, false, true));
            MoneyUtils.addToBalance(owner, 20);
            owner.displayClientMessage(Component.translatable("message.noellesroles.youjin.trap_triggered",
                    player.getDisplayName()), true);
        } catch (IllegalArgumentException ignored) {
        }
    }

    public static void handleMenuSelection(ServerPlayer caster, UUID firstUuid, UUID secondUuid) {
        if (!GameUtils.isPlayerAliveAndSurvival(caster) || firstUuid == null
                || RoleData.getNullable(VtuberRoleData.class, caster) == null) {
            return;
        }
        if (RoleSkill.blockForSpectator(caster, false)) {
            caster.displayClientMessage(Component.translatable("message.tip.cant_use_skill"), true);
            return;
        }
        SREGameWorldComponent game = SREGameWorldComponent.KEY.get(caster.level());
        ServerPlayer first = caster.getServer().getPlayerList().getPlayer(firstUuid);
        ServerPlayer second = secondUuid == null ? null : caster.getServer().getPlayerList().getPlayer(secondUuid);
        if (game.isRole(caster, ModRoles.MAOLUN)) {
            MaolunRole.selectMeowlenTargets(caster, first, second);
        }
    }

    public static void applyForcedMovement(ServerPlayer caster, boolean toward, int ticks) {
        long expiresAt = caster.level().getGameTime() + ticks;
        for (ServerPlayer target : caster.serverLevel().players()) {
            if (target != caster && GameUtils.isPlayerAliveAndSurvival(target) && ForcedMovement.canMove(target)) {
                FORCED_MOVEMENTS.put(target.getUUID(), new ForcedMovement(caster.getUUID(),
                        caster.level().dimension(), toward, expiresAt));
            }
        }
    }

    private static void serverTick(MinecraftServer server) {
        MaolunRole.tickMaolunChallenges(server);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            SREGameWorldComponent game = SREGameWorldComponent.KEY.get(player.level());
            if (!game.isRunning() || game.getRole(player) == null) {
                FORCED_MOVEMENTS.remove(player.getUUID());
                continue;
            }
            long now = player.level().getGameTime();
            captureSnapshot(player, now);
            if (!GameUtils.isPlayerAliveAndSurvival(player)) {
                FORCED_MOVEMENTS.remove(player.getUUID());
                continue;
            }

            org.agmas.noellesroles.role.vtuber.VtuberTraits.tick(player);
            tickForcedMovement(server, player, now);

        }
    }

    private static void captureSnapshot(ServerPlayer player, long now) {
        PlayerSnapshot snapshot = new PlayerSnapshot(now, player.position(), player.getYRot(), player.getXRot(),
                player.getHealth(), GameUtils.isPlayerAliveAndSurvival(player));
        Deque<PlayerSnapshot> snapshots = PLAYER_SNAPSHOTS.computeIfAbsent(player.getUUID(), key -> new ArrayDeque<>());
        snapshots.addLast(snapshot);
        while (!snapshots.isEmpty() && snapshots.peekFirst().tick() < now - 20L * 61L) {
            snapshots.removeFirst();
        }
    }

    public static void rewindLivingPlayer(ServerPlayer player, int seconds) {
        if (!GameUtils.isPlayerAliveAndSurvival(player)) {
            return;
        }
        PlayerSnapshot snapshot = findSnapshot(player.getUUID(), player.level().getGameTime() - 20L * seconds);
        if (snapshot != null && snapshot.alive()) {
            restoreSnapshot(player, snapshot, false);
        }
    }

    private static PlayerSnapshot findSnapshot(UUID playerUuid, long targetTick) {
        return snapshotAt(PLAYER_SNAPSHOTS.get(playerUuid), targetTick);
    }

    static PlayerSnapshot snapshotAt(Deque<PlayerSnapshot> snapshots, long targetTick) {
        if (snapshots == null) {
            return null;
        }
        var iterator = snapshots.descendingIterator();
        while (iterator.hasNext()) {
            PlayerSnapshot snapshot = iterator.next();
            if (snapshot.tick() == targetTick) return snapshot;
            if (snapshot.tick() < targetTick) break;
        }
        return null;
    }

    private static boolean restoreSnapshot(ServerPlayer player, PlayerSnapshot snapshot, boolean wasDead) {
        if (wasDead) {
            GameUtils.revivePlayer(player, snapshot.position().x, snapshot.position().y, snapshot.position().z);
            if (GameUtils.isPlayerEliminated(player)) return false;
            var playArea = AreasWorldComponent.KEY.get(player.serverLevel()).getPlayArea().inflate(8.0D);
            for (PlayerBodyEntity body : player.serverLevel().getEntitiesOfClass(PlayerBodyEntity.class, playArea)) {
                if (player.getUUID().equals(body.getPlayerUuid())) {
                    body.discard();
                }
            }
        }
        player.teleportTo(player.serverLevel(), snapshot.position().x, snapshot.position().y, snapshot.position().z,
                Set.of(), snapshot.yRot(), snapshot.xRot());
        player.setHealth(Math.min(snapshot.health(), player.getMaxHealth()));
        // Transactions and role state are not rewound. Restoring inventory would duplicate
        // dropped/traded items; restoring effects alone would desync forms and their buffs.
        return true;
    }

    private static void tickForcedMovement(MinecraftServer server, ServerPlayer player, long now) {
        ForcedMovement movement = FORCED_MOVEMENTS.get(player.getUUID());
        if (movement == null) {
            return;
        }
        if (!ForcedMovement.canMove(player)) {
            // 推拉中途进入石化或定身时终止效果，保留原本的垂直速度。
            FORCED_MOVEMENTS.remove(player.getUUID());
            player.setDeltaMovement(ForcedMovement.stopHorizontal(player.getDeltaMovement()));
            player.hurtMarked = true;
            return;
        }
        ServerPlayer source = server.getPlayerList().getPlayer(movement.source());
        if (source == null || !movement.active(now, source.level().dimension(), player.level().dimension())
                || !GameUtils.isPlayerAliveAndSurvival(source)) {
            FORCED_MOVEMENTS.remove(player.getUUID());
            return;
        }
        Vec3 velocity = movement.horizontalVelocity(source.position(), player.position(), source.getYRot());
        if (velocity.lengthSqr() > 0.0D) {
            player.setDeltaMovement(velocity.x, player.getDeltaMovement().y, velocity.z);
            player.hurtMarked = true;
        }
    }

    private static void handleDeath(Player victim) {
        if (!(victim instanceof ServerPlayer dead) || dead.level() == null) {
            return;
        }
        long now = dead.level().getGameTime();
        if (LAST_DEATH_TICK.getOrDefault(dead.getUUID(), Long.MIN_VALUE) == now) {
            return;
        }
        LAST_DEATH_TICK.put(dead.getUUID(), now);
        SREGameWorldComponent game = SREGameWorldComponent.KEY.get(dead.level());
        for (ServerPlayer baiyu : dead.serverLevel().players()) {
            VtuberRoleData data = RoleData.getNullable(VtuberRoleData.class, baiyu);
            if (data == null || !dead.getUUID().equals(data.baiyuMarkedTarget)) continue;
            if (GameUtils.isPlayerAliveAndSurvival(baiyu) && game.isRole(baiyu, ModRoles.BAIYU)) {
                baiyu.playNotifySound(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_PLING.value(),
                        net.minecraft.sounds.SoundSource.PLAYERS, 1.0F, 1.0F);
                baiyu.displayClientMessage(Component.translatable(
                        "message.noellesroles.baiyu.target_died", dead.getName()), true);
            }
            data.baiyuMarkedTarget = null;
            data.setMarkedTargetName("");
        }
        if (game.isRole(dead, ModRoles.LUNA) || game.isRole(dead, ModRoles.YORU)) {
            killSymbioticPair(dead);
        }
    }

    private static void killSymbioticPair(ServerPlayer dead) {
        if (!SYMBIOSIS_GUARD.add(dead.getUUID())) {
            return;
        }
        try {
            ServerPlayer counterpart = org.agmas.noellesroles.role_data.vtuber.LunaYoruPairData.findPartner(dead);
            if (counterpart != null && !SYMBIOSIS_GUARD.contains(counterpart.getUUID())
                    && GameUtils.isPlayerAliveAndSurvival(counterpart)) {
                // Symbiosis is a passive death, so neither partner earns a kill or a team kill.
                GameUtils.forceKillPlayer(counterpart, true, null, SYMBIOSIS);
            }
        } finally {
            SYMBIOSIS_GUARD.remove(dead.getUUID());
        }
    }

    private static void resetRound(ServerLevel level) {
        FORCED_MOVEMENTS.clear();
        LAST_DEATH_TICK.clear();
        PLAYER_SNAPSHOTS.clear();
        FOOD_TRAPS.clear();
        SYMBIOSIS_GUARD.clear();
        org.agmas.noellesroles.role_data.vtuber.LunaYoruPairData.resetRound(level);
        for (ServerPlayer player : level.getServer().getPlayerList().getPlayers()) {
            RoleData.getOptional(VtuberRoleData.class, player).ifPresent(data -> {
                data.clear();
                data.init();
                data.sync();
            });
        }
        List<PuppeteerBodyEntity> decoys = new ArrayList<>();
        for (var entity : level.getAllEntities()) {
            if (entity instanceof PuppeteerBodyEntity body && body.isHalicDecoy()) {
                decoys.add(body);
            }
        }
        decoys.forEach(PuppeteerBodyEntity::discard);
    }

    /** Compatibility entry points used by the core knife payload. */
    public static boolean canUseKanaKnife(Player player) { return KanaRole.canUseKanaKnife(player); }
    public static void consumeKanaKnife(ServerPlayer player) { KanaRole.consumeKanaKnife(player); }
    public static void finishKanaKnifeAttack(ServerPlayer player) { KanaRole.finishKanaKnifeAttack(player); }
}
