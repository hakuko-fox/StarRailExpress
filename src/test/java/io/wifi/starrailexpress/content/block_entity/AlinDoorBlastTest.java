package io.wifi.starrailexpress.content.block_entity;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AlinDoorBlastTest {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final class TestDoor extends SmallDoorBlockEntity {
        boolean blocksOpen;
        boolean blocked;
        int marks;

        TestDoor() {
            super(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.OAK_DOOR.defaultBlockState());
            lastUpdate = 1000;
        }

        @Override protected void toggleOpen(int ticks) {
            if (!blocked) open = !open;
        }
        @Override protected void toggleBlocks() { blocksOpen = open; }
        @Override protected void playToggleSound() {}
        @Override public void recordTamper(byte tool) { marks++; }
    }

    @Test
    void blastForcesAnOpeningEvenWhenNormalToggleIsUnavailable() {
        var door = new TestDoor();
        door.setJammed(20);
        door.toggle(false);
        assertFalse(door.isOpen());
        assertTrue(door.tryBlast());
        assertTrue(door.isOpen());
        assertTrue(door.blocksOpen);
        assertTrue(door.isBlasted());
        assertFalse(door.isJammed());
        assertFalse(door.tryBlast());
        assertEquals(1, door.marks);
    }

    @Test
    void aFailedOpeningDoesNotCommitAndMayBeRetried() {
        var door = new TestDoor();
        door.setJammed(20);
        door.blocked = true;
        assertFalse(door.tryBlast());
        assertFalse(door.isBlasted());
        assertTrue(door.isJammed());
        assertEquals(0, door.marks);
        door.blocked = false;
        assertTrue(door.tryBlast());
    }
}
