package org.agmas.noellesroles.role.vtuber;

import com.google.gson.JsonParser;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.Bootstrap;
import org.agmas.noellesroles.game.roles.vtuber.FoxCorpsePrivacy;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VtuberChatPacketTest {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void baiyuCanExamineUnnamedAndConcealedBodies() {
        Component hidden = FoxCorpsePrivacy.hiddenText();
        for (String name : new String[]{null, "", " "}) {
            var result = roundTrip(BaiyuRole.corpseResult(name, hidden, hidden), false);
            assertEquals("message.noellesroles.baiyu.corpse_result", result.getKey());
            assertArrayEquals(new Object[]{Component.translatable("sre.general.unknown"), hidden, hidden}, result.getArgs());
        }
        var result = roundTrip(BaiyuRole.corpseResult("Alex", null, Component.literal("reason")), false);
        // The chat codec decodes plain literal arguments as strings.
        assertArrayEquals(new Object[]{"Alex", Component.translatable("sre.general.unknown"), "reason"}, result.getArgs());
    }

    @Test void yuyueNamesTheRecipientWithoutUsingThePaidNoteTemplate() throws IOException {
        var note = roundTrip(YuyueRole.noteAttachedMessage(Component.literal("Alex")), true);
        assertEquals("message.noellesroles.yuyue.note_attached", note.getKey());
        assertEquals(1, note.getArgs().length);
        for (var locale : new String[]{"zh_tw", "zh_cn", "en_us"}) {
            var file = Path.of("src/main/resources/assets/noellesroles/lang", locale + ".json");
            var lang = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            String template = lang.get(note.getKey()).getAsString();
            String rendered = Component.translatableWithFallback(note.getKey(), template, note.getArgs()).getString();
            assertTrue(rendered.contains("Alex"), locale);
            assertFalse(rendered.contains("%s"), locale);
            assertFalse(lang.get("message.noellesroles.vtuber.fox_unreadable").getAsString().isBlank(), locale);
        }
    }

    private static TranslatableContents roundTrip(Component message, boolean overlay) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            var codec = ClientboundSystemChatPacket.STREAM_CODEC;
            codec.encode(buffer, new ClientboundSystemChatPacket(message, overlay));
            var packet = codec.decode(buffer);
            assertEquals(overlay, packet.overlay());
            return assertInstanceOf(TranslatableContents.class, packet.content().getContents());
        } finally {
            buffer.release();
        }
    }
}
