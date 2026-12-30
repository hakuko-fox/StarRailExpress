package io.wifi.starrailexpress.client.ponder;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RoleTutorialKeysTest {
    private static List<String> prompts(String role) throws IOException {
        String path = "/assets/starrailexpress/ponderer/scenes/role_tutorial_" + role + ".json";
        List<String> keys = new ArrayList<>();
        try (var stream = RoleTutorialKeysTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, path);
            var root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var scene : root.getAsJsonArray("scenes")) {
                for (var step : scene.getAsJsonObject().getAsJsonArray("steps")) {
                    var data = step.getAsJsonObject();
                    if (!"starrailexpress:role_key".equals(data.get("type").getAsString())) continue;
                    var args = data.getAsJsonObject("parameters");
                    assertFalse(args.has("key"), role + " must follow the player's controls");
                    String key = args.has("keyBind") ? args.get("keyBind").getAsString() : "ability";
                    if ("inventory".equals(key)) assertEquals("key.inventory", args.get("text").getAsString());
                    if ("attack".equals(key)) assertEquals("key.attack", args.get("text").getAsString());
                    if ("task_instinct".equals(key))
                        assertEquals("ponder.starrailexpress.ponder.press_instinct", args.get("text").getAsString());
                    if ("use".equals(key) || "sneak_use".equals(key))
                        assertEquals("key.use", args.get("text").getAsString());
                    keys.add(key);
                }
            }
        }
        return keys;
    }

    @Test
    void inventoryActionsShowTheInventoryKeyInsteadOfCasting() throws IOException {
        for (var role : List.of("missionary", "party_killer", "silencer", "meowlen", "yuyue"))
            assertEquals(List.of("inventory"), prompts(role), role);
    }

    @Test
    void itemTutorialsShowUseAndTheAppropriateModifier() throws IOException {
        assertEquals(List.of("use", "next_ability"), prompts("magic_apprentice"));
        assertEquals(List.of("ability", "ability", "use", "use"), prompts("assault_trooper"));
        assertEquals(List.of("use"), prompts("wayfarer"));
        assertEquals(List.of("use", "sneak_use"), prompts("guest_ghost"));
        assertEquals("use", prompts("wizard").getFirst());
    }

    @Test
    void separateInventoryAndHeldItemActionsFromDirectCasts() throws IOException {
        assertEquals(List.of("inventory", "ability"), prompts("exampler"));
        assertEquals(List.of("next_ability", "next_ability", "next_ability", "ability",
                "next_ability", "ability", "next_ability", "ability", "use"), prompts("star_gatherer"));
        assertEquals(List.of("task_instinct", "ability", "next_ability", "ability", "inventory"), prompts("embalmer"));
        assertEquals(List.of("ability", "ability", "use", "use", "attack", "sneak_ability"), prompts("ma_chen_xu"));
        assertEquals(List.of("ability", "ability", "next_ability", "ability", "inventory"),
                prompts("roulette_devil"));
        assertEquals(List.of("ability"), prompts("dream"));
    }

    @Test
    void normalSneakingAndModeActionsAreDistinct() throws IOException {
        for (var role : List.of("doomed_sinner", "pelican", "everly", "halic", "tinalis"))
            assertEquals(List.of("ability", "sneak_ability"), prompts(role), role);
        assertEquals(List.of("ability", "task_instinct", "inventory", "sneak_ability", "task_instinct"), prompts("amon"));
        assertEquals(List.of("ability", "sneak_ability", "sneak_ability", "sneak_ability"), prompts("fog_guest"));
        assertEquals(List.of("ability", "ability", "sneak_ability"), prompts("hakukofox"));
        assertEquals(List.of("task_instinct", "sneak_ability", "sneak_ability", "ability",
                "next_ability", "sneak_next_ability"), prompts("voice_changer"));
        assertEquals(List.of("ability", "ability", "sneak_ability", "sneak_ability"), prompts("shadow_falcon"));
        assertEquals(List.of("ability", "next_ability", "ability"), prompts("mushroom_scholar"));
        assertEquals(List.of("ability", "ability", "next_ability", "ability",
                "next_ability", "ability", "next_ability", "ability"), prompts("pooler"));
        assertEquals(List.of("use", "use", "use", "ability", "sneak_next_ability", "ability"), prompts("puppeteer"));
    }

    @Test
    void keyInstructionsAreTranslatedForTheDisplayedAction() throws IOException {
        String prefix = "role_tutorial_";
        List<String> roles;
        try (var files = Files.list(Path.of("src/main/resources/assets/starrailexpress/ponderer/scenes"))) {
            roles = files.map(f -> f.getFileName().toString())
                    .filter(n -> n.startsWith(prefix) && n.endsWith(".json"))
                    .map(n -> n.substring(prefix.length(), n.length() - ".json".length())).sorted().toList();
        }
        assertTrue(roles.containsAll(List.of("embalmer", "silent_killer", "amon", "ma_chen_xu", "yuyue")));
        var supported = List.of("ability", "next_ability", "sneak_ability", "sneak_next_ability",
                "inventory", "use", "sneak_use", "attack", "task_instinct");
        for (var role : roles) {
            for (var key : prompts(role)) assertTrue(supported.contains(key), role + " " + key);
            var path = "/assets/starrailexpress/ponderer/scenes/role_tutorial_" + role + ".json";
            try (var stream = RoleTutorialKeysTest.class.getResourceAsStream(path)) {
                assertNotNull(stream, path);
                var root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
                List<String> english = new ArrayList<>();
                collectCaptions(root, english);
                assertFalse(english.isEmpty());
                assertTrue(english.stream().noneMatch(line -> line.matches("(?s).*\\p{IsHan}.*")), role);
                if (role.equals("embalmer")) {
                    assertTrue(english.stream().anyMatch(line -> line.contains("Palette") && line.contains("8")));
                    assertTrue(english.stream().anyMatch(line -> line.contains("Inventory key") && line.contains("80")));
                }
                if (role.equals("silent_killer")) {
                    assertTrue(english.stream().anyMatch(line -> line.contains("Grand Finale") && line.contains("2.5")));
                    assertTrue(english.stream().anyMatch(line -> line.contains("Skill-switch key") && line.contains("Skill key")));
                    assertEquals(List.of("ability", "ability", "next_ability", "ability"), prompts(role));
                }
            }
        }
    }

    private static void collectCaptions(com.google.gson.JsonElement node, List<String> captions) {
        if (node.isJsonObject()) {
            var obj = node.getAsJsonObject();
            if (obj.has("zh_tw") || obj.has("zh_cn") || obj.has("en_us")) {
                for (var locale : List.of("zh_tw", "zh_cn", "en_us"))
                    assertTrue(obj.has(locale) && !obj.get(locale).getAsString().isBlank(), obj::toString);
                captions.add(obj.get("en_us").getAsString());
            }
            for (var entry : obj.entrySet()) collectCaptions(entry.getValue(), captions);
        } else if (node.isJsonArray()) {
            for (var child : node.getAsJsonArray()) collectCaptions(child, captions);
        }
    }

    @Test
    void automaticEffectsDoNotAskPlayersToCast() throws IOException {
        assertEquals(List.of("task_instinct"), prompts("bandit"));
        assertEquals(List.of("task_instinct", "task_instinct"), prompts("lost_killer"));
        for (var role : List.of("better_vigilante", "furandoru", "halloween_pact", "houjuu_nue",
                "mustard_puppet", "painter"))
            assertTrue(prompts(role).isEmpty(), role);
    }
}
