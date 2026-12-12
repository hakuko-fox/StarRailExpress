package org.agmas.noellesroles.game.roles.vtuber;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class YoujinTrayTrapTest {
    private static final String RUNTIME = "org/agmas/noellesroles/game/roles/vtuber/VtuberRoleRuntime.java";

    @Test
    void successfulPickupMarksTheActualServingBeforeThePlayerCanSwitchSlots() throws IOException {
        String platter = source("io/wifi/starrailexpress/content/block/PlatterBlock.java");
        inOrder(platter, "if (heldFromPlatter < takeLimit)", "ItemStack randomItem =",
                "TRAY_SERVING.invoker().prepare(world, pos, randomItem)",
                "player.setItemInHand(InteractionHand.MAIN_HAND, randomItem)");

        String runtime = source(RUNTIME);
        int listenerStart = runtime.indexOf("TRAY_SERVING.register(");
        assertTrue(listenerStart >= 0);
        String listener = runtime.substring(listenerStart, runtime.indexOf("});", listenerStart));
        inOrder(listener, "FOOD_TRAPS.remove(GlobalPos.of(level.dimension(), pos))",
                "if (owner != null)", "serving.set(SREDataComponentTypes.OWNER");
        assertFalse(listener.contains("schedule("));
        assertFalse(listener.contains("getMainHandItem"));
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
