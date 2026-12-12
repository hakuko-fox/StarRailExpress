package org.agmas.noellesroles.game.roles.vtuber;

import net.minecraft.world.InteractionResult;
import org.agmas.noellesroles.role.vtuber.YuyueRole;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class YuyueNoteTargetTest {
    @Test void absentRecipientPassesWithoutSpawningANoteOrAccessingTheStack() {
        assertEquals(InteractionResult.PASS,
                YuyueRole.attachNote(null, null, null, level -> fail("No note should be created")));
    }

    @Test void onlyPlayerTargetsReachThePathThatConsumesTheNote() throws Exception {
        String source = Files.readString(Path.of("src/main/java/org/agmas/noellesroles/role/vtuber/YuyueRole.java"));
        int rejectMob = source.indexOf("if (!(target instanceof Player recipient)) return InteractionResult.PASS");
        int addNote = source.indexOf("if (!level.addFreshEntity(note)) return InteractionResult.FAIL");
        assertTrue(rejectMob >= 0 && rejectMob < addNote);
        assertTrue(addNote < source.indexOf("stack.shrink(1)"));
    }
}
