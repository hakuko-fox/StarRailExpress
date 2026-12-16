/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package io.wifi.starrailexpress.cca;

import com.mojang.authlib.GameProfile;
import io.wifi.starrailexpress.game.GameUtils;
import io.wifi.starrailexpress.game.GameUtils.WinStatus;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.ladysnake.cca.api.v3.component.ComponentKey;
import org.ladysnake.cca.api.v3.component.ComponentRegistry;
import org.ladysnake.cca.api.v3.component.sync.AutoSyncedComponent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class SREGameRoundEndComponent implements AutoSyncedComponent {
    public static final ComponentKey<SREGameRoundEndComponent> KEY = ComponentRegistry
            .getOrCreate(io.wifi.starrailexpress.SRE.id("round_end"), SREGameRoundEndComponent.class);
    private final Level world;
    public final List<RoundEndData> players = new ArrayList<>();
    private GameUtils.WinStatus winStatus = GameUtils.WinStatus.NONE;
    private boolean voided;
    public ArrayList<UUID> CustomWinnerPlayers = new ArrayList<>();
    /**
     * 自定义独立胜利（条件6：只剩自己和指定职业）时，除自定义职业自身外，
     * 一同获胜的「指定职业」角色路径集合（例如 killer）。用于让整类指定职业玩家都算赢，
     * 行为对齐教父/杀手团队（整个阵营一同获胜）。
     */
    public List<String> CustomWinnerExtraRoleIds = new ArrayList<>();

    public Component CustomWinnerTitle = null;
    public Component CustomWinnerSubtitle = null;
    public String CustomWinnerID = "";
    public int CustomWinnerColor = 0;
    // CustomWinnerPlayers is populated during settlement, so it cannot identify the original claimant.
    private @Nullable UUID individualWinner;

    public record CustomWinner(String roleId, @Nullable UUID playerId) {
        public boolean matches(String candidateRole, UUID candidateId) {
            return roleId != null && roleId.equals(candidateRole)
                    && (playerId == null || playerId.equals(candidateId));
        }

        public static CustomWinner read(CompoundTag tag) {
            return new CustomWinner(tag.getString("winner_id"),
                    tag.hasUUID("winner_player") ? tag.getUUID("winner_player") : null);
        }

        public void write(CompoundTag tag) {
            tag.putString("winner_id", roleId == null ? "" : roleId);
            if (playerId != null) {
                tag.putUUID("winner_player", playerId);
            } else {
                tag.remove("winner_player");
            }
        }
    }

    public CustomWinner customWinner() {
        return new CustomWinner(CustomWinnerID, individualWinner);
    }

    public void setCustomWinner(CustomWinner winner) {
        this.CustomWinnerID = winner.roleId();
        this.individualWinner = winner.playerId();
    }

    public SREGameRoundEndComponent(Level world) {
        this.world = world;
    }

    public void sync() {
        KEY.sync(this.world);
    }

    /**
     * 重置本局自定义胜利相关状态，避免上一局写入的获胜职业/文案残留到下一局。
     *
     * <p>此处同时清空 {@link #players}：它是随世界 NBT 持久化的字段，若不在开局清理，
     * 不主动写入名单的模式会把上一局的玩家条目带进本局结算，造成头像、职业与胜负错配。
     * 本方法不清 {@code CustomWinnerID/Title/Subtitle}——它们要留给结算 HUD 解析文案，
     * 完整清理同样在下一局开头由本方法完成。
     */
    public void resetCustomWinnerData() {
        this.voided = false;
        this.players.clear();
        this.CustomWinnerPlayers.clear();
        this.CustomWinnerExtraRoleIds.clear();
        this.CustomWinnerTitle = null;
        this.CustomWinnerSubtitle = null;
        this.CustomWinnerID = "";
        this.individualWinner = null;
        this.CustomWinnerColor = 0;
    }

    public void setPlayerWin(UUID playerUid, boolean hasWin) {
        if (playerUid == null)
            return;
        for (RoundEndData playerInfo : this.players) {
            if (playerUid.equals(playerInfo.player.getId())) {
                playerInfo.setHasWin(hasWin);
                return;
            }
        }
    }

    public void setRoundEndData(@NotNull List<ServerPlayer> inputPlayers, GameUtils.WinStatus winStatus) {
        setRoundEndData(inputPlayers, winStatus, false);
    }

    public void setRoundEndData(@NotNull List<ServerPlayer> inputPlayers, GameUtils.WinStatus winStatus, boolean voided) {
        this.voided = voided;
        this.players.clear();
        for (ServerPlayer player : inputPlayers) {
            this.players.add(new RoundEndData(player.getGameProfile(), player.getDisplayName().copy(),
                    !io.wifi.starrailexpress.game.GameUtils.isPlayerAliveAndSurvival(player), false));
        }
        this.setWinStatus(winStatus);
    }

    public boolean isVoided() {
        return voided;
    }

    /** 淡出阶段离线时，在职业和阵营状态移除前补齐结局名单中的胜负。 */
    public void captureLeavingResult(ServerPlayer player, SREGameWorldComponent game) {
        if (voided || winStatus == WinStatus.NONE) return;
        for (RoundEndData detail : players) {
            if (!detail.player.getId().equals(player.getUUID())) continue;
            var role = game.getRole(player);
            if (role == null && game.getGameMode().requiresAssignedRole()) return;
            detail.setHasWin(detail.hasWin() || game.getGameMode().isPlayerWinning(
                    player.serverLevel(), player, role, this, game));
            return;
        }
    }

    public Component getCustomWinners() {
        if (CustomWinnerPlayers != null) {
            if (CustomWinnerPlayers.size() > 0) {
                MutableComponent winners = ComponentUtils.formatList(CustomWinnerPlayers, Component.literal(", "),
                        (uid) -> {
                            var p = world.getPlayerByUUID(uid);
                            if (p != null)
                                return p.getDisplayName();
                            else
                                return Component.literal("Unknown");
                        });
                return winners;
            }
        }
        return Component.empty();
    }

    public GameUtils.WinStatus getWinStatus() {
        return winStatus;
    }

    public void setWinStatus(GameUtils.WinStatus winStatus) {
        if (winStatus != WinStatus.CUSTOM) {
            this.individualWinner = null;
        }
        this.winStatus = winStatus;
        this.sync();
    }

    @Override
    public void readFromNbt(@NotNull CompoundTag tag, HolderLookup.Provider registryLookup) {
        this.voided = tag.getBoolean("voided");
        this.players.clear();
        this.CustomWinnerPlayers.clear();
        // for (Tag element : tag.getList("winners", 10))
        // this.CustomWinnerPlayers.add(NbtUtils.loadUUID((CompoundTag) element));
        for (Tag element : tag.getList("players", 10))
            this.players.add(new RoundEndData((CompoundTag) element, registryLookup));
        this.winStatus = GameUtils.WinStatus.values()[tag.getInt("winstatus")];
        if (tag.contains("winner_title")) {
            String winner_title = tag.getString("winner_title");
            try {
                this.CustomWinnerTitle = Component.Serializer.fromJson(winner_title, registryLookup);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        if (tag.contains("winner_subtitle")) {
            String winner_subtitle = tag.getString("winner_subtitle");
            try {
                this.CustomWinnerSubtitle = Component.Serializer.fromJson(winner_subtitle, registryLookup);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }

        setCustomWinner(CustomWinner.read(tag));
        CustomWinnerColor = tag.getInt("winner_color");
    }

    public boolean didWin(UUID uuid) {
        if (GameUtils.WinStatus.NONE == this.winStatus)
            return false;
        for (RoundEndData detail : this.players) {
            if (!detail.player.getId().equals(uuid))
                continue;
            return detail.hasWin;
        }
        return false;
    }

    public boolean wasPlayerAlive(UUID uuid) {
        for (RoundEndData detail : this.players) {
            if (detail.player.getId().equals(uuid)) {
                return !detail.wasDead;
            }
        }
        return false;
    }

    public void setPlayerAlive(UUID uuid, boolean alive) {
        for (RoundEndData detail : this.players) {
            if (detail.player.getId().equals(uuid)) {
                detail.wasDead = !alive;
                return;
            }
        }
    }

    @Override
    public void writeToNbt(@NotNull CompoundTag tag, HolderLookup.Provider registryLookup) {
        tag.putBoolean("voided", voided);
        ListTag list = new ListTag();
        for (RoundEndData detail : this.players)
            list.add(detail.writeToNbt(registryLookup));
        // ListTag clist = new ListTag();
        // for (var detail : this.CustomWinnerPlayers)
        // clist.add(NbtUtils.createUUID(detail));
        tag.put("players", list);
        // tag.put("winners", clist);
        if (winStatus.equals(WinStatus.CUSTOM) || winStatus.equals(WinStatus.CUSTOM_COMPONENT)) {
            customWinner().write(tag);
            if (CustomWinnerTitle != null) {
                try {
                    tag.putString("winner_title", Component.Serializer.toJson(CustomWinnerTitle, registryLookup));
                } catch (Exception e) {
                    e.printStackTrace();
                    tag.putString("winner_title", "[\"ERROR! " + e.getMessage() + "\"]");
                }
            }
            if (CustomWinnerSubtitle != null) {
                try {
                    tag.putString("winner_subtitle", Component.Serializer.toJson(CustomWinnerSubtitle, registryLookup));
                } catch (Exception e) {
                    e.printStackTrace();
                    tag.putString("winner_subtitle", "[\"ERROR! " + e.getMessage() + "\"]");
                }
            }
            tag.putInt("winner_color", CustomWinnerColor);
        }
        tag.putInt("winstatus", this.winStatus.ordinal());
    }

    public class RoundEndData {
        public GameProfile player;
        public Component displayName;
        public boolean wasDead;
        public boolean hasWin;

        public boolean hasWin() {
            return this.hasWin;
        }

        public boolean wasDead() {
            return this.wasDead;
        }

        public GameProfile player() {
            return this.player;
        }

        public Component displayName() {
            return this.displayName;
        }

        public RoundEndData setHasWin(boolean hasWin) {
            this.hasWin = hasWin;
            return this;
        }

        public RoundEndData(GameProfile player, boolean wasDead, boolean hasWin) {
            this(player, Component.literal(player.getName()), wasDead, hasWin);
        }

        public RoundEndData(GameProfile player, Component displayName, boolean wasDead,
                boolean hasWin) {
            this.player = player;
            this.displayName = displayName;
            this.wasDead = wasDead;
            this.hasWin = hasWin;
        }

        public RoundEndData(@NotNull CompoundTag tag, HolderLookup.Provider registryLookup) {
            this(new GameProfile(tag.getUUID("uuid"), tag.getString("name")),
                    readDisplayName(tag, registryLookup),
                    tag.getBoolean("wasDead"),
                    tag.getBoolean("hasWin"));
        }

        private static Component readDisplayName(CompoundTag tag, HolderLookup.Provider registryLookup) {
            if (!tag.contains("display_name")) {
                return null;
            }
            try {
                return Component.Serializer.fromJson(tag.getString("display_name"), registryLookup);
            } catch (Exception ignored) {
                return null;
            }
        }

        public @NotNull CompoundTag writeToNbt(HolderLookup.Provider registryLookup) {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("uuid", this.player.getId());
            tag.putString("name", this.player.getName());
            if (this.displayName != null) {
                tag.putString("display_name", Component.Serializer.toJson(this.displayName, registryLookup));
            }
            tag.putBoolean("wasDead", this.wasDead);
            tag.putBoolean("hasWin", this.hasWin);
            return tag;
        }
    }
}
