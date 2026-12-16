package org.agmas.noellesroles.game.roles.vtuber;

import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class SymbiosisDeathTest {
    @Test void passiveDeathCannotCreditPreviousDamageButOtherDeathsStillCan() {
        var resolution = VtuberRoleRuntime.ALLOW_KILLER_RESOLUTION;
        assertFalse(resolution.allow(null, true, null, ResourceLocation.parse("noellesroles:luna_yoru_symbiosis"), true));
        assertTrue(resolution.allow(null, true, null, ResourceLocation.parse("starrailexpress:poison"), false));
        assertTrue(resolution.allow(null, true, null, ResourceLocation.parse("other:luna_yoru_symbiosis"), true));
    }
}
