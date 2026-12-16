package org.agmas.noellesroles.game.roles.vtuber;

import java.util.UUID;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VtuberForcedMovementTest {
    private static final ResourceKey<Level> WORLD =
            ResourceKey.create(Registries.DIMENSION, ResourceLocation.withDefaultNamespace("overworld"));
    private static final ResourceKey<Level> OTHER =
            ResourceKey.create(Registries.DIMENSION, ResourceLocation.withDefaultNamespace("the_nether"));
    private final UUID caster = UUID.randomUUID();

    @Test
    void attractionEndsWhenEitherPlayerLeavesTheCastDimensionOrTimeRunsOut() {
        var pull = new VtuberRoleRuntime.ForcedMovement(caster, WORLD, true, 100);
        assertTrue(pull.active(99, WORLD, WORLD));
        assertFalse(pull.active(99, OTHER, WORLD));
        assertFalse(pull.active(99, WORLD, OTHER));
        assertFalse(pull.active(99, OTHER, OTHER));
        assertFalse(pull.active(100, WORLD, WORLD));
    }

    @Test
    void overlappingPlayersArePushedAlongTheCastersHorizontalFacing() {
        var push = new VtuberRoleRuntime.ForcedMovement(caster, WORLD, false, 100);
        Vec3 sameColumn = new Vec3(0, 1, 0);
        Vec3 velocity = push.horizontalVelocity(Vec3.ZERO, sameColumn, 90);
        assertEquals(-0.23, velocity.x, 0.0001);
        assertEquals(0, velocity.y, 0.0001);
        assertEquals(0, velocity.z, 0.0001);

        Vec3 beside = new Vec3(3, 10, 4);
        assertEquals(0.138, push.horizontalVelocity(Vec3.ZERO, beside, 90).x, 0.0001);
        var pull = new VtuberRoleRuntime.ForcedMovement(caster, WORLD, true, 100);
        assertEquals(-0.184, pull.horizontalVelocity(Vec3.ZERO, beside, 90).z, 0.0001);
        assertEquals(Vec3.ZERO, pull.horizontalVelocity(Vec3.ZERO, sameColumn, 90));
    }

    @Test
    void immobilizationAndPetrificationCancelBothPushAndPullButDoNotCancelGravity() {
        for (boolean pull : new boolean[]{false, true}) {
            var movement = new VtuberRoleRuntime.ForcedMovement(caster, WORLD, pull, 100);
            var target = new Vec3(4, 0, 0);
            var speed = movement.horizontalVelocity(Vec3.ZERO, target, 0);
            assertEquals(pull ? -0.23 : 0.23, speed.x, 0.00001);
            assertTrue(VtuberRoleRuntime.ForcedMovement.canMove(false, false));
            assertFalse(VtuberRoleRuntime.ForcedMovement.canMove(false, true));
            assertFalse(VtuberRoleRuntime.ForcedMovement.canMove(true, false));
            assertFalse(VtuberRoleRuntime.ForcedMovement.canMove(true, true));
            assertEquals(new Vec3(0, -0.1, 0),
                    VtuberRoleRuntime.ForcedMovement.stopHorizontal(speed.add(0, -0.1, 0)));
        }
    }
}
