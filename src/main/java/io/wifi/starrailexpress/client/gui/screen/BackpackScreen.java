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

package io.wifi.starrailexpress.client.gui.screen;

import io.wifi.starrailexpress.backpack.BackpackManager;
import io.wifi.starrailexpress.backpack.BackpackState;
import io.wifi.starrailexpress.backpack.FactionCardCooldown;
import io.wifi.starrailexpress.client.data.ClientPlayerDataCache;
import io.wifi.starrailexpress.network.BackpackRoleChoicePayload;
import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.agmas.noellesroles.utils.RoleUtils;

import static io.wifi.starrailexpress.client.gui.screen.BackpackLayout.*;

/**
 * 场外背包 GUI：展示各阵营卡牌计数，点击非空卡可激活（沿用 {@code sre:pass activate} 路径）。
 * 视觉风格参考 {@link MapIntroduceScreen}：暖金色描边 + 深棕渐变面板 + 手绘列表行。
 * 数据来自 {@link ClientPlayerDataCache#backpack}（由服务端 BackpackManager 通过通用 part 同步）。
 */
public class BackpackScreen extends Screen {

    // ---- 配色（与 MapIntroduceScreen 一致的暖金/深棕主题）----
    private static final int TEXT = 0xFFFFF4DC;
    private static final int MUTED = 0xFF9E8B6E;
    private static final int GOLD = 0xFFD4AF37;
    private static final int PANEL_TOP = 0xD81A1008;
    private static final int PANEL_BOTTOM = 0xD820140A;
    private static final int OUTLINE = 0xFF8B6914;

    /** 渲染顺序与各阵营卡按钮的强调色（与通行证界面保持一致，紫色为杀手中立）。 */
    private static final FactionCardType[] DISPLAY_ORDER = {
            FactionCardType.KILLER, FactionCardType.CIVILIAN,
            FactionCardType.NEUTRAL, FactionCardType.NEUTRAL_FOR_KILLER, FactionCardType.CUSTOM };
    private static final int[] ACCENT = { 0xFFC75450, 0xFF5EB7D8, 0xFFE0AD5B, 0xFFB18AE6, 0xFFF1C674 };
    private static final int ROLE_ACCENT = 0xFF8FC7A8;

    private BackpackLayout layout;

    private final LocalPlayer player;
    private BackpackState backpack;
    private Screen parent;
    private Button cancelChoiceButton;

    private int panelX, panelY, panelW, panelH;
    private int rowX, rowW;

    public BackpackScreen(Screen parent) {
        super(Component.translatable("sre.backpack.title"));
        this.player = Minecraft.getInstance().player;
        this.backpack = player == null ? null : ClientPlayerDataCache.backpackIfLoaded(player.getUUID());
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        this.backpack = player == null ? null : ClientPlayerDataCache.backpackIfLoaded(player.getUUID());
        computeLayout();
        cancelChoiceButton = addRenderableWidget(Button.builder(
                Component.translatable("sre.backpack.cancel_choice"), button -> {
                    ClientPlayNetworking.send(new BackpackRoleChoicePayload("cancel", ""));
                    button.active = false;
                }).bounds(layout.cancelX(), layout.cancelY(), CANCEL_W, 20).build());
        cancelChoiceButton.visible = hasPendingSelection();
    }

    private void computeLayout() {
        layout = BackpackLayout.forScreen(width, height, DISPLAY_ORDER.length + 1);
        panelX = layout.x();
        panelY = layout.y();
        panelW = layout.width();
        panelH = layout.height();
        rowX = panelX + PAD;
        rowW = panelW - PAD * 2;
    }

    private int rowY(int index) {
        return layout.rowY(index);
    }

    private int count(FactionCardType type) {
        return backpack.cards.getOrDefault(type, 0);
    }

    private boolean hasPendingRole() {
        return backpack.pendingRoleId != null && !backpack.pendingRoleId.isBlank();
    }

    private net.minecraft.resources.ResourceLocation pendingCustomRole() {
        if (backpack == null || backpack.pendingFactionCard != FactionCardType.CUSTOM) return null;
        if (!backpack.pendingCustomRoleId.isBlank()) return ResourceLocation.tryParse(backpack.pendingCustomRoleId);
        return player == null ? null : ClientPlayerDataCache.pendingCard(player.getUUID()).targetRoleId();
    }

    private boolean hasPendingSelection() {
        return backpack != null && (hasPendingRole() || backpack.pendingFactionCard != FactionCardType.NONE);
    }

    private Component pendingRoleName() {
        var id = net.minecraft.resources.ResourceLocation.tryParse(backpack.pendingRoleId);
        var role = id == null ? null : io.wifi.starrailexpress.api.TMMRoles.getRole(id);
        return role == null ? Component.literal(backpack.pendingRoleId) : RoleUtils.getRoleName(role);
    }

    // =========================================================================
    // 渲染
    // =========================================================================

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // Draw the backdrop before the cards; Screen.render() runs after the panel.
        g.fillGradient(0, 0, width, height, 0xC0050302, 0xE00C0805);
        backpack = player == null ? null : ClientPlayerDataCache.backpackIfLoaded(player.getUUID());

        drawPanelBg(g, panelX, panelY, panelW, panelH);

        // ---- 顶部渐隐 + 标题 ----
        g.fillGradient(0, 0, width, panelY - 4, 0xBB000000, 0x00000000);
        g.drawCenteredString(font, title, panelX + panelW / 2, panelY + PAD + 4, 0xF5E8C8);
        if (backpack == null) {
            cancelChoiceButton.visible = false;
            g.drawCenteredString(font, Component.translatable("message.sre.backpack.choice.not_loaded"),
                    width / 2, height / 2, MUTED);
            return;
        }
        long total = 0L;
        for (FactionCardType type : DISPLAY_ORDER) {
            total += count(type);
        }
        total += backpack.roleChoiceCards;
        Component subtitle = Component.translatable("sre.backpack.subtitle", total).withStyle(ChatFormatting.GRAY);
        g.drawCenteredString(font, subtitle, panelX + panelW / 2, panelY + PAD + 18, MUTED);
        g.fill(panelX + PAD, panelY + PAD + HEADER_H - 4, panelX + panelW - PAD, panelY + PAD + HEADER_H - 3, 0x33FFE8C0);

        // ---- 卡牌行 ----
        for (int i = 0; i < DISPLAY_ORDER.length; i++) {
            renderCardRow(g, i, mouseX, mouseY);
        }
        renderRoleChoiceRow(g, mouseX, mouseY);

        // ---- 底部提示 ----
        boolean pending = hasPendingSelection();
        cancelChoiceButton.visible = pending;
        cancelChoiceButton.active = pending;
        int space = pending ? rowW - CANCEL_W - 6 : rowW;
        String hint = Component.translatable("sre.backpack.hint").getString();
        g.drawCenteredString(font, font.plainSubstrByWidth(hint, space), rowX + space / 2, layout.cancelY() + 6, MUTED);

        // Widgets are rendered after the custom panel so the cancel action stays clickable.
        super.render(g, mouseX, mouseY, partialTick);
    }

    private void renderRoleChoiceRow(GuiGraphics g, int mouseX, int mouseY) {
        int index = DISPLAY_ORDER.length;
        int count = backpack.roleChoiceCards;
        boolean pending = hasPendingRole();
        boolean actionable = backpack.canSelectRoleChoice();
        int x = rowX;
        int y = rowY(index);
        boolean hovered = actionable && inside(mouseX, mouseY, x, y, rowW, layout.rowHeight());
        int background = hovered ? blendColors(PANEL_TOP, ROLE_ACCENT, 0.42F)
                : actionable ? blendColors(PANEL_TOP, ROLE_ACCENT, 0.22F) : 0x66120A04;
        g.fillGradient(x, y, x + rowW, y + layout.rowHeight(), background,
                actionable ? blendColors(PANEL_BOTTOM, ROLE_ACCENT, 0.10F) : 0x66120A04);
        g.renderOutline(x, y, rowW, layout.rowHeight(), hovered ? GOLD : (actionable ? 0xFF5A4530 : 0xFF3A2C1E));
        g.fill(x + 1, y + 1, x + 4, y + layout.rowHeight() - 1,
                actionable ? ROLE_ACCENT : (ROLE_ACCENT & 0x66FFFFFF));
        g.drawString(font, Component.translatable("sre.backpack.role_choice"), x + 12, y + layout.rowHeight() / 2 - 10,
                actionable ? TEXT : MUTED, false);
        Component hint = pending
                ? Component.translatable("sre.backpack.pending_role", pendingRoleName())
                : !backpack.pendingCustomRoleId.isBlank() ? Component.translatable("sre.backpack.cancel_first")
                : Component.translatable(actionable ? "sre.backpack.click_choose_role" : "sre.backpack.unavailable");
        String countText = "×" + count;
        int cw = font.width(countText);
        g.drawString(font, font.plainSubstrByWidth(hint.getString(), rowW - cw - 32),
                x + 12, y + layout.rowHeight() / 2 + 2, actionable ? 0xFFB8C9A8 : 0xFF6A5A48, false);
        g.drawString(font, countText, x + rowW - 14 - cw, y + layout.rowHeight() / 2 - 4,
                actionable ? ROLE_ACCENT : MUTED, false);
    }

    private void renderCardRow(GuiGraphics g, int index, int mouseX, int mouseY) {
        FactionCardType type = DISPLAY_ORDER[index];
        int accent = ACCENT[index];
        int count = count(type);
        boolean owned = count > 0;
        long remaining = FactionCardCooldown.remainingMs(backpack, type);
        boolean cooling = remaining > 0L;
        var customRole = pendingCustomRole();
        int cost = backpack.cardCost(type);
        boolean canActivate = backpack.canActivateCard(type);
        boolean showCost = canActivate && !cooling && cost > 1;
        boolean usable = canActivate && !cooling && count >= cost;
        int x = rowX;
        int y = rowY(index);
        boolean hovered = usable && inside(mouseX, mouseY, x, y, rowW, layout.rowHeight());

        // 行背景：拥有时金色渐变，悬停更亮；空卡/冷却暗淡
        if (hovered) {
            g.fillGradient(x, y, x + rowW, y + layout.rowHeight(),
                    blendColors(PANEL_TOP, accent, 0.42F), blendColors(PANEL_BOTTOM, accent, 0.24F));
        } else if (usable) {
            g.fillGradient(x, y, x + rowW, y + layout.rowHeight(),
                    blendColors(PANEL_TOP, accent, 0.22F), blendColors(PANEL_BOTTOM, accent, 0.10F));
        } else {
            g.fillGradient(x, y, x + rowW, y + layout.rowHeight(), 0x66120A04, 0x66120A04);
        }
        g.renderOutline(x, y, rowW, layout.rowHeight(), hovered ? GOLD : (usable ? 0xFF5A4530 : 0xFF3A2C1E));
        // 左侧阵营色条
        g.fill(x + 1, y + 1, x + 4, y + layout.rowHeight() - 1, usable ? accent : (accent & 0x66FFFFFF));

        // 卡名 + 状态副行
        Component name = Component.translatable("sre.pass.faction." + type.questKey);
        g.drawString(font, name, x + 12, y + layout.rowHeight() / 2 - 10, usable ? TEXT : MUTED, false);
        Component hint;
        if (type == FactionCardType.CUSTOM && customRole != null) {
            var role = io.wifi.starrailexpress.api.TMMRoles.getRole(customRole);
            hint = Component.translatable("sre.backpack.active",
                    role == null ? Component.literal(customRole.toString()) : RoleUtils.getRoleName(role));
        } else if (backpack.pendingFactionCard == type) {
            hint = Component.translatable("sre.backpack.pending_faction");
        } else if (owned && !canActivate) {
            hint = Component.translatable("sre.backpack.cancel_first");
        } else if (cooling) {
            hint = Component.translatable("sre.backpack.cooldown", FactionCardCooldown.formatRemaining(remaining));
        } else if (showCost) {
            hint = Component.translatable("sre.backpack.custom_doubled_cost", backpack.customCardDailyUseCount, cost);
        } else {
            hint = Component.translatable(owned ? "sre.backpack.click_activate" : "sre.backpack.unavailable");
        }
        String countText = "×" + count;
        int cw = font.width(countText);
        g.drawString(font, font.plainSubstrByWidth(hint.getString(), rowW - cw - 32),
                x + 12, y + layout.rowHeight() / 2 + 2, showCost ? GOLD : usable ? 0xFFB8C9A8 : 0xFF6A5A48, false);
        g.drawString(font, countText, x + rowW - 14 - cw, y + layout.rowHeight() / 2 - 4, owned ? (accent | 0xFF000000) : MUTED, false);
        if (showCost && count < cost && inside(mouseX, mouseY, x, y, rowW, layout.rowHeight())) {
            Component reason = Component.translatable("message.sre.progression.custom_card_not_enough_for_doubled",
                    BackpackManager.CUSTOM_CARD_DAILY_NORMAL_USES, cost);
            g.renderTooltip(font, font.split(reason, Math.min(rowW, 220)), mouseX, mouseY);
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // The backdrop is drawn at the start of render(), before custom content.
    }

    // =========================================================================
    // 输入
    // =========================================================================

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        backpack = player == null ? null : ClientPlayerDataCache.backpackIfLoaded(player.getUUID());
        if (backpack == null) return false;
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (button == 0) {
            for (int i = 0; i < DISPLAY_ORDER.length; i++) {
                FactionCardType type = DISPLAY_ORDER[i];
                if (backpack.canActivateCard(type)
                        && count(type) >= backpack.cardCost(type)
                        && !FactionCardCooldown.isOnCooldown(backpack, type)
                        && inside(mouseX, mouseY, rowX, rowY(i), rowW, layout.rowHeight())) {
                    if (type == FactionCardType.CUSTOM && minecraft != null) {
                        minecraft.setScreen(new FactionCardTargetScreen(this));
                    } else {
                        sendCommand("sre:pass activate " + type.questKey);
                        onClose();
                    }
                    return true;
                }
            }
            int roleIndex = DISPLAY_ORDER.length;
            if (backpack.canSelectRoleChoice()
                    && inside(mouseX, mouseY, rowX, rowY(roleIndex), rowW, layout.rowHeight())) {
                var roleId = net.minecraft.resources.ResourceLocation.tryParse(backpack.pendingRoleId);
                var role = roleId == null ? null : io.wifi.starrailexpress.api.TMMRoles.getRole(roleId);
                minecraft.setScreen(new org.agmas.noellesroles.client.screen.RoleIntroduceScreen(this, role,
                        selected -> {
                            var current = ClientPlayerDataCache.backpackIfLoaded(player.getUUID());
                            if (current == null || !current.canSelectRoleChoice()) {
                                minecraft.setScreen(this);
                                return;
                            }
                            ClientPlayNetworking.send(new BackpackRoleChoicePayload("select",
                                    selected.identifier().toString()));
                            onClose();
                        }));
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    // =========================================================================
    // 工具
    // =========================================================================

    private static boolean inside(double mouseX, double mouseY, int x, int y, int w, int h) {
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
    }

    private static void drawPanelBg(GuiGraphics g, int x, int y, int w, int h) {
        g.fillGradient(x, y, x + w, y + h, PANEL_TOP, PANEL_BOTTOM);
        g.renderOutline(x, y, w, h, OUTLINE);
        g.fill(x + 1, y + 1, x + w - 1, y + 2, 0x22FFE8C0);
    }

    private static int blendColors(int c1, int c2, float t) {
        t = Mth.clamp(t, 0.0F, 1.0F);
        int a1 = c1 >>> 24, r1 = c1 >> 16 & 255, g1 = c1 >> 8 & 255, b1 = c1 & 255;
        int a2 = c2 >>> 24, r2 = c2 >> 16 & 255, g2 = c2 >> 8 & 255, b2 = c2 & 255;
        int a = (int) (a1 + (a2 - a1) * t);
        int r = (int) (r1 + (r2 - r1) * t);
        int gg = (int) (g1 + (g2 - g1) * t);
        int b = (int) (b1 + (b2 - b1) * t);
        return a << 24 | r << 16 | gg << 8 | b;
    }

    private void sendCommand(String command) {
        if (minecraft == null || minecraft.player == null || minecraft.player.connection == null) {
            return;
        }
        minecraft.player.connection.sendCommand(command.startsWith("/") ? command.substring(1) : command);
    }
}
