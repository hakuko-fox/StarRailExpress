package org.agmas.noellesroles.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

class RoleSkillLanguageTest {
    private static final List<String> LANGUAGES = List.of("zh_tw", "zh_cn", "en_us");
    private static final String INTRO = "info.screen.roleid.";
    private static final String SELECT = "[key:next_skill]";
    private static final String CAST = "[key:skill]";
    private static final String SNEAK = "[key:sneak]+";
    private static final String INVENTORY = "[key:inventory]";

    private static JsonObject language(String namespace, String locale) throws IOException {
        String path = "/assets/" + namespace + "/lang/" + locale + ".json";
        try (var resource = RoleSkillLanguageTest.class.getResourceAsStream(path)) {
            assertNotNull(resource, path);
            return JsonParser.parseReader(new InputStreamReader(resource, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static boolean translated(JsonObject entries, String key) {
        return entries.has(key) && !entries.get(key).getAsString().isBlank()
                && !key.equals(entries.get(key).getAsString());
    }

    @Test
    void everyRoleIntroductionHasANameAndFullTextInEachLanguage() throws IOException {
        var ids = language("role_modifier_intro", "zh_tw").keySet().stream()
                .filter(k -> k.startsWith(INTRO) && !k.endsWith(".simple"))
                .map(k -> k.substring(INTRO.length())).toList();
        assertFalse(ids.isEmpty());
        var missing = new TreeSet<String>();
        for (var locale : LANGUAGES) {
            var names = language("role_name_goals", locale);
            var mod = language("noellesroles", locale);
            var intro = language("role_modifier_intro", locale);
            for (var id : ids) {
                String name = "announcement.star.role." + id;
                if (!translated(names, name) && !translated(mod, name)) missing.add(locale + " " + name);
                if (!translated(intro, INTRO + id)) missing.add(locale + " " + INTRO + id);
            }
        }
        assertTrue(missing.isEmpty(), missing::toString);
    }

    @Test
    void roleHintsDistinguishCyclingSneakingAndInventoryActions() throws IOException {
        for (var locale : LANGUAGES) {
            var roles = language("role_modifier_intro", locale);
            var skills = language("skill_intro", locale);
            for (var id : List.of("bio_infected", "bio_terminator")) {
                for (var suffix : List.of("", ".simple")) {
                    String hint = roles.get(INTRO + id + suffix).getAsString();
                    assertTrue(hint.contains(SELECT) && hint.contains(CAST) && hint.contains(SNEAK + CAST),
                            locale + " " + id + suffix);
                    assertFalse(hint.contains("with V") || hint.contains("按V"), hint);
                }
            }
            for (var id : List.of("bio_human", "bio_ghost_hunter")) {
                for (var suffix : List.of("", ".simple")) {
                    String key = "skill.intro.role." + id + suffix;
                    assertTrue(skills.get(key).getAsString().contains(SNEAK + CAST), locale + " " + key);
                    assertTrue(roles.get(INTRO + id + suffix).getAsString().contains(SNEAK + CAST),
                            locale + " " + id + suffix);
                }
            }
            for (var id : List.of("missionary", "party_killer", "silencer")) {
                assertTrue(roles.get(INTRO + id).getAsString().contains(INVENTORY), locale + " " + id);
                assertTrue(skills.get("skill.intro.role." + id).getAsString().contains(INVENTORY), locale + " " + id);
            }
            for (var id : List.of("mushroom_scholar", "saigyouji_yuyuko")) {
                for (var suffix : List.of("", ".simple")) {
                    for (var hint : List.of(roles.get(INTRO + id + suffix),
                            skills.get("skill.intro.role." + id + suffix))) {
                        String text = hint.getAsString();
                        int select = text.indexOf(SELECT);
                        assertTrue(select >= 0 && text.indexOf(CAST, select) > select, locale + " " + id + suffix);
                    }
                }
            }
            assertTrue(roles.get(INTRO + "puppeteer").getAsString().contains(SNEAK + SELECT));
            assertTrue(skills.get("skill.intro.role.him").getAsString().contains(SELECT));
            assertTrue(skills.get("skill.intro.role.yuyue").getAsString().contains(" E "));
            assertFalse(language("item_intro", locale).get("shop.noellesroles.undead_lord.summon_charm.desc")
                    .getAsString().contains("Shift+R"));
        }
    }

    @Test
    void skillPagesUseTheSameTranslationKeysInAllThreeLanguages() throws IOException {
        var expected = new TreeSet<String>();
        for (var locale : LANGUAGES) {
            language("skill_intro", locale).keySet().stream()
                    .filter(key -> key.startsWith("skill.intro.role.")).forEach(expected::add);
        }
        var missing = new TreeSet<String>();
        for (var locale : LANGUAGES) {
            var skills = language("skill_intro", locale);
            for (var key : expected) {
                if (!translated(skills, key)) missing.add(locale + " " + key);
            }
        }
        assertTrue(missing.isEmpty(), missing::toString);
    }

    @Test
    void multipleActionsAndCoinRequirementAreShownTogether() throws IOException {
        for (var locale : LANGUAGES) {
            var skills = language("skill_intro", locale);
            String swap = skills.get("skill.intro.role.embalmer").getAsString();
            for (var key : List.of(SELECT, CAST, INVENTORY, "80")) assertTrue(swap.contains(key), locale + key);
            String balance = skills.get("skill.intro.role.silent_killer").getAsString();
            for (var key : List.of(SELECT, CAST, "120")) assertTrue(balance.contains(key), locale + key);
            assertTrue(language("noellesroles", locale).get("skill.noellesroles.silent_killer.failed")
                    .getAsString().contains("5"), locale);
        }
    }

    @Test
    void skillTabAndWheelsDisplayTranslatedSkillNames() throws IOException {
        // These definitions previously showed a raw translation key on the skill tab or wheel.
        var skills = List.of(
                "builder.ability", "builder.toggle_mode", "candle_shade.light", "daywalker.release_moments",
                "dreadlord.form", "dreadlord.dark", "embalmer.masquerade", "embalmer.palette",
                "entity_303.steal", "entity_null.erase", "entity_null.redact", "entity_null.self_erase",
                "error404.dimension", "error404.terminal", "farlands.swap", "him.void_blink", "him.vanish",
                "imitator.ability", "imitator.toggle_slot", "infected.infect", "mortician_bodymaker.ability",
                "mortician_bodymaker.toggle_mode", "paper_doll.arm", "paper_doll.turn", "pelican.eat",
                "pelican.release", "pooler.tide", "pooler.moon", "pooler.aquarium", "pooler.praise",
                "star_gatherer.enhance", "star_gatherer.gravity", "star_gatherer.alms", "trapper.ability",
                "trapper.toggle_mode", "undead_lord.command", "undead_lord.summon", "white_eyes.flash");
        var missing = new TreeSet<String>();
        for (var locale : LANGUAGES) {
            var mod = language("noellesroles", locale);
            for (var skill : skills) {
                if (!translated(mod, "skill.noellesroles." + skill)) missing.add(locale + " " + skill);
            }
        }
        assertTrue(missing.isEmpty(), missing::toString);
    }
}
