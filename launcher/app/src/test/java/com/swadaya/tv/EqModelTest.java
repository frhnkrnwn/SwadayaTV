package com.swadaya.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class EqModelTest {

    @Test
    public void silenceDecaysToRest() {
        EqModel eq = new EqModel();
        eq.fft(new byte[1024]); // all zeros: digital silence
        assertTrue(eq.hasSignal());
        for (int i = 0; i < 60; i++) eq.frame(true);
        float[] levels = eq.frame(true);
        for (float v : levels) assertEquals(EqModel.REST, v, 0.02f);
        assertTrue(eq.settled());
    }

    @Test
    public void loudLowBinRaisesLowBarsOnly() {
        EqModel eq = new EqModel();
        byte[] fft = new byte[1024];
        // Bin 2 (a low frequency): strong real/imaginary parts.
        fft[4] = 120;
        fft[5] = 120;
        eq.fft(fft);
        for (int i = 0; i < 30; i++) eq.frame(true);
        float[] levels = eq.frame(true);
        assertTrue("the bin's bar should dance", levels[1] > 0.5f);
        assertTrue("neighbouring silent bar stays near rest", levels[0] < 0.3f);
        assertTrue("top bar should stay near rest", levels[EqModel.BARS - 1] < 0.3f);
        for (float v : levels) {
            assertTrue(v >= 0f && v <= 1f);
        }
    }

    @Test
    public void shortOrNullFftIsIgnored() {
        EqModel eq = new EqModel();
        eq.fft(null);
        eq.fft(new byte[4]);
        assertFalse(eq.hasSignal());
    }

    @Test
    public void proceduralStaysInRangeAndMoves() {
        EqModel eq = new EqModel();
        eq.procedural(1_000);
        float[] a = eq.frame(true).clone();
        eq.procedural(1_450);
        float[] b = eq.frame(true).clone();
        boolean moved = false;
        for (int i = 0; i < EqModel.BARS; i++) {
            assertTrue(a[i] >= 0f && a[i] <= 1f);
            assertTrue(b[i] >= 0f && b[i] <= 1f);
            if (Math.abs(a[i] - b[i]) > 0.01f) moved = true;
        }
        assertTrue("bars should move between frames", moved);
    }

    @Test
    public void pauseSettlesBarsAtRest() {
        EqModel eq = new EqModel();
        eq.procedural(2_000);
        for (int i = 0; i < 10; i++) eq.frame(true);
        assertFalse(eq.settled());
        for (int i = 0; i < 120; i++) eq.frame(false);
        assertTrue(eq.settled());
        float[] levels = eq.frame(false);
        for (float v : levels) assertEquals(EqModel.REST, v, 0.02f);
    }
}
