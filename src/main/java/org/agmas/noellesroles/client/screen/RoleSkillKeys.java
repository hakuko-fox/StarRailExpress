package org.agmas.noellesroles.client.screen;

import io.wifi.starrailexpress.api.RoleSkill;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.agmas.noellesroles.client.NoellesrolesClient;

import java.util.List;

/** Key names are captured when the player opens the screen, after options have loaded. */
record RoleSkillKeys(Component ability, Component next, Component sneak) {
    static RoleSkillKeys current() {
        return new RoleSkillKeys(NoellesrolesClient.abilityBind.getTranslatedKeyMessage(),
                NoellesrolesClient.nextAbilityBind.getTranslatedKeyMessage(),
                Minecraft.getInstance().options.keyShift.getTranslatedKeyMessage());
    }

    static boolean castable(RoleSkill.Definition skill) {
        // Lin Family uses this entry only to track the cooldown of a successful purchase.
        return !skill.id().toString().equals("starrailexpress:lin_family_machine");
    }

    private static boolean scholar(RoleSkill.Definition skill) {
        // ClientAbilityHandler redirects both keys to MushroomScholarSkillC2SPacket.
        return switch (skill.id().toString()) {
            case "starrailexpress:mushroom_scholar_cultivate", "starrailexpress:mushroom_scholar_essence" -> true;
            default -> false;
        };
    }

    private Component sneaking(Component key) {
        return sneak.copy().append(" + ").append(key);
    }

    private static MutableComponent label(String action, Component binding) {
        return Component.translatable(action).append(" [").append(binding).append("]");
    }

    Component trigger(RoleSkill.Definition skill, List<RoleSkill.Definition> group) {
        if (!castable(skill))
            return Component.translatable("screen.roleintroduce.skill.machine_purchase");

        // The switch packet sets its own shifted flag. It does not require the sneak key.
        if (skill.modeSwitch()) {
            var switchHint = label("screen.roleintroduce.skill.mode_switch", next);
            if (skill.id().toString().equals("starrailexpress:voice_changer_switch"))
                switchHint.append(" · ").append(label("screen.roleintroduce.skill.voice_level", sneaking(next)));
            return switchHint;
        }

        // BiohazardRoles registers every possible identity for the guide. After awakening
        // only the retained identity and the separate sneaking action can be available.
        boolean retainedIdentity = skill.id().toString().startsWith("noellesroles:bio_ghost_hunter_identity_");
        boolean select = scholar(skill) || (!skill.shifted() && !retainedIdentity
                && group.stream().filter(d -> !d.shifted() && !d.modeSwitch()).limit(2).count() > 1);
        Component key = skill.shifted() && !select ? sneaking(ability) : ability;
        var use = label(skill.continuous() ? "screen.roleintroduce.skill.hold"
                : "screen.roleintroduce.skill.press", key);
        return select ? label("screen.roleintroduce.skill.select_if_needed", next).append(" → ").append(use) : use;
    }

    Component wheelShortcut(RoleSkill.Definition skill) {
        if (skill.modeSwitch())
            return next;
        return skill.shifted() && !scholar(skill) && castable(skill) ? sneaking(ability) : Component.empty();
    }
}
