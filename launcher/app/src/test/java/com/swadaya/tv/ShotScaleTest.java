package com.swadaya.tv;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

/** The live view's downscale: fit to the asked width, keep the aspect, never upscale. */
public class ShotScaleTest {
    @Test
    public void aFullHdShotHalvesCleanly() {
        assertArrayEquals(new int[] {960, 540}, ShotScale.fit(1920, 1080, 960));
    }

    @Test
    public void a720pShotScalesTo960() {
        assertArrayEquals(new int[] {960, 540}, ShotScale.fit(1280, 720, 960));
    }

    @Test
    public void theHeightRoundsToTheNearestPixel() {
        // 768 * 960 / 1366 = 539.68… → 540, not a truncated 539.
        assertArrayEquals(new int[] {960, 540}, ShotScale.fit(1366, 768, 960));
    }

    @Test
    public void aPortraitShotKeepsItsAspectToo() {
        assertArrayEquals(new int[] {540, 960}, ShotScale.fit(1080, 1920, 540));
    }

    @Test
    public void aWiderTargetNeverUpscales() {
        assertArrayEquals(new int[] {800, 450}, ShotScale.fit(800, 450, 960));
        assertArrayEquals(new int[] {800, 450}, ShotScale.fit(800, 450, 800));
    }

    @Test
    public void noTargetKeepsTheSourceSize() {
        assertArrayEquals(new int[] {1920, 1080}, ShotScale.fit(1920, 1080, 0));
        assertArrayEquals(new int[] {1920, 1080}, ShotScale.fit(1920, 1080, -5));
    }

    @Test
    public void aDegenerateSourceComesBackUnchanged() {
        assertArrayEquals(new int[] {0, 0}, ShotScale.fit(0, 0, 960));
        assertArrayEquals(new int[] {1920, 0}, ShotScale.fit(1920, 0, 960));
    }

    @Test
    public void theHeightNeverDropsToZero() {
        // 10 * 100 / 10000 = 0.1 → rounds to 0, clamped to a 1px sliver.
        assertArrayEquals(new int[] {100, 1}, ShotScale.fit(10000, 10, 100));
    }
}
