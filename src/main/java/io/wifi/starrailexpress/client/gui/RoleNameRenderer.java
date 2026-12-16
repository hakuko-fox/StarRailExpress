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

package io.wifi.starrailexpress.client.gui;

import com.mojang.authlib.GameProfile;
import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.api.TMMRoles;
import io.wifi.starrailexpress.cca.ParticipationComponent;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import io.wifi.starrailexpress.client.SREClient;
import io.wifi.starrailexpress.client.util.SREClientUtils;
import io.wifi.starrailexpress.content.entity.NoteEntity;
import io.wifi.starrailexpress.event.AllowNameRender;
import io.wifi.starrailexpress.event.client.OnRenderRoleName;
import io.wifi.starrailexpress.game.GameUtils;
import io.wifi.starrailexpress.morph.MorphApiClient;
import io.wifi.starrailexpress.client.util.ClientSkinCache;
import io.wifi.starrailexpress.util.TrueFalseResult;
import io.wifi.utils.client.betterrender.FakeGuiGraphics;
import net.exmo.sre.nametag.NameTagTitleCatalog;
import net.minecraft.ChatFormatting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.EntityHitResult;

import org.agmas.harpymodloader.modifiers.SREModifier;
import org.agmas.noellesroles.content.entity.PuppeteerBodyEntity;
import org.agmas.noellesroles.game.modifier.NRModifiers;
import org.agmas.noellesroles.role.ModRoles;
import org.agmas.noellesroles.utils.RoleUtils;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

// 有一堆 events 在 OnRenderRoleName 里可以注册。请避免 mixin 和直接修改本类。
public class RoleNameRenderer {
    private static TrainRole targetRoleType = TrainRole.BYSTANDER;
    private static SRERole targetRole;
    private static Component roleText1;
    // private static float nametagAlpha = 0f;
    // private static float noteAlpha = 0f;

    public static float getPlayerRange(Player player) {
        if (player.getMainHandItem().is(Items.SPYGLASS)) {
            if (player.isUsingItem())
                if (player.getUseItem().is(Items.SPYGLASS)) {
                    return 16f;
                }
        }
        if (GameUtils.isPlayerSpectatingOrCreative(player)) {
            return 8f;
        }
        return 2f;
    }

    public static void renderHud(Font font, @NotNull LocalPlayer self, FakeGuiGraphics ctx,
            DeltaTracker tickCounter) {

        SREGameWorldComponent component = SREClient.gameComponent;
        if (component == null)
            return;

        if (component.isRunning()) {
            var result = OnRenderRoleName.RENDER_ALL.invoker().allowRender(self, ctx, tickCounter,
                    font);
            if (result.equals(TrueFalseResult.FALSE))
                return;
            if (result.equals(TrueFalseResult.PASS)) {
                if (GameUtils.isPlayerAliveAndSurvivalIgnoreShitSplit(self)) {
                    var role = component.getRole(self);
                    if (role != null) {
                        if (!(SREClient.hasInstinctNightVision() && SREClient.isInstinctEnabled())) {
                            if (self.level().getBrightness(LightLayer.BLOCK,
                                    BlockPos.containing(self.getEyePosition())) < 3
                                    && self.level().getBrightness(LightLayer.SKY,
                                            BlockPos.containing(self.getEyePosition())) < 10)
                                return;
                        }
                    }
                }
            }
        }

        Component nametag = Component.empty();
        Component titleTag = null;
        Player targetedPlayer = null;
        float range = getPlayerRange(self);
        if (component.isRunning()) {
            Optional<Float> result = OnRenderRoleName.RENDER_RANGE.invoker().getPlayerRange(self, range);
            range = result.orElse(range);
        }
        {
            OnRenderRoleName.RENDER_START.invoker().render(self, range, ctx, tickCounter, font);
        }
        {

            Player target = null;
            if (ProjectileUtil.getHitResultOnViewVector(self,
                    entity -> entity instanceof Player player && !player.hasEffect(org.agmas.noellesroles.init.ModEffects.UNSTABLE_SHIFT),
                    range) instanceof EntityHitResult entityHitResult
                    && entityHitResult.getEntity() instanceof Player) {
                target = (Player) entityHitResult.getEntity();
                targetedPlayer = target;
                {
                    var result = OnRenderRoleName.RENDER_PLAYER.invoker().allowRender(self, target, ctx,
                            tickCounter, font);
                    if (result == TrueFalseResult.FALSE) {
                        targetRoleType = TrainRole.BYSTANDER;
                        targetRole = null;
                        nametag = Component.literal("");
                        return;
                    } else if (result == TrueFalseResult.PASS) {
                        if (!AllowNameRender.EVENT.invoker().allowRenderName(target)) {
                            targetRoleType = TrainRole.BYSTANDER;
                            targetRole = null;
                            nametag = Component.literal("");
                            return;
                        } else if (target.isInvisibleTo(self) && !GameUtils.isPlayerSpectatingOrCreative(self)) {
                            targetRoleType = TrainRole.BYSTANDER;
                            targetRole = null;
                            nametag = Component.literal("");
                            return;
                        }
                    }
                }
                {
                    var result = OnRenderRoleName.RENDER_PLAYER_NAME.invoker().allowRender(self, target, ctx,
                            tickCounter, font);
                    if (result.isFalse()) {
                        nametag = Component.empty();
                    } else if (result.isCustom()) {
                        nametag = result.getContent().orElse(Component.empty());
                    } else {
                        PlayerNameLines nameLines = getDisplayName(target);
                        titleTag = nameLines.title();
                        nametag = nameLines.name();
                    }
                }
                if (SREClient.modifierComponent != null) {
                    Component modifierText = Component.empty();
                    boolean shouldRender = false;
                    var result = OnRenderRoleName.RENDER_PLAYER_MODIFIER.invoker().allowRender(self, target, ctx,
                            tickCounter, font);
                    if (result.isFalse()) {
                        modifierText = Component.empty();
                        shouldRender = false;
                    } else if (result.isCustom()) {
                        modifierText = result.getContent().orElse(Component.empty());
                        shouldRender = true;
                    } else {
                        shouldRender = GameUtils.isPlayerSpectatingOrCreative(self);
                        MutableComponent temp = Component.literal("");
                        var modifiers = SREClient.modifierComponent.getModifiers(target);
                        for (SREModifier modifier : modifiers) {
                            // The virus remains secret to its owner, but is visible
                            // to other spectators regardless of the holder's state.
                            if (modifier.equals(NRModifiers.FAKE_STEVE_VIRUS)
                                    && self.getUUID().equals(target.getUUID())) {
                                continue;
                            }
                            temp = temp.append(Component.translatable(" [%s]", modifier.getName())
                                    .withColor(modifier.color));
                        }
                        modifierText = temp;
                    }
                    if (shouldRender) {
                        nametag = nametag.copy().append(modifierText);
                    }
                }
                if (component.isKillerTeam(target)) {
                    targetRoleType = TrainRole.KILLER;
                } else {
                    targetRoleType = TrainRole.BYSTANDER;
                }

                var role = component.getRole(target);
                if (role != null) {
                    targetRole = role;
                }
                ctx.pose().pushPose();
                ctx.pose().translate(ctx.guiWidth() / 2f, ctx.guiHeight() / 2f + 6, 0);
                ctx.pose().scale(SREClient.playerHUDScale, SREClient.playerHUDScale, 1f);
                int headerExtraLines = 0;
                int nameY = 16;
                if (titleTag != null) {
                    int titleWidth = font.width(titleTag);
                    ctx.drawString(font, titleTag, -titleWidth / 2, nameY,
                            Mth.color(1f, 1f, 1f) | (255 << 24));
                    nameY += font.lineHeight + 2;
                    headerExtraLines++;
                }
                int nameWidth = font.width(nametag);
                ctx.drawString(font, nametag, -nameWidth / 2, nameY,
                        Mth.color(1f, 1f, 1f) | ((int) (1 * 255) << 24));
                // 游戏未开始且不在大厅时，在名字下方提示该玩家是否参与本局
                boolean showParticipation = !component.isRunning() && !SREClient.isInLobby()
                        && !ParticipationComponent.KEY.get(self.level()).isParticipating(target);
                if (showParticipation) {
                    MutableComponent partTag = Component
                            .translatable("hud.sre.participation.not_participating")
                            .withStyle(ChatFormatting.GOLD);
                    int partWidth = font.width(partTag);
                    ctx.drawString(font, partTag, -partWidth / 2, nameY + font.lineHeight + 2,
                            Mth.color(1f, 0.69f, 0f) | (255 << 24));
                    headerExtraLines++;
                }
                ctx.pose().translate(0, 20 + headerExtraLines * (font.lineHeight + 2), 0);
                {
                    TrainRole selfRoleType = TrainRole.BYSTANDER;
                    if (component.isKillerTeam(self))
                        selfRoleType = TrainRole.KILLER;
                    if (targetRole != null) {
                        boolean allowRenderRole = true;
                        {
                            var result = OnRenderRoleName.RENDER_PLAYER_ROLE.invoker().allowRender(self, target,
                                    ctx,
                                    tickCounter, font);
                            if (result.isFalse()) {
                                roleText1 = null;
                                allowRenderRole = false;
                            } else if (result.isCustom()) {
                                roleText1 = result.getContent().orElse(Component.empty());
                            } else {
                                allowRenderRole = targetRoleType.equals(TrainRole.KILLER)
                                        && selfRoleType.equals(TrainRole.KILLER)
                                        && component.canSeeKillerTeammate(self)
                                        && SREClient.isPlayerAliveAndInSurvival();
                                roleText1 = RoleUtils.getRoleName(targetRole.identifier());
                            }
                        }
                        if (allowRenderRole) {
                            ctx.pose().translate(0, 12, 0);
                            if (roleText1 != null) {
                                int roleWidth1 = font.width(roleText1);
                                ctx.drawString(font, roleText1, -roleWidth1 / 2, 0,
                                        Mth.color(1f, 0f, 0f) | ((int) (1 * 255) << 24));
                            }
                        }
                    }
                    {

                        Component cohortText = Component.translatable("game.tip.cohort");
                        boolean allowRenderCohort = true;
                        {
                            var result = OnRenderRoleName.RENDER_PLAYER_COHORT.invoker().allowRender(self, target,
                                    ctx,
                                    tickCounter, font);
                            if (result.isFalse()) {
                                allowRenderCohort = false;
                            } else if (result.isCustom()) {
                                cohortText = result.getContent().orElse(cohortText);
                            } else {
                                allowRenderCohort = selfRoleType == TrainRole.KILLER
                                        && targetRoleType == TrainRole.KILLER && component.canSeeKillerTeammate(self)
                                        && SREClient.isPlayerAliveAndInSurvival();
                            }
                        }
                        if (allowRenderCohort) {
                            ctx.pose().translate(0, 12, 0);
                            int roleWidth = font.width(cohortText);
                            ctx.drawString(font, cohortText, -roleWidth / 2, 0,
                                    Mth.color(1f, 0f, 0f) | ((int) (255) << 24));
                        }

                    }
                    {
                        if (SREClient.isPlayerSpectatingOrCreative()) {
                            ctx.pose().translate(0, 12, 0);
                            SRERole targetRole = SREClient.gameComponent.getRole(target);
                            if (targetRole == null) {
                                targetRole = TMMRoles.DISCOVERY_CIVILIAN;
                            }
                            MutableComponent name = RoleUtils.getRoleName(targetRole);
                            int di_color = targetRole.color();

                            // 不用考虑死亡惩罚，这已经在最开始被处理了。
                            ctx.drawString(font, name, -font.width(name) / 2, 0,
                                    di_color | (int) (1 * 255.0F) << 24);
                        }
                    }
                    {
                        OnRenderRoleName.RENDER_PLAYER_EXTRA.invoker().renderExtra(self, target, ctx, tickCounter,
                                font);
                    }
                }
                ctx.pose().popPose();
            }
        }
        {

            if (ProjectileUtil.getHitResultOnViewVector(self, entity -> entity instanceof PuppeteerBodyEntity,
                    range) instanceof EntityHitResult entityHitResult
                    && entityHitResult.getEntity() instanceof PuppeteerBodyEntity pbe) {
                {
                    TrueFalseResult result = OnRenderRoleName.RENDER_PUPPETEER.invoker().allowRender(self, pbe,
                            ctx, tickCounter,
                            font);
                    if (result.isPass()) {
                        if (!pbe.isHalicDecoy() && !GameUtils.isPlayerSpectatingOrCreative(self)) {
                            return;
                        }
                    } else if (result.isFalse()) {
                        return;
                    }
                }

                UUID uid = pbe.getOwnerUuid().orElse(null);
                String name2 = uid != null ? SREClientUtils.getPlayerNameByUid(uid) : null;
                if (name2 == null || name2.isBlank()) {
                    if (pbe.hasCustomName() && pbe.getCustomName() != null) {
                        name2 = pbe.getCustomName().getString();
                    } else if (pbe.getOwnerName() != null && !pbe.getOwnerName().isBlank()) {
                        name2 = pbe.getOwnerName();
                    }
                }
                ctx.pose().pushPose();
                ctx.pose().translate(ctx.guiWidth() / 2f, ctx.guiHeight() / 2f + 6, 0);
                ctx.pose().scale(SREClient.playerHUDScale, SREClient.playerHUDScale, 1f);
                Component tipC = Component.translatable("entity.noellesroles.puppeteer_body")
                        .withStyle(ChatFormatting.GRAY);
                if (name2 != null && !name2.isBlank()) {
                    int nameWidth2 = font.width(name2);
                    ctx.drawString(font, name2, -nameWidth2 / 2, 16,
                            Mth.color(1f, 1f, 1f) | ((int) (1 * 255) << 24));
                }
                if (!pbe.isHalicDecoy()) {
                    ctx.drawString(font, tipC, -font.width(tipC) / 2, 4,
                            Mth.color(1f, 1f, 1f) | ((int) (1 * 255) << 24));
                }
                ctx.pose().popPose();
            }

        }
        if (ProjectileUtil.getHitResultOnViewVector(self, entity -> entity instanceof NoteEntity,
                range) instanceof EntityHitResult entityHitResult
                && entityHitResult.getEntity() instanceof NoteEntity notee) {
            {
                TrueFalseResult result = OnRenderRoleName.RENDER_NOTE.invoker().allowRender(self, notee,
                        ctx, tickCounter,
                        font);
                if (result.isFalse()) {
                    return;
                }
            }
            final Component[] note = notee.getLines();

            ctx.pose().pushPose();
            ctx.pose().translate(ctx.guiWidth() / 2f, ctx.guiHeight() / 2f + 6, 0);
            ctx.pose().scale(SREClient.playerHUDScale, SREClient.playerHUDScale, 1f);
            String attachedPlayerUuid = notee.getAttached(ModRoles.ENTITY_NOTE_MAKER);
            int startY = targetedPlayer != null
                    && targetedPlayer.getUUID().toString().equals(attachedPlayerUuid)
                            ? 16 + font.lineHeight + 2
                            : 16;
            int k = 0;
            for (int i = 0; i < note.length; i++) {
                Component line = note[i];
                if (line == null)
                    continue;
                int lineWidth = font.width(line);
                ctx.drawString(font, line, -lineWidth / 2, startY + (k * (font.lineHeight + 2)),
                        Mth.color(1f, 1f, 1f) | ((int) (1 * 255) << 24));
                k++;
            }
            ctx.pose().popPose();
        }
        {
            ctx.pose().pushPose();
            OnRenderRoleName.RENDER_END.invoker().render(self, range, ctx, tickCounter, font);
            ctx.pose().popPose();
        }
    }

    private static Component getSyncedDisplayName(Player target) {
        Minecraft client = Minecraft.getInstance();
        if (client.getConnection() != null) {
            PlayerInfo playerInfo = client.getConnection().getPlayerInfo(target.getUUID());
            if (playerInfo != null && playerInfo.getTabListDisplayName() != null) {
                return playerInfo.getTabListDisplayName();
            }
        }
        return target.getDisplayName();
    }

    private static PlayerNameLines getDisplayName(Player target) {
        if (target instanceof net.minecraft.client.player.AbstractClientPlayer clientPlayer) {
            if (MorphApiClient.isTextureMorph(clientPlayer)
                    || io.wifi.starrailexpress.hat.HatEquipmentApi.shouldHideBoundCosmetics(clientPlayer)) {
                return new PlayerNameLines(null, target.getName());
            }
            UUID owner = MorphApiClient.shouldRevealRealName()
                    ? target.getUUID() : MorphApiClient.resolveDisplayedOwnerUuid(clientPlayer);
            if (owner != null && !owner.equals(target.getUUID())) {
                Minecraft client = Minecraft.getInstance();
                Player displayedPlayer = client.level == null ? null : client.level.getPlayerByUUID(owner);
                PlayerInfo info = client.getConnection() == null ? null
                        : client.getConnection().getPlayerInfo(owner);
                if (info == null) {
                    info = ClientSkinCache.getCachedPlayerInfo(owner);
                }
                if (displayedPlayer != null) {
                    return getDisplayName(owner, displayedPlayer, getSyncedDisplayName(displayedPlayer),
                            displayedPlayer.getGameProfile());
                }
                if (info != null && info.getProfile() != null) {
                    return getDisplayName(owner, null, info.getTabListDisplayName(), info.getProfile());
                }
            }
        }
        Component displayName = getSyncedDisplayName(target);
        return getDisplayName(target.getUUID(), target, displayName, target.getGameProfile());
    }

    static PlayerNameLines getDisplayName(UUID playerId, Player target, Component displayName,
            GameProfile playerProfile) {
        Component fallbackName = removeTabOnlySpectatorTag(displayName);
        if (fallbackName == null && target != null) {
            fallbackName = target.getDisplayName();
        }
        if (fallbackName == null && playerProfile != null) {
            fallbackName = Component.literal(playerProfile.getName());
        }
        if (fallbackName == null) {
            fallbackName = Component.empty();
        }

        PlayerNameLines storedNameLines = splitStoredDisplayName(fallbackName);
        if (storedNameLines != null) {
            return storedNameLines;
        }

        String title = ClientSkinCache.displayTags.get(playerId);
        if (title == null || title.isBlank()) {
            return new PlayerNameLines(null, fallbackName);
        }

        Component titleTag = Component.literal("[")
                .append(NameTagTitleCatalog.displayText(title))
                .append("]");
        Component playerName = fallbackName;
        if (target != null) {
            Component customName = target.getCustomName();
            playerName = customName != null ? customName : target.getName();
        } else if (playerProfile != null) {
            playerName = Component.literal(playerProfile.getName());
        }
        return new PlayerNameLines(titleTag, playerName);
    }

    private static Component removeTabOnlySpectatorTag(Component displayName) {
        if (displayName == null
                || !(displayName.getContents() instanceof PlainTextContents.LiteralContents literal)
                || !literal.text().isEmpty()) {
            return displayName;
        }

        List<Component> siblings = displayName.getSiblings();
        if (siblings.size() < 3
                || !(siblings.get(0).getContents() instanceof TranslatableContents translatable)
                || !"starrailexpress.tag.spectator".equals(translatable.getKey())
                || !" ".equals(siblings.get(1).getString())) {
            return displayName;
        }

        MutableComponent withoutSpectatorTag = siblings.get(2).copy();
        for (int i = 3; i < siblings.size(); i++) {
            withoutSpectatorTag.append(siblings.get(i).copy());
        }
        return withoutSpectatorTag;
    }

    private static PlayerNameLines splitStoredDisplayName(Component fallbackName) {
        List<Component> siblings = fallbackName.getSiblings();
        if (!(fallbackName.getContents() instanceof PlainTextContents.LiteralContents literal)
                || !"[".equals(literal.text())
                || siblings.size() < 3
                || !"] ".equals(siblings.get(1).getString())) {
            return null;
        }

        MutableComponent titleTag = Component.literal("[")
                .append(siblings.get(0).copy())
                .append("]");
        MutableComponent playerName = siblings.get(2).copy();
        for (int i = 3; i < siblings.size(); i++) {
            playerName.append(siblings.get(i).copy());
        }
        return new PlayerNameLines(titleTag, playerName);
    }

    record PlayerNameLines(Component title, Component name) {
    }

    public enum TrainRole {
        KILLER,
        BYSTANDER
    }
}
