package com.swadaya.tv;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Mode Enteng's one-time offer: small RAM only, never twice, never when already on. */
public class LightModeTest {
    private static final long GB = 1024L * 1024 * 1024;

    @Test
    public void offeredOnceOnSmallRam() {
        assertTrue(LauncherSettings.lightOfferDue(GB, false, false));        // Mi Stick 1 GB
        assertTrue(LauncherSettings.lightOfferDue(3 * GB / 2, false, false)); // exactly 1.5 GB
        assertFalse(LauncherSettings.lightOfferDue(2 * GB, false, false));    // roomy TV: no offer
        assertFalse(LauncherSettings.lightOfferDue(4 * GB, false, false));
    }

    @Test
    public void neverOfferedTwiceOrWhenAlreadyOn() {
        assertFalse(LauncherSettings.lightOfferDue(GB, false, true));  // declined before: final
        assertFalse(LauncherSettings.lightOfferDue(GB, true, false));  // already enteng
        assertFalse(LauncherSettings.lightOfferDue(0, false, false));  // unknown RAM: don't guess
    }
}
