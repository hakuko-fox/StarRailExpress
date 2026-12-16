/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package io.wifi.starrailexpress.client.gui.screen;

import io.wifi.starrailexpress.backpack.BackpackManager;
import io.wifi.starrailexpress.backpack.BackpackState;
import io.wifi.starrailexpress.backpack.BackpackState.CardPurchase;
import io.wifi.starrailexpress.client.data.ClientPlayerDataCache;
import io.wifi.starrailexpress.client.data.ClientVtuberStoreCache;
import io.wifi.starrailexpress.client.data.ClientVtuberStoreCache.PendingPurchase;
import io.wifi.starrailexpress.client.model.GeneralModelLoadingPlugin;
import io.wifi.starrailexpress.index.SREDataComponentTypes;
import io.wifi.starrailexpress.index.TMMItems;
import io.wifi.starrailexpress.network.VtuberStorePurchasePayload;
import io.wifi.starrailexpress.network.VtuberStorePurchaseResultPayload;
import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import io.wifi.starrailexpress.util.ItemSkinManager;
import io.wifi.starrailexpress.vtuberstore.VtuberStoreManager;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

public final class VtuberStoreScreen extends Screen {
    private static final int GRID_GAP = 6;
    private static final int ACCENT = 0xFFD4AF37;
    private static final int BORDER = 0xFF72571D;
    private static final int TEXT_PRIMARY = 0xFFFFFFFF;
    private static final int TEXT_SECONDARY = 0xFFFFE7B0;
    private static final int TEXT_OWNED = 0xFF8DFFA2;

    private final Screen parent;
    private final Supplier<BackpackState> backpackSnapshot;
    private final Predicate<VtuberStoreManager.CatalogEntry> skinAvailable;
    private final Consumer<PendingPurchase> sendPurchase;
    private Category category = Category.KNIFE;
    private int scrollRow;
    private String selectedProductId;
    private final Button[] categoryButtons = new Button[Category.values().length];
    private Button buyButton;
    private Button backButton;
    private Button dialogConfirmButton;
    private Button dialogCancelButton;
    private DialogState dialogState = DialogState.NONE;
    private VtuberStoreManager.CatalogEntry dialogProduct;
    private CardPurchase dialogCard;
    private PendingPurchase waitingFor;
    private String dialogMessageKey = "";
    private int dialogCardCount = -1;

    public VtuberStoreScreen(Screen parent) {
        this(parent, () -> {
            Minecraft client = Minecraft.getInstance();
            return client == null || client.player == null ? null
                    : ClientPlayerDataCache.backpackIfLoaded(client.player.getUUID());
        });
    }

    VtuberStoreScreen(Screen parent, Supplier<BackpackState> backpackSnapshot) {
        this(parent, backpackSnapshot,
                product -> GeneralModelLoadingPlugin.hasSkinModel(product.subtype(), product.value()),
                request -> ClientPlayNetworking.send(new VtuberStorePurchasePayload(request.product().id(),
                        request.requestId(), request.product().price(), request.repaysDebt())));
    }

    VtuberStoreScreen(Screen parent, Supplier<BackpackState> backpackSnapshot,
            Predicate<VtuberStoreManager.CatalogEntry> skinAvailable, Consumer<PendingPurchase> sendPurchase) {
        super(Component.translatable("screen.sre.vtuber_store.title"));
        this.parent = parent;
        this.backpackSnapshot = backpackSnapshot;
        this.skinAvailable = skinAvailable;
        this.sendPurchase = sendPurchase;
    }

    @Override
    protected void init() {
        Layout l = layout();
        int categoryGap = 6;
        int categoryAreaWidth = l.rightX + l.rightWidth - l.leftX;
        int categoryWidth = (categoryAreaWidth - categoryGap * (categoryButtons.length - 1))
                / categoryButtons.length;
        for (Category value : Category.values()) {
            int index = value.ordinal();
            int buttonX = l.leftX + index * (categoryWidth + categoryGap);
            int buttonWidth = index == categoryButtons.length - 1
                    ? categoryAreaWidth - index * (categoryWidth + categoryGap)
                    : categoryWidth;
            categoryButtons[index] = addRenderableWidget(Button.builder(value.label(),
                    button -> selectCategory(value)).bounds(buttonX, l.tabsY, buttonWidth, 20).build());
        }
        buyButton = addRenderableWidget(Button.builder(Component.translatable("screen.sre.vtuber_store.buy"),
                button -> purchaseSelected()).bounds(l.rightX, l.bottomY, l.rightWidth - 66, 20).build());
        backButton = addRenderableWidget(Button.builder(Component.translatable("gui.back"), button -> onClose())
                .bounds(l.rightX + l.rightWidth - 60, l.bottomY, 60, 20).build());
        int dialogY = height / 2 + 30;
        dialogConfirmButton = addRenderableWidget(Button.builder(Component.translatable("gui.yes"),
                button -> handleDialogConfirm()).bounds(width / 2 - 104, dialogY, 100, 20).build());
        dialogCancelButton = addRenderableWidget(Button.builder(Component.translatable("gui.no"),
                button -> {
                    if (dialogState == DialogState.WAITING) onClose();
                    else closeDialog();
                }).bounds(width / 2 + 4, dialogY, 100, 20).build());
        dialogConfirmButton.visible = false;
        dialogCancelButton.visible = false;
        waitingFor = ClientVtuberStoreCache.pendingPurchase();
        if (waitingFor != null) {
            dialogProduct = waitingFor.product();
            dialogState = DialogState.WAITING;
        } else if (dialogState == DialogState.WAITING) {
            dialogState = DialogState.NONE;
            dialogProduct = null;
        }
        ensureSelection();
        refreshButtons();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        Layout l = layout();
        graphics.fillGradient(l.panelX, l.panelY, l.panelX + l.panelWidth, l.panelY + l.panelHeight,
                0xF21B1109, 0xF20A0705);
        graphics.renderOutline(l.panelX, l.panelY, l.panelWidth, l.panelHeight, ACCENT);
        graphics.drawCenteredString(font, title, width / 2, l.panelY + 10, TEXT_PRIMARY);

        BackpackState backpack = backpackSnapshot.get();
        Component balance = backpack == null ? Component.translatable("message.sre.vtuber_store.not_loaded")
                : Component.translatable("screen.sre.vtuber_store.balance", backpack.coinBalance());
        graphics.drawString(font, balance, l.leftX, l.panelY + 30, TEXT_SECONDARY, true);

        List<VtuberStoreManager.CatalogEntry> products = filteredProducts();
        scrollRow = Math.min(scrollRow, l.maxScrollRow(products.size()));
        ensureSelection();
        if (category == Category.INFO) {
            renderInfoPanel(graphics, l);
        } else {
            renderProductGrid(graphics, l, products, mouseX, mouseY, backpack);
            renderPreview(graphics, l, selectedProduct(), backpack, mouseX, mouseY);
        }
        refreshButtons(backpack);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderDialog(graphics, mouseX, mouseY, partialTick, backpack);
    }

    private void renderInfoPanel(GuiGraphics graphics, Layout l) {
        int panelWidth = l.rightX + l.rightWidth - l.leftX;
        graphics.fill(l.leftX, l.gridY, l.leftX + panelWidth, l.gridY + l.gridHeight, 0xD5120B07);
        graphics.renderOutline(l.leftX, l.gridY, panelWidth, l.gridHeight, BORDER);
        graphics.drawCenteredString(font, Component.translatable("screen.sre.vtuber_store.info.title"),
                l.leftX + panelWidth / 2, l.gridY + 18, TEXT_SECONDARY);
        int textX = l.leftX + 24;
        int textY = l.gridY + Math.min(52, l.gridHeight / 3);
        int lineSpacing = Math.min(24, (l.gridY + l.gridHeight - textY - font.lineHeight - 4) / 4);
        var rewards = ClientVtuberStoreCache.rewards();
        for (int index = 1; index <= 5; index++) {
            Component line = switch (index) {
                case 2 -> Component.translatable("screen.sre.vtuber_store.info.line2",
                        rewards.winnerAlive(), rewards.winnerDead());
                case 3 -> Component.translatable("screen.sre.vtuber_store.info.line3",
                        rewards.loserAlive(), rewards.loserDead());
                default -> Component.translatable("screen.sre.vtuber_store.info.line" + index);
            };
            graphics.drawString(font, line,
                    textX, textY + (index - 1) * lineSpacing, index == 1 ? TEXT_PRIMARY : 0xFFE8D8B8, true);
        }
    }

    private void renderDialog(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, BackpackState backpack) {
        if (dialogState == DialogState.NONE) {
            return;
        }
        int dialogWidth = Math.min(300, width - 32);
        int dialogHeight = 136;
        int x = (width - dialogWidth) / 2;
        int y = (height - dialogHeight) / 2;
        graphics.pose().pushPose();
        graphics.pose().translate(0.0F, 0.0F, 1000.0F);
        try {
            graphics.fill(0, 0, width, height, 0xE8000000);
            graphics.fill(x, y, x + dialogWidth, y + dialogHeight, 0xFF1A0F08);
            graphics.renderOutline(x, y, dialogWidth, dialogHeight, ACCENT);

            Component heading = switch (dialogState) {
                case CONFIRM -> Component.translatable("screen.sre.vtuber_store.confirm.title");
                case WAITING -> Component.translatable(ClientVtuberStoreCache.timedOut(waitingFor)
                        ? "screen.sre.vtuber_store.timeout" : "screen.sre.vtuber_store.confirm.waiting");
                case SUCCESS -> Component.translatable("screen.sre.vtuber_store.result.success");
                case FAILURE -> Component.translatable("screen.sre.vtuber_store.result.failure");
                default -> Component.empty();
            };
            graphics.drawCenteredString(font, heading, width / 2, y + 14,
                    dialogState == DialogState.FAILURE ? 0xFFFF8C82 : TEXT_SECONDARY);

            VtuberStoreManager.CatalogEntry product = dialogProduct;
            if (product != null) {
                graphics.drawCenteredString(font, Component.translatable(product.translationKey()),
                        width / 2, y + 38, TEXT_PRIMARY);
                if (dialogState == DialogState.CONFIRM) {
                    graphics.drawCenteredString(font,
                            Component.translatable("screen.sre.vtuber_store.confirm.price", product.price()),
                            width / 2, y + 54, TEXT_PRIMARY);
                    if (dialogCard != null) {
                        String countKey = "ROLE_CHOICE_CARD".equals(product.kind())
                                ? "screen.sre.vtuber_store.confirm.role_choice_count"
                                : "screen.sre.vtuber_store.confirm.card_count";
                        graphics.drawCenteredString(font,
                                Component.translatable(countKey, dialogCard.current(), dialogCard.after()),
                                width / 2, y + 68, TEXT_SECONDARY);
                    }
                    String reason = confirmationProblem(backpack);
                    if (reason != null) {
                        graphics.drawCenteredString(font, Component.translatable(reason),
                                width / 2, y + 82, 0xFFFFB4AC);
                    } else if (dialogCard != null && dialogCard.repaysDebt()) {
                        graphics.drawCenteredString(font, Component.translatable(
                                "screen.sre.vtuber_store.confirm.repay", dialogCard.debt()),
                                width / 2, y + 82, 0xFFFFB4AC);
                    }
                } else if (dialogState == DialogState.WAITING && ClientVtuberStoreCache.timedOut(waitingFor)) {
                    graphics.drawCenteredString(font, Component.translatable(waitingFor.requestId() > 0
                            ? "screen.sre.vtuber_store.retry_hint" : "screen.sre.vtuber_store.reconnect"),
                            width / 2, y + 64, TEXT_SECONDARY);
                } else if (dialogState == DialogState.SUCCESS && dialogCardCount >= 0) {
                    String countKey = "ROLE_CHOICE_CARD".equals(product.kind())
                            ? "screen.sre.vtuber_store.result.role_choice_count"
                            : "screen.sre.vtuber_store.result.card_count";
                    graphics.drawCenteredString(font,
                            Component.translatable(countKey, dialogCardCount),
                            width / 2, y + 64, TEXT_OWNED);
                    if ("message.sre.vtuber_store.repaid".equals(dialogMessageKey)) {
                        graphics.drawCenteredString(font, Component.translatable("screen.sre.vtuber_store.result.repaid"),
                                width / 2, y + 80, TEXT_SECONDARY);
                    }
                } else if (dialogState == DialogState.FAILURE && !dialogMessageKey.isBlank()) {
                    graphics.drawCenteredString(font, Component.translatable(dialogMessageKey),
                            width / 2, y + 64, 0xFFFFB4AC);
                }
            }
            if (dialogConfirmButton.visible) {
                dialogConfirmButton.render(graphics, mouseX, mouseY, partialTick);
            }
            if (dialogCancelButton.visible) {
                dialogCancelButton.render(graphics, mouseX, mouseY, partialTick);
            }
        } finally {
            graphics.pose().popPose();
        }
    }

    private void renderProductGrid(GuiGraphics graphics, Layout l, List<VtuberStoreManager.CatalogEntry> products,
            int mouseX, int mouseY, BackpackState backpack) {
        int start = scrollRow * l.columns;
        int end = Math.min(products.size(), start + l.rows * l.columns);
        if (products.isEmpty()) {
            graphics.drawCenteredString(font, Component.translatable("screen.sre.vtuber_store.empty"),
                    l.leftX + l.leftWidth / 2, l.gridY + l.gridHeight / 2, TEXT_PRIMARY);
            return;
        }
        for (int i = start; i < end; i++) {
            int local = i - start;
            renderProductCard(graphics, products.get(i), l.cardX(local), l.cardY(local),
                    l.cardWidth(), l.cardHeight(), mouseX, mouseY, backpack);
        }
        renderScrollbar(graphics, l, products);
    }

    private void renderScrollbar(GuiGraphics graphics, Layout l,
            List<VtuberStoreManager.CatalogEntry> products) {
        int maxScroll = l.maxScrollRow(products.size());
        if (maxScroll == 0) {
            return;
        }
        int trackX = l.leftX + l.leftWidth - 3;
        graphics.fill(trackX, l.gridY, trackX + 2, l.gridY + l.gridHeight, 0xFF3B2A14);
        int thumbHeight = Math.max(14, l.gridHeight * l.rows / (maxScroll + l.rows));
        int travel = l.gridHeight - thumbHeight;
        int thumbY = l.gridY + travel * scrollRow / maxScroll;
        graphics.fill(trackX, thumbY, trackX + 2, thumbY + thumbHeight, ACCENT);
    }

    private void renderProductCard(GuiGraphics graphics, VtuberStoreManager.CatalogEntry product,
            int x, int y, int width, int height, int mouseX, int mouseY, BackpackState backpack) {
        boolean selected = product.id().equals(selectedProductId);
        boolean hovered = inside(mouseX, mouseY, x, y, width, height);
        graphics.fill(x, y, x + width, y + height,
                selected ? 0xE04B3012 : hovered ? 0xD0342210 : 0xC81B1109);
        graphics.renderOutline(x, y, width, height, selected ? 0xFFFFD84A : BORDER);

        ItemStack preview = previewStack(product);
        if (!preview.isEmpty()) {
            int rarityColor = rarityColor(product);
            graphics.fill(x + width / 2 - 20, y + 5, x + width / 2 + 20, y + 45, rarityColor);
            graphics.renderOutline(x + width / 2 - 20, y + 5, 40, 40,
                    selected ? 0xFFFFD84A : 0xCCFFFFFF);
            renderScaledItem(graphics, preview, x + width / 2, y + 25, 1.75f);
        } else {
            renderCardIcon(graphics, x + width / 2, y + 24, false);
        }
        graphics.drawCenteredString(font, Component.translatable(product.translationKey()),
                x + width / 2, y + height - 31, product.enabled() ? TEXT_PRIMARY : 0xFFB9AEA0);
        graphics.drawCenteredString(font, productState(product, backpack), x + width / 2, y + height - 17,
                productStateColor(product, backpack));
    }

    private void renderPreview(GuiGraphics graphics, Layout l, VtuberStoreManager.CatalogEntry product,
            BackpackState backpack, int mouseX, int mouseY) {
        graphics.fill(l.rightX, l.gridY, l.rightX + l.rightWidth, l.gridY + l.gridHeight, 0xD5120B07);
        graphics.renderOutline(l.rightX, l.gridY, l.rightWidth, l.gridHeight, BORDER);
        graphics.drawCenteredString(font, Component.translatable("screen.sre.vtuber_store.preview"),
                l.rightX + l.rightWidth / 2, l.gridY + 12, TEXT_SECONDARY);
        if (product == null) {
            return;
        }
        ItemStack preview = previewStack(product);
        if (!preview.isEmpty()) {
            renderPlayerPreview(graphics, l, preview, mouseX, mouseY);
        } else {
            renderCardIcon(graphics, l.rightX + l.rightWidth / 2,
                    l.gridY + l.gridHeight / 2 - 12, true);
        }
        if (!product.rarity().isBlank()) {
            graphics.drawCenteredString(font, rarityLabel(product),
                    l.rightX + l.rightWidth / 2, l.gridY + l.gridHeight - 55, rarityColor(product));
        }
        graphics.drawCenteredString(font, Component.translatable(product.translationKey()),
                l.rightX + l.rightWidth / 2, l.gridY + l.gridHeight - 39, TEXT_PRIMARY);
        graphics.drawCenteredString(font, productState(product, backpack),
                l.rightX + l.rightWidth / 2, l.gridY + l.gridHeight - 23,
                productStateColor(product, backpack));
    }

    private void renderPlayerPreview(GuiGraphics graphics, Layout l, ItemStack preview,
            int mouseX, int mouseY) {
        if (minecraft == null || minecraft.player == null) {
            renderScaledItem(graphics, preview, l.rightX + l.rightWidth / 2,
                    l.gridY + l.gridHeight / 2 - 8, 4.0f);
            return;
        }
        int x1 = l.rightX + 8;
        int y1 = l.gridY + 28;
        int x2 = l.rightX + l.rightWidth - 8;
        int y2 = l.gridY + l.gridHeight - 50;
        int modelScale = Math.max(20, Math.min(x2 - x1, y2 - y1) / 3);
        ItemStack originalMainhand = minecraft.player.getMainHandItem().copy();
        try {
            minecraft.player.setItemSlot(EquipmentSlot.MAINHAND, preview);
            graphics.pose().pushPose();
            graphics.pose().translate(0.0F, 0.0F, 400.0F);
            InventoryScreen.renderEntityInInventoryFollowsMouse(graphics,
                    x1, y1, x2, y2, modelScale, 0.0625F, mouseX, mouseY, minecraft.player);
            graphics.pose().popPose();
        } finally {
            minecraft.player.setItemSlot(EquipmentSlot.MAINHAND, originalMainhand);
        }
    }

    private void renderCardIcon(GuiGraphics graphics, int centerX, int centerY, boolean large) {
        renderScaledItem(graphics, new ItemStack(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE),
                centerX, centerY, large ? 4.0F : 1.75F);
    }

    private void renderScaledItem(GuiGraphics graphics, ItemStack stack, int centerX, int centerY, float scale) {
        graphics.pose().pushPose();
        graphics.pose().translate(centerX, centerY, 0.0F);
        graphics.pose().scale(scale, scale, 1.0F);
        graphics.renderFakeItem(stack, -8, -8);
        graphics.pose().popPose();
    }

    private ItemStack previewStack(VtuberStoreManager.CatalogEntry product) {
        if (!"SKIN".equals(product.kind())) {
            return ItemStack.EMPTY;
        }
        Item item = switch (product.subtype()) {
            case "knife" -> TMMItems.KNIFE;
            case "revolver" -> TMMItems.REVOLVER;
            case "bat" -> TMMItems.BAT;
            case "grenade" -> TMMItems.GRENADE;
            default -> null;
        };
        if (item == null) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = new ItemStack(item);
        stack.set(SREDataComponentTypes.SKIN, product.value());
        return stack;
    }

    private Component productState(VtuberStoreManager.CatalogEntry product, BackpackState backpack) {
        if (backpack != null && isCardProduct(product)) {
            CardPurchase card = cardPreview(product, backpack);
            if (card.atLimit()) return Component.translatable("message.sre.vtuber_store.card_limit");
            int count = card.current();
            return Component.translatable("screen.sre.vtuber_store.card_count", count)
                    .append(Component.literal("  ·  " + product.price() + " Vtuber Coin"));
        }
        if (missingSkin(product)) return Component.translatable("screen.sre.vtuber_store.missing_skin");
        if (!product.enabled()) return Component.translatable("message.sre.vtuber_store.unavailable");
        return backpack != null && isOwned(product, backpack)
                ? Component.translatable("screen.sre.vtuber_store.owned")
                : Component.literal(product.price() + " Vtuber Coin");
    }

    private CardPurchase cardPreview(VtuberStoreManager.CatalogEntry product, BackpackState backpack) {
        if ("ROLE_CHOICE_CARD".equals(product.kind())) return backpack.previewRoleChoiceCard();
        if ("CARD".equals(product.kind())) return backpack.previewFactionCard(FactionCardType.fromString(product.value()));
        return null;
    }

    private boolean missingSkin(VtuberStoreManager.CatalogEntry product) {
        return "SKIN".equals(product.kind()) && !skinAvailable.test(product);
    }

    private boolean isCardProduct(VtuberStoreManager.CatalogEntry product) {
        return "CARD".equals(product.kind()) || "ROLE_CHOICE_CARD".equals(product.kind());
    }

    private int productStateColor(VtuberStoreManager.CatalogEntry product, BackpackState backpack) {
        if (backpack == null) {
            return TEXT_SECONDARY;
        }
        if (missingSkin(product) || !product.enabled()
                || (isCardProduct(product) && cardPreview(product, backpack).atLimit())) return 0xFFFF8C82;
        if (isOwned(product, backpack)) {
            return TEXT_OWNED;
        }
        return backpack.vtuberCoins >= product.price() ? TEXT_SECONDARY : 0xFFFF8C82;
    }

    private int rarityColor(VtuberStoreManager.CatalogEntry product) {
        return switch (product.rarity()) {
            case "RARE" -> 0xFFAAA6FF;
            case "EPIC" -> 0xFFAA55FF;
            case "LEGENDARY" -> 0xFFFFAA55;
            default -> 0xFFEEEEEE;
        };
    }

    private Component rarityLabel(VtuberStoreManager.CatalogEntry product) {
        return Component.translatable("screen.sre.vtuber_store.rarity." + product.rarity().toLowerCase());
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (dialogState == DialogState.NONE && button == 0) {
            Layout l = layout();
            List<VtuberStoreManager.CatalogEntry> products = filteredProducts();
            int start = scrollRow * l.columns;
            int end = Math.min(products.size(), start + l.rows * l.columns);
            for (int i = start; i < end; i++) {
                int local = i - start;
                if (inside(mouseX, mouseY, l.cardX(local), l.cardY(local), l.cardWidth(), l.cardHeight())) {
                    selectedProductId = products.get(i).id();
                    refreshButtons();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        Layout l = layout();
        if (dialogState == DialogState.NONE && scrollY != 0.0D
                && inside(mouseX, mouseY, l.leftX, l.gridY, l.leftWidth, l.gridHeight)) {
            int direction = scrollY > 0.0D ? -1 : 1;
            scrollRow = Mth.clamp(scrollRow + direction, 0, l.maxScrollRow(filteredProducts().size()));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    private void selectCategory(Category next) {
        category = next;
        scrollRow = 0;
        selectedProductId = null;
        ensureSelection();
        refreshButtons();
    }

    private void ensureSelection() {
        List<VtuberStoreManager.CatalogEntry> products = filteredProducts();
        boolean visible = selectedProductId != null && products.stream()
                .anyMatch(product -> product.id().equals(selectedProductId));
        if (!visible) {
            selectedProductId = products.isEmpty() ? null : products.get(0).id();
        }
    }

    private void purchaseSelected() {
        if (dialogState != DialogState.NONE || ClientVtuberStoreCache.pendingPurchase() != null) return;
        VtuberStoreManager.CatalogEntry product = selectedProduct();
        BackpackState backpack = backpackSnapshot.get();
        if (product != null && purchaseProblem(product, backpack) == null) {
            dialogProduct = product;
            dialogCard = cardPreview(product, backpack);
            dialogState = DialogState.CONFIRM;
            dialogMessageKey = "";
            dialogCardCount = -1;
        }
        refreshButtons(backpack);
    }

    private void confirmPurchase() {
        if (dialogState != DialogState.CONFIRM) return;
        BackpackState backpack = backpackSnapshot.get();
        if (confirmationProblem(backpack) != null) {
            refreshButtons(backpack);
            return;
        }
        waitingFor = ClientVtuberStoreCache.beginPurchase(dialogProduct, dialogCard != null && dialogCard.repaysDebt());
        if (waitingFor == null) {
            refreshButtons(backpack);
            return;
        }
        dialogState = DialogState.WAITING;
        refreshButtons(backpack);
        sendOrder(false);
    }

    private void sendOrder(boolean retry) {
        var order = waitingFor;
        try {
            sendPurchase.accept(order);
        } catch (RuntimeException failure) {
            org.slf4j.LoggerFactory.getLogger(VtuberStoreScreen.class).warn("商店购买请求发送失败", failure);
            // 首次发送直接失败时释放订单。重发失败不能说明上一笔未入账。
            if (!retry && order == ClientVtuberStoreCache.pendingPurchase()) {
                ClientVtuberStoreCache.finishPurchase(order.product().id(), order.requestId());
                applyPurchaseResult(order, false, "screen.sre.vtuber_store.send_failed", -1);
            }
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (dialogState != DialogState.WAITING) return;
        if (waitingFor != ClientVtuberStoreCache.pendingPurchase()) {
            closeDialog();
            return;
        }
        ClientVtuberStoreCache.tickPurchase(waitingFor);
        if (ClientVtuberStoreCache.timedOut(waitingFor) && !dialogConfirmButton.visible) refreshButtons();
    }

    private void handleDialogConfirm() {
        if (dialogState == DialogState.CONFIRM) {
            confirmPurchase();
        } else if (dialogState == DialogState.WAITING && ClientVtuberStoreCache.timedOut(waitingFor)) {
            if (waitingFor.requestId() == 0) {
                onClose();
            } else if (ClientVtuberStoreCache.beginRetry(waitingFor)) {
                refreshButtons();
                sendOrder(true);
            }
        } else if (dialogState == DialogState.SUCCESS || dialogState == DialogState.FAILURE) {
            closeDialog();
        }
    }

    private void closeDialog() {
        dialogState = DialogState.NONE;
        dialogProduct = null;
        dialogCard = null;
        waitingFor = null;
        dialogMessageKey = "";
        dialogCardCount = -1;
        refreshButtons();
    }

    public static void handlePurchaseResult(VtuberStorePurchaseResultPayload payload) {
        PendingPurchase completed = ClientVtuberStoreCache.finishPurchase(payload.productId(), payload.requestId());
        if (completed == null) return;
        Minecraft client = Minecraft.getInstance();
        if (client != null && client.screen instanceof VtuberStoreScreen store) {
            store.applyPurchaseResult(completed, payload.success(), payload.messageKey(), payload.cardCount());
        }
    }

    void applyPurchaseResult(PendingPurchase completed, boolean success, String messageKey, int cardCount) {
        if (dialogState != DialogState.WAITING || waitingFor != completed) return;
        waitingFor = null;
        dialogState = success ? DialogState.SUCCESS : DialogState.FAILURE;
        dialogMessageKey = messageKey;
        dialogCardCount = cardCount;
        refreshButtons();
    }

    private void refreshButtons() {
        refreshButtons(backpackSnapshot.get());
    }

    private void refreshButtons(BackpackState backpack) {
        if (categoryButtons[0] == null) {
            return;
        }
        for (Category value : Category.values()) {
            categoryButtons[value.ordinal()].active = dialogState == DialogState.NONE && category != value;
        }
        VtuberStoreManager.CatalogEntry selected = selectedProduct();
        buyButton.active = dialogState == DialogState.NONE && ClientVtuberStoreCache.pendingPurchase() == null
                && selected != null && purchaseProblem(selected, backpack) == null;
        backButton.active = dialogState == DialogState.NONE;
        boolean timeout = dialogState == DialogState.WAITING && ClientVtuberStoreCache.timedOut(waitingFor);
        boolean retry = timeout && waitingFor.requestId() > 0;
        dialogConfirmButton.visible = timeout || dialogState == DialogState.CONFIRM
                || dialogState == DialogState.SUCCESS || dialogState == DialogState.FAILURE;
        dialogConfirmButton.active = dialogConfirmButton.visible
                && (dialogState != DialogState.CONFIRM || confirmationProblem(backpack) == null);
        dialogCancelButton.visible = retry || dialogState == DialogState.CONFIRM;
        dialogCancelButton.setMessage(Component.translatable(retry ? "gui.back" : "gui.no"));
        dialogConfirmButton.setMessage(Component.translatable(retry ? "screen.sre.vtuber_store.retry"
                : dialogState == DialogState.CONFIRM ? "gui.yes" : "gui.ok"));
        dialogConfirmButton.setX(dialogCancelButton.visible ? width / 2 - 104 : width / 2 - 50);
    }

    private String confirmationProblem(BackpackState backpack) {
        if (dialogProduct == null || !ClientVtuberStoreCache.products().contains(dialogProduct)
                || ClientVtuberStoreCache.pendingPurchase() != null) {
            return "message.sre.vtuber_store.offer_changed";
        }
        String problem = purchaseProblem(dialogProduct, backpack);
        if (problem != null) return problem;
        return Objects.equals(dialogCard, cardPreview(dialogProduct, backpack)) ? null
                : "message.sre.vtuber_store.offer_changed";
    }

    private String purchaseProblem(VtuberStoreManager.CatalogEntry product, BackpackState backpack) {
        if (backpack == null) return "message.sre.vtuber_store.not_loaded";
        if (!product.enabled() || product.price() < 0) return "message.sre.vtuber_store.unavailable";
        if (missingSkin(product)) return "screen.sre.vtuber_store.missing_skin";
        if (isOwned(product, backpack)) return "message.sre.vtuber_store.already_owned";
        if (isCardProduct(product) && cardPreview(product, backpack).atLimit()) {
            return "message.sre.vtuber_store.card_limit";
        }
        return backpack.vtuberCoins < product.price() ? "message.sre.vtuber_store.insufficient" : null;
    }

    private boolean isOwned(VtuberStoreManager.CatalogEntry product, BackpackState backpack) {
        if (!"SKIN".equals(product.kind())) {
            return false;
        }
        boolean storeOwned = backpack.purchasedSkins.contains(
                BackpackManager.storeSkinKey(product.subtype(), product.value()));
        return storeOwned || (minecraft != null && minecraft.player != null
                && ItemSkinManager.isSkinUnlockedForItemType(minecraft.player, product.subtype(), product.value()));
    }

    private VtuberStoreManager.CatalogEntry selectedProduct() {
        if (selectedProductId == null) {
            return null;
        }
        return ClientVtuberStoreCache.products().stream()
                .filter(product -> product.id().equals(selectedProductId)).findFirst().orElse(null);
    }

    private List<VtuberStoreManager.CatalogEntry> filteredProducts() {
        return ClientVtuberStoreCache.products().stream()
                .filter(product -> category == Category.INFO ? false : category == Category.CARD
                        ? isCardProduct(product)
                        : "SKIN".equals(product.kind()) && category.subtype.equals(product.subtype()))
                .toList();
    }

    private Layout layout() {
        int panelWidth = Math.min(width - 30, 720);
        int panelHeight = Math.min(height - 24, 346);
        int panelX = (width - panelWidth) / 2;
        int panelY = Math.max(8, (height - panelHeight) / 2);
        int leftX = panelX + 12;
        int contentWidth = panelWidth - 24;
        int rightWidth = Math.max(150, contentWidth * 34 / 100);
        int leftWidth = contentWidth - rightWidth - 10;
        int tabsY = panelY + 46;
        int gridY = panelY + 72;
        int bottomY = panelY + panelHeight - 28;
        int gridHeight = bottomY - gridY - 8;
        // Leave room for each product's icon, name and price at larger GUI scales.
        int columns = Mth.clamp((leftWidth + GRID_GAP) / (72 + GRID_GAP), 1, 3);
        int rows = gridHeight >= 2 * 76 + GRID_GAP ? 2 : 1;
        return new Layout(panelX, panelY, panelWidth, panelHeight, leftX, leftWidth,
                leftX + leftWidth + 10, rightWidth, tabsY, gridY, gridHeight, bottomY, columns, rows);
    }

    private static boolean inside(double mouseX, double mouseY, int x, int y, int width, int height) {
        return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fillGradient(0, 0, width, height, 0xB0050302, 0xD00C0805);
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private record Layout(int panelX, int panelY, int panelWidth, int panelHeight,
            int leftX, int leftWidth, int rightX, int rightWidth,
            int tabsY, int gridY, int gridHeight, int bottomY, int columns, int rows) {
        private int cardWidth() {
            return (leftWidth - GRID_GAP * (columns - 1)) / columns;
        }

        private int cardHeight() {
            return (gridHeight - GRID_GAP * (rows - 1)) / rows;
        }

        private int cardX(int index) {
            return leftX + index % columns * (cardWidth() + GRID_GAP);
        }

        private int cardY(int index) {
            return gridY + index / columns * (cardHeight() + GRID_GAP);
        }

        private int maxScrollRow(int productCount) {
            return Math.max(0, (productCount + columns - 1) / columns - rows);
        }
    }

    private enum Category {
        KNIFE("knife", "screen.sre.vtuber_store.filter.knife"),
        REVOLVER("revolver", "screen.sre.vtuber_store.filter.revolver"),
        GRENADE("grenade", "screen.sre.vtuber_store.filter.grenade"),
        BAT("bat", "screen.sre.vtuber_store.filter.bat"),
        CARD("", "screen.sre.vtuber_store.tab.cards"),
        INFO("", "screen.sre.vtuber_store.tab.info");

        private final String subtype;
        private final String translationKey;

        Category(String subtype, String translationKey) {
            this.subtype = subtype;
            this.translationKey = translationKey;
        }

        private Component label() {
            return Component.translatable(translationKey);
        }
    }

    private enum DialogState { NONE, CONFIRM, WAITING, SUCCESS, FAILURE }
}
