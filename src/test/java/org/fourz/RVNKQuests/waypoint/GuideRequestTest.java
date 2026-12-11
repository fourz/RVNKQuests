package org.fourz.RVNKQuests.waypoint;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Guide requests and titles (#2591)")
class GuideRequestTest {

    private static GuideRequest parse(String line) {
        return GuideRequest.parse(line.split(" "));
    }

    @Test
    void setWithStepIssueAndALabel() {
        GuideRequest r = parse("wizardofire,Shad0melt set qa journey 10 65 -20 2/5 #2591 The lantern hall");
        assertFalse(r.isError(), r.error());
        assertEquals(List.of("wizardofire", "Shad0melt"), r.players());
        Guide g = r.guide();
        assertEquals(GuideMode.QA, g.mode());
        assertEquals("journey", g.world());
        assertEquals(-20, g.z());
        assertEquals(2, g.step());
        assertEquals(5, g.steps());
        assertEquals("2591", g.issue());
        assertEquals("The lantern hall", g.label());
        assertEquals(Guide.Status.GO, g.status());
    }

    @Test
    void stepAndIssueAreOptional() {
        Guide g = parse("wizardofire set tour world 0 64 0 The old gate").guide();
        assertEquals(0, g.step());
        assertNull(g.issue());
        assertEquals("The old gate", g.label());
    }

    @Test
    void errors() {
        assertTrue(parse("wizardofire set qa world 0 64").isError(), "no z, no label");
        assertTrue(parse("wizardofire set raid world 0 64 0 x").isError(), "unknown mode");
        assertTrue(parse("wizardofire set qa world 0 north 0 x").isError(), "not a number");
        assertTrue(parse("wizardofire set qa world 0 64 0 6/5 x").isError(), "step past the end");
        assertTrue(parse("wizardofire set qa world 0 64 0 2/5").isError(), "no label");
        assertTrue(parse("wizardofire jump").isError());
        assertEquals(GuideRequest.Action.PASS, parse("wizardofire pass").action());
        assertEquals(GuideRequest.Action.CLEAR, parse("wizardofire clear").action());
        assertEquals(GuideRequest.Action.SHOW, parse("wizardofire").action());
    }

    @Test
    void restBody() {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("players", List.of("wizardofire"), "action", "set",
            "mode", "event", "world", "world", "x", 1.0, "y", 64.0, "z", 2.0));
        body.putAll(Map.of("step", 1.0, "steps", 2.0, "issue", "#2591", "label", "Hall"));
        GuideRequest r = GuideRequest.fromMap(body);
        assertFalse(r.isError(), r.error());
        assertEquals(GuideMode.EVENT, r.guide().mode());
        assertEquals(1, r.guide().step());
        assertEquals("2591", r.guide().issue());
        assertTrue(GuideRequest.fromMap(Map.of("action", "set")).isError(), "no players");
        assertTrue(GuideRequest.fromMap(Map.of("players", "a", "action", "set", "mode", "qa", "world", "w",
            "x", 1, "y", 2, "z", 3, "issue", "abc", "label", "L")).isError(), "issue not a number");
        assertEquals(GuideRequest.Action.CLEAR, GuideRequest.fromMap(Map.of("players", "a,b", "action", "clear")).action());
    }

    @Test
    void titles() {
        Guide g = parse("a set qa w 0 64 0 2/5 #2591 Hall").guide();
        assertEquals("§f2/5 §eHall §8#2591 §7- §f12m §e↑ §b▲6", g.title(12, "↑", "▲6"));
        assertEquals("§f2/5 §eHall §8#2591 §a✔ §7- in §fJourney", g.with(Guide.Status.PASSED).crossWorldTitle("Journey"));
        assertEquals("§eHall §7- §f3m §e↑", parse("a set qa w 0 64 0 Hall").guide().title(3, "↑", ""));
    }
}
