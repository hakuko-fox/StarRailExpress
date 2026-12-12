package org.agmas.noellesroles.role.vtuber;

import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.SlotAccess;
import net.minecraft.world.inventory.ClickAction;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class YouxiCornflowerBundleTest {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void roleFlowerOptsOutOfContainerItems() throws Exception {
        String role = Files.readString(Path.of("src/main/java/org/agmas/noellesroles/role/vtuber/YouxiRole.java"));
        String flower = role.substring(role.indexOf("class CornflowerItem"));
        assertTrue(flower.matches("(?s).*boolean\\s+canFitInsideContainerItems\\s*\\(\\s*\\)\\s*\\{\\s*return\\s+false\\s*;\\s*\\}.*"));
    }

    @Test void bothBundleClickDirectionsLeaveAnExcludedItemInPlace() {
        // The standalone vanilla registry supplies a shulker box with the same storage opt-out.
        ItemStack excluded = Items.SHULKER_BOX.getDefaultInstance();
        assertFalse(excluded.getItem().canFitInsideContainerItems());
        ItemStack bundle = Items.BUNDLE.getDefaultInstance();
        Slot slot = new Slot(new SimpleContainer(1), 0, 0, 0);

        slot.set(excluded);
        assertTrue(Items.BUNDLE.overrideStackedOnOther(bundle, slot, ClickAction.SECONDARY, null));
        assertSame(excluded, slot.getItem());
        assertEquals(1, excluded.getCount());
        assertTrue(bundle.get(DataComponents.BUNDLE_CONTENTS).isEmpty());

        slot.set(bundle);
        assertTrue(Items.BUNDLE.overrideOtherStackedOnMe(bundle, excluded, slot, ClickAction.SECONDARY,
                null, SlotAccess.NULL));
        assertEquals(1, excluded.getCount());
        assertTrue(bundle.get(DataComponents.BUNDLE_CONTENTS).isEmpty());
    }
}
