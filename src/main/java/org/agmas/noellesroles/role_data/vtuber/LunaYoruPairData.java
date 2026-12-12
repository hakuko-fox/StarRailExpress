package org.agmas.noellesroles.role_data.vtuber;

import io.wifi.starrailexpress.api.data.RoleData;
import io.wifi.starrailexpress.api.data.RoleDataContext;
import io.wifi.starrailexpress.api.impl.SimpleRoleData;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.agmas.noellesroles.role.ModRoles;

public final class LunaYoruPairData extends SimpleRoleData {
    // Only accessed on the server thread. Voice chat reads the published player field.
    private static final Map<ServerLevel, Map<UUID, UUID>> ROUND_PAIRS = new WeakHashMap<>();
    private volatile UUID partner;
    private long nextUnpairedCheck;

    public LunaYoruPairData(RoleDataContext context) {
        super(context);
    }

    public static void resetRound(ServerLevel level) {
        ROUND_PAIRS.remove(level);
    }

    static Map<UUID, UUID> pairRoster(Collection<UUID> lunas, Collection<UUID> yorus, Map<UUID, UUID> previous) {
        Map<UUID, UUID> pairs = new HashMap<>();
        for (UUID luna : lunas) {
            UUID yoru = previous.get(luna);
            if (yoru != null && yorus.contains(yoru) && luna.equals(previous.get(yoru))) {
                pairs.put(luna, yoru);
                pairs.put(yoru, luna);
            }
        }
        var freeLunas = lunas.stream().filter(id -> !pairs.containsKey(id)).sorted().toList();
        var freeYorus = yorus.stream().filter(id -> !pairs.containsKey(id)).sorted().toList();
        for (int i = 0; i < Math.min(freeLunas.size(), freeYorus.size()); i++) {
            UUID luna = freeLunas.get(i);
            UUID yoru = freeYorus.get(i);
            pairs.put(luna, yoru);
            pairs.put(yoru, luna);
        }
        return pairs;
    }

    private static UUID resolve(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        var game = SREGameWorldComponent.KEY.get(level);
        var opposite = game.isRole(player, ModRoles.LUNA) ? ModRoles.YORU : ModRoles.LUNA;
        var previous = ROUND_PAIRS.getOrDefault(level, Map.of());
        UUID known = previous.get(player.getUUID());
        if (known != null && game.isRole(known, opposite)) return known;
        var pairs = pairRoster(game.getAllWithRole(ModRoles.LUNA), game.getAllWithRole(ModRoles.YORU), previous);
        ROUND_PAIRS.put(level, pairs);
        for (ServerPlayer member : level.players()) {
            var data = RoleData.getNullable(LunaYoruPairData.class, member);
            if (data != null) data.publish(pairs.get(member.getUUID()));
        }
        return pairs.get(player.getUUID());
    }

    @Override
    public void serverTick() {
        if (player instanceof ServerPlayer member && (partner != null || member.tickCount >= nextUnpairedCheck)) {
            publish(resolve(member));
            nextUnpairedCheck = (long) member.tickCount + 20;
        }
    }

    private void publish(UUID value) {
        if (!Objects.equals(partner, value)) {
            partner = value;
            sync();
        }
    }

    public static boolean isPartner(Player self, Player target) {
        return RoleData.test(LunaYoruPairData.class, self, data -> target.getUUID().equals(data.partner));
    }

    public static ServerPlayer findPartner(ServerPlayer self) {
        return playerInLevel(self, resolve(self));
    }

    public static ServerPlayer knownPartner(ServerPlayer self) {
        var data = RoleData.getNullable(LunaYoruPairData.class, self);
        return data == null ? null : playerInLevel(self, data.partner);
    }

    private static ServerPlayer playerInLevel(ServerPlayer self, UUID partner) {
        return partner != null && self.serverLevel().getPlayerByUUID(partner) instanceof ServerPlayer other ? other : null;
    }

    @Override
    public void writeToSyncNbt(CompoundTag tag, HolderLookup.Provider provider) {
        if (partner != null) tag.putUUID("Partner", partner);
    }

    @Override
    public void readFromSyncNbt(CompoundTag tag, HolderLookup.Provider provider) {
        partner = tag.hasUUID("Partner") ? tag.getUUID("Partner") : null;
    }
}
