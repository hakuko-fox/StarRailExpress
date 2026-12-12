package org.agmas.noellesroles.role.vtuber;

import io.wifi.starrailexpress.api.NormalRole;
import io.wifi.starrailexpress.api.TMMRoles;
import io.wifi.starrailexpress.api.data.RoleData;
import io.wifi.starrailexpress.api.data.RoleDataContext;
import io.wifi.starrailexpress.api.impl.SimpleRoleData;
import io.wifi.starrailexpress.event.AfterShieldAllowPlayerDeath;
import io.wifi.starrailexpress.event.ItemGameplayEvents;
import io.wifi.starrailexpress.game.GameUtils;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import org.agmas.noellesroles.init.ModItems;

public class YouxiRole extends NormalRole {
    public YouxiRole(ResourceLocation id) {
        super(id, 0x5486D2, true, false, MoodType.REAL, TMMRoles.CIVILIAN.getMaxSprintTime(), false);
        setCanSeeCoin(true);
        setCanIgnoreBlackout(true);
        setRoleData(FlowerData::new);
    }

    public static void registerEvents() {
        ItemGameplayEvents.BEFORE_ROLE_DROP.register(YouxiRole::beforeDrop);
        AfterShieldAllowPlayerDeath.EVENT.register((player, reason) ->
                !(player instanceof ServerPlayer holder) || !protect(holder));
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof ItemEntity dropped && isFlower(dropped.getItem())) {
                if (activeOwner(level, dropped.getItem()) == null) {
                    dropped.discard();
                } else {
                    dropped.setUnlimitedLifetime();
                }
            }
        });
    }

    public static void giveInitialItems(ServerPlayer player) {
        FlowerData state = RoleData.getNullable(FlowerData.class, player);
        if (state != null && state.token == null) {
            state.queueFlower(player);
        }
    }

    private static ItemStack createFlower(ServerPlayer owner, UUID token) {
        ItemStack flower = new ItemStack(ModItems.YOUXI_CORNFLOWER);
        CompoundTag tag = new CompoundTag();
        tag.putUUID("Owner", owner.getUUID());
        tag.putUUID("Flower", token);
        flower.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return flower;
    }

    private static InteractionResult beforeDrop(Player player, ItemStack stack) {
        if (!isFlower(stack)) {
            return InteractionResult.PASS;
        }
        if (player.getUUID().equals(readId(stack, "Owner"))
                && (!(player instanceof ServerPlayer owner) || activeOwner(owner.serverLevel(), stack) == owner)) {
            return InteractionResult.SUCCESS;
        }
        if (player instanceof ServerPlayer holder) {
            holder.containerMenu.sendAllDataToRemote();
        }
        return InteractionResult.FAIL;
    }

    public static boolean blocksInventoryClick(Player player, AbstractContainerMenu menu,
            int slotIndex, int button, ClickType clickType) {
        var slot = slotIndex >= 0 && slotIndex < menu.slots.size() ? menu.getSlot(slotIndex) : null;
        ItemStack carried = menu.getCarried();
        ItemStack selected = slot == null ? ItemStack.EMPTY : slot.getItem();
        if (clickType == ClickType.THROW || slotIndex == -999) {
            ItemStack dropped = slotIndex == -999 ? carried : selected;
            return isFlower(dropped) && beforeDrop(player, dropped) == InteractionResult.FAIL;
        }
        boolean swappingFlower = clickType == ClickType.SWAP && button >= 0
                && button < player.getInventory().getContainerSize() && isFlower(player.getInventory().getItem(button));
        return (isFlower(carried) || isFlower(selected) || swappingFlower)
                && (clickType == ClickType.QUICK_MOVE || slot == null || slot.container != player.getInventory());
    }

    private static boolean protect(ServerPlayer holder) {
        if (consumeProtection(holder, holder.containerMenu.getCarried())) {
            holder.containerMenu.broadcastChanges();
            return true;
        }
        for (int slot = 0; slot < holder.getInventory().getContainerSize(); slot++) {
            if (consumeProtection(holder, holder.getInventory().getItem(slot))) {
                holder.getInventory().setChanged();
                return true;
            }
        }
        return false;
    }

    private static boolean consumeProtection(ServerPlayer holder, ItemStack stack) {
        if (!isFlower(stack)) {
            return false;
        }
        ServerPlayer owner = activeOwner(holder.serverLevel(), stack);
        if (owner == null || owner == holder || !GameUtils.isPlayerAliveAndSurvival(owner)) {
            return false;
        }
        stack.shrink(1);
        RoleData.getNullable(FlowerData.class, owner).queueFlower(owner);
        return true;
    }

    private static boolean isFlower(ItemStack stack) {
        return stack.is(ModItems.YOUXI_CORNFLOWER);
    }

    private static ServerPlayer activeOwner(ServerLevel level, ItemStack flower) {
        UUID ownerId = readId(flower, "Owner");
        UUID token = readId(flower, "Flower");
        if (ownerId == null || token == null) {
            return null;
        }
        ServerPlayer owner = level.getServer().getPlayerList().getPlayer(ownerId);
        FlowerData state = owner == null ? null : RoleData.getNullable(FlowerData.class, owner);
        return state != null && token.equals(state.token) ? owner : null;
    }

    private static UUID readId(ItemStack stack, String key) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return null;
        }
        CompoundTag tag = data.copyTag();
        return tag.hasUUID(key) ? tag.getUUID(key) : null;
    }

    @Override
    public void onDeath(Player victim, boolean spawnBody, Player killer, ResourceLocation reason, boolean forced) {
        if (victim instanceof ServerPlayer owner) {
            FlowerData state = RoleData.getNullable(FlowerData.class, owner);
            if (state != null) {
                state.removeFlower(owner);
            }
        }
    }

    private static final class FlowerData extends SimpleRoleData {
        private UUID token;
        private boolean awaitingSpace;

        private FlowerData(RoleDataContext context) {
            super(context);
        }

        @Override public void writeToSyncNbt(CompoundTag tag, HolderLookup.Provider provider) {}
        @Override public void readFromSyncNbt(CompoundTag tag, HolderLookup.Provider provider) {}

        private void queueFlower(ServerPlayer owner) {
            token = UUID.randomUUID();
            awaitingSpace = !owner.getInventory().add(createFlower(owner, token));
        }

        @Override
        public void serverTick() {
            if (awaitingSpace && player instanceof ServerPlayer owner && GameUtils.isPlayerAliveAndSurvival(owner)) {
                awaitingSpace = !owner.getInventory().add(createFlower(owner, token));
            }
        }

        @Override
        public void clear() {
            if (player instanceof ServerPlayer owner) {
                removeFlower(owner);
            }
        }

        private void removeFlower(ServerPlayer owner) {
            UUID expired = token;
            token = null;
            awaitingSpace = false;
            if (expired == null) {
                return;
            }
            for (ServerPlayer holder : owner.getServer().getPlayerList().getPlayers()) {
                ItemStack carried = holder.containerMenu.getCarried();
                if (isFlower(carried) && expired.equals(readId(carried, "Flower"))) {
                    holder.containerMenu.setCarried(ItemStack.EMPTY);
                    holder.containerMenu.broadcastChanges();
                }
                for (int slot = 0; slot < holder.getInventory().getContainerSize(); slot++) {
                    ItemStack stack = holder.getInventory().getItem(slot);
                    if (isFlower(stack) && expired.equals(readId(stack, "Flower"))) {
                        holder.getInventory().setItem(slot, ItemStack.EMPTY);
                    }
                }
            }
            for (ServerLevel level : owner.getServer().getAllLevels()) {
                for (Entity entity : level.getAllEntities()) {
                    if (entity instanceof ItemEntity dropped && isFlower(dropped.getItem())
                            && expired.equals(readId(dropped.getItem(), "Flower"))) {
                        dropped.discard();
                    }
                }
            }
        }
    }

    /** 保留矢车菊外观，不允许种下职业道具。 */
    public static class CornflowerItem extends Item {
        public CornflowerItem() {
            super(new Item.Properties().stacksTo(1));
        }

        @Override
        public boolean canFitInsideContainerItems() {
            return false;
        }

        @Override
        public void inventoryTick(ItemStack stack, Level level, Entity entity, int slot, boolean selected) {
            if (level instanceof ServerLevel serverLevel && activeOwner(serverLevel, stack) == null) {
                stack.setCount(0);
            }
        }
    }
}
