package org.agmas.noellesroles.client.screen;

import io.wifi.starrailexpress.api.SREGameModes;
import io.wifi.starrailexpress.client.SREClient;
import io.wifi.starrailexpress.client.gui.screen.maprotation.MapIntroDetail;
import io.wifi.starrailexpress.client.gui.screen.mapui.MapUiGraphics;
import io.wifi.starrailexpress.client.ui.SRETheme;
import io.wifi.starrailexpress.content.command.argument.MapLoadArgumentType;
import io.wifi.starrailexpress.game.modes.doors.map.DoorMapConfig;
import io.wifi.starrailexpress.network.MapDisplayInfo;
import io.wifi.starrailexpress.network.MapIntroRequestPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 大厅管理员选图。复用地图介绍数据，实际切换由服务器的 switchmap 命令校验。 */
public final class LobbyMapScreen extends Screen {
    private static final int TOP = 68;
    private static final int ROW = 30;
    private static final String COMMAND = "tmm:switchmap";
    private final Screen parent;
    private final List<Entry> maps = new ArrayList<>();
    private final List<MapButton> rows = new ArrayList<>();
    private List<Entry> filtered = List.of();
    private EditBox search;
    private Button previous, next;
    private boolean loaded;
    private int left, panelWidth, bottom, page, pages;

    private record Entry(String id, String name, int minimum, int rooms) {}

    public LobbyMapScreen(Screen parent) {
        super(label("title"));
        this.parent = parent;
    }

    private static Component label(String key) {
        return Component.translatable("screen.noellesroles.lobby_map." + key);
    }

    public static boolean canOpen(Minecraft client) {
        if (client.player == null || !client.player.hasPermissions(2)
                || SREClient.gameComponent == null || SREClient.gameComponent.isRunning()) return false;
        var command = client.player.connection.getCommands().getRoot().getChild(COMMAND);
        return command != null && command.getChild("load") != null;
    }

    @Override
    protected void init() {
        panelWidth = Math.min(width - 24, 540);
        left = (width - panelWidth) / 2;
        bottom = height - 28;
        String query = search == null ? "" : search.getValue();
        search = addRenderableWidget(new EditBox(font, left, 26, panelWidth, 18, label("search")));
        search.setMaxLength(128);
        search.setHint(label("search"));
        search.setValue(query);
        search.setResponder(value -> {
            page = 0;
            filter();
        });
        rows.clear();
        for (int y = TOP; y + ROW <= bottom; y += ROW) {
            rows.add(addRenderableWidget(new MapButton(y)));
        }
        previous = addRenderableWidget(Button.builder(Component.literal("<"), b -> turn(-1))
                .bounds(left, bottom, 28, 20).build());
        next = addRenderableWidget(Button.builder(Component.literal(">"), b -> turn(1))
                .bounds(left + 102, bottom, 28, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, b -> onClose())
                .bounds(left + panelWidth - 82, bottom, 82, 20).build());
        filter();
        if (!loaded && canOpen(minecraft)) ClientPlayNetworking.send(new MapIntroRequestPayload(true));
    }

    public void setMaps(List<MapDisplayInfo> data) {
        maps.clear();
        for (var info : data) {
            if (info.id() == null || info.id().isBlank()) continue;
            String name = MapIntroDetail.mapDisplayName(info.id(), info).getString();
            if (name.equals(info.id())) {
                String key = DoorMapConfig.isBuiltInId(info.id()) ? DoorMapConfig.DISPLAY_NAME_KEY
                        : "gui.sre.map_selector." + info.id();
                String translated = MapIntroDetail.translateConfiguredText(key).getString();
                if (!translated.equals(key)) name = translated;
            }
            maps.add(new Entry(info.id(), name, info.minCount(), info.roomCount()));
        }
        // 内置诡门酒店没有地图文件时不会出现在介绍包里，磁盘自定义版本优先。
        if (maps.stream().noneMatch(m -> DoorMapConfig.isBuiltInId(m.id()))) {
            maps.add(new Entry(DoorMapConfig.MAP_ID, Component.translatable(DoorMapConfig.DISPLAY_NAME_KEY).getString(),
                    SREGameModes.DOOR_MODE.minPlayerCount, 1));
        }
        loaded = true;
        filter();
    }

    private void filter() {
        String term = search.getValue().strip().toLowerCase(Locale.ROOT);
        filtered = maps.stream().filter(m -> m.name().toLowerCase(Locale.ROOT).contains(term)
                || m.id().toLowerCase(Locale.ROOT).contains(term)).toList();
        pages = 1 + Math.max(0, filtered.size() - 1) / Math.max(1, rows.size());
        turn(0);
    }

    private void turn(int delta) {
        page = Math.clamp(page + delta, 0, pages - 1);
        previous.active = page > 0;
        next.active = page + 1 < pages;
        for (int i = 0; i < rows.size(); i++) {
            int index = page * rows.size() + i;
            rows.get(i).bind(index < filtered.size() ? filtered.get(index) : null);
        }
    }

    private void confirm(Entry map) {
        if (!canOpen(minecraft)) return;
        minecraft.setScreen(new ConfirmScreen(yes -> {
            if (yes && canOpen(minecraft)) {
                minecraft.player.connection.sendCommand(COMMAND + " load " + MapLoadArgumentType.escapeIfRequired(map.id()));
                minecraft.setScreen(null);
            } else {
                minecraft.setScreen(this);
            }
        }, label("confirm"), Component.literal(map.name() + "\n" + map.id()), title, CommonComponents.GUI_CANCEL));
    }

    @Override
    public void tick() {
        if (!canOpen(minecraft)) minecraft.setScreen(null);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (dy == 0) return false;
        turn(dy > 0 ? -1 : 1);
        return true;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        super.render(g, mx, my, partialTick);
        g.drawString(font, title, left, 10, SRETheme.BRASS_BRIGHT);
        g.drawString(font, label("map"), left + 6, 52, SRETheme.TEXT);
        g.drawCenteredString(font, label("minimum"), left + panelWidth - 121, 52, SRETheme.TEXT);
        g.drawCenteredString(font, label("rooms"), left + panelWidth - 40, 52, SRETheme.TEXT);
        g.drawCenteredString(font, (page + 1) + " / " + pages, left + 65, bottom + 6, SRETheme.BODY);
        if (filtered.isEmpty()) g.drawCenteredString(font, label(loaded ? "empty" : "loading"),
                width / 2, TOP + 10, SRETheme.BODY);
    }

    private final class MapButton extends Button {
        private Entry entry;

        MapButton(int y) {
            super(left, y, panelWidth, ROW - 2, Component.empty(), b -> {}, DEFAULT_NARRATION);
        }

        void bind(Entry map) {
            entry = map;
            visible = active = map != null;
            if (map == null) return;
            setMessage(Component.literal(map.name()).append(" ").append(label("minimum")).append(" ")
                    .append(minimum()).append(" ").append(label("rooms")).append(" " + map.rooms()));
            setTooltip(Tooltip.create(Component.literal(map.name() + "\n" + map.id())));
        }

        private Component minimum() {
            return entry.minimum() < 0 ? label("unlimited") : Component.literal(Integer.toString(entry.minimum()));
        }

        @Override
        public void onPress() {
            if (entry != null) confirm(entry);
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mx, int my, float partialTick) {
            int y = getY();
            int right = left + panelWidth;
            g.fill(left, y, right, y + getHeight(), SRETheme.SURFACE_TOP_SOFT);
            if (isHoveredOrFocused()) {
                g.fill(left, y, right, y + getHeight(), SRETheme.ROW_HOVER);
                g.fill(left, y, left + 2, y + getHeight(), SRETheme.BRASS_BRIGHT);
            }
            int nameWidth = panelWidth - 170;
            g.drawString(font, MapUiGraphics.clip(font, entry.name(), nameWidth), left + 7, y + 4, SRETheme.BODY);
            g.drawString(font, MapUiGraphics.clip(font, entry.id(), nameWidth), left + 7, y + 16, SRETheme.BRASS_BRIGHT);
            g.drawCenteredString(font, minimum(), right - 121, y + 10, SRETheme.BODY);
            g.drawCenteredString(font, Integer.toString(entry.rooms()), right - 40, y + 10, SRETheme.BODY);
        }
    }
}
