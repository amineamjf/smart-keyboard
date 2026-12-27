package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;

import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

public class SwipePlanTest {
    private static Map<String, String> chain(String... k) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < k.length; i++) m.put(k[i], k[i + 1]);
        return m;
    }

    @Test
    public void knownNearIsSwiped() {
        assertEquals(1, SwipePlan.plan(chain("a", "b"), "a", "b"));
        assertEquals(3, SwipePlan.plan(chain("a", "b", "c", "d"), "a", "d"));
        assertEquals(-2, SwipePlan.plan(chain("a", "b", "c"), "c", "a"));
    }

    @Test
    public void unknownOrderIsProbedBeforeSearching() {
        assertEquals(SwipePlan.PROBE, SwipePlan.plan(chain(), "a", "b"));
        assertEquals(SwipePlan.PROBE, SwipePlan.plan(chain("a", "b"), "a", "z"));
    }

    @Test
    public void knownFarIsSearched() {
        assertEquals(0, SwipePlan.plan(chain("a", "b", "c", "d", "e"), "a", "z"));
        assertEquals(0, SwipePlan.plan(chain("a", "b"), "a", "a"));
    }
}
