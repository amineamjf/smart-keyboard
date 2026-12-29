package com.smartkeyboard.releve;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Paths;

import org.junit.Test;

/** Compteur suivant = glissade de droite a gauche, toujours. */
public class SwipeDirectionTest {
    @Test
    public void nextIsRightToLeft() {
        assertFalse(SwipePlan.leftToRight(true));
        assertTrue(SwipePlan.leftToRight(false));
    }

    @Test
    public void theServiceNeverInvertsTheDirection() throws Exception {
        String src = new String(Files.readAllBytes(
                Paths.get("src/main/java/com/smartkeyboard/releve/ScanService.java")), "UTF-8");
        assertFalse(src.contains("flipSwipeDir"));
        assertFalse(src.contains("swipeSign"));
    }
}
