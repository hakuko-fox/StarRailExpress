package org.agmas.noellesroles.game.roles.vtuber;

import com.mojang.serialization.Codec;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class YoujinTrayTrapTest {
    private static final String RUNTIME = "org/agmas/noellesroles/game/roles/vtuber/VtuberRoleRuntime.java";

    @Test
    void successfulPickupMarksTheActualServingBeforeThePlayerCanSwitchSlots() throws IOException {
        String platter = source("io/wifi/starrailexpress/content/block/PlatterBlock.java");
        inOrder(platter, "if (heldFromPlatter < takeLimit)", "ItemStack randomItem =",
                "TRAY_SERVING.invoker().prepare(world, pos, randomItem)",
                "player.setItemInHand(InteractionHand.MAIN_HAND, randomItem)");
        String waiter = source("org/agmas/noellesroles/game/roles/innocence/waiter/WaiterRole.java");
        inOrder(waiter, "if (heldFromPlatter >= TRAY_TAKE_LIMIT)", "return true;", "ItemStack randomItem =",
                "TRAY_SERVING.invoker().prepare(level, pos, randomItem)",
                "player.setItemInHand(InteractionHand.MAIN_HAND, randomItem)");

        String runtime = source(RUNTIME);
        int listenerStart = runtime.indexOf("TRAY_SERVING.register(");
        assertTrue(listenerStart >= 0);
        String listener = runtime.substring(listenerStart, runtime.indexOf("});", listenerStart));
        assertTrue(listener.contains("markTrappedServing(FOOD_TRAPS, GlobalPos.of(level.dimension(), pos), serving, SREDataComponentTypes.OWNER)"));
        assertFalse(listener.contains("schedule("));
        assertFalse(listener.contains("getMainHandItem"));
    }

    @Test
    void onlyTheFirstServingAtTheTrappedTrayCarriesTheOwner() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var ownerType = DataComponentType.<String>builder().persistent(Codec.STRING).build();
        var owner = UUID.randomUUID();
        var tray = GlobalPos.of(Level.OVERWORLD, BlockPos.ZERO);
        var traps = new HashMap<GlobalPos, UUID>();
        traps.put(tray, owner);
        var food = Items.APPLE.getDefaultInstance();
        var first = food.copy();
        var second = food.copy();

        VtuberRoleRuntime.markTrappedServing(traps, GlobalPos.of(Level.NETHER, BlockPos.ZERO), food, ownerType);
        assertEquals(owner, traps.get(tray));
        VtuberRoleRuntime.markTrappedServing(traps, tray, first, ownerType);
        VtuberRoleRuntime.markTrappedServing(traps, tray, second, ownerType);
        assertNull(food.get(ownerType));
        assertEquals(owner.toString(), first.get(ownerType));
        assertNull(second.get(ownerType));
        assertTrue(traps.isEmpty());
    }

    @Test
    void potionCompletionSettlesTheServingOnceBeforeTheStackIsConsumed() throws IOException {
        String potion = source("io/wifi/starrailexpress/mixin/item/PotionItemMixin.java");
        inOrder(potion, "if (player instanceof ServerPlayer sp)", "FoodDrinkGlowComponent.playerDrink(sp, itemStack)",
                "itemStack.consume(1, player)", "cir.setReturnValue(itemStack)");
        assertEquals(potion.indexOf("FoodDrinkGlowComponent.playerDrink("),
                potion.lastIndexOf("FoodDrinkGlowComponent.playerDrink("));
        String drinks = source("org/agmas/noellesroles/component/FoodDrinkGlowComponent.java");
        inOrder(drinks, "void playerDrink(", "VtuberRoleRuntime.onConsume(p, item)", "void playerEat(");
        inOrder(source(RUNTIME), "void onConsume(", "stack.remove(SREDataComponentTypes.OWNER)",
                "ModRoles.YOUJIN", "MobEffects.CONFUSION", "MoneyUtils.addToBalance(owner, 20)");
    }

    private static String source(String file) throws IOException {
        return Files.readString(Path.of("src/main/java", file));
    }

    private static void inOrder(String source, String... tokens) {
        int start = 0;
        for (String token : tokens) {
            int found = source.indexOf(token, start);
            assertTrue(found >= 0, token);
            start = found + token.length();
        }
    }
}
