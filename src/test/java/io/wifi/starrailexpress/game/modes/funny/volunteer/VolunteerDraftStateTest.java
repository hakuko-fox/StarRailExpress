package io.wifi.starrailexpress.game.modes.funny.volunteer;

import io.wifi.starrailexpress.api.NormalRole;
import io.wifi.starrailexpress.api.SRERole;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VolunteerDraftStateTest {
    @Test
    void timeoutOnlyFillsHandsOfOnlineParticipantsWhoHaveNotSubmitted() {
        UUID reserved = UUID.randomUUID();
        UUID spectator = UUID.randomUUID();
        UUID manual = UUID.randomUUID();
        UUID offline = UUID.randomUUID();
        UUID timedOut = UUID.randomUUID();
        SRERole role = new NormalRole(ResourceLocation.fromNamespaceAndPath("test", "civilian"), 0xffffff,
                true, false, SRERole.MoodType.REAL, 200, false);

        var automatic = VolunteerDraftState.missingPreferences(
                List.of(reserved, spectator, manual, timedOut),
                Map.of(manual, List.of(role), offline, List.of(role), timedOut, List.of(role, role)),
                Set.of(manual), new Random(42));

        assertEquals(Set.of(timedOut), automatic.keySet());
        assertEquals(List.of(0, 1), automatic.get(timedOut).stream().sorted().toList());
    }
}
