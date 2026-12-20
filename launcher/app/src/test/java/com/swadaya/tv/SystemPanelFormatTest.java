package com.swadaya.tv;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Unit tests for SystemPanel's compact Indonesian formatting helpers (no value truncation). */
public class SystemPanelFormatTest {

    @Test
    public void uptimeStaysCompactAcrossMinutesHoursAndDays() {
        assertEquals("0 mnt", SystemPanel.formatUptime(-5));
        assertEquals("0 mnt", SystemPanel.formatUptime(0));
        assertEquals("1 mnt", SystemPanel.formatUptime(1));
        assertEquals("14 mnt", SystemPanel.formatUptime(14));
        assertEquals("59 mnt", SystemPanel.formatUptime(59));
        assertEquals("1 jam", SystemPanel.formatUptime(60));
        assertEquals("1j 41m", SystemPanel.formatUptime(101));
        assertEquals("4j 12m", SystemPanel.formatUptime(252));
        assertEquals("23j 59m", SystemPanel.formatUptime(23 * 60 + 59));
        assertEquals("1 hari", SystemPanel.formatUptime(1440));
        assertEquals("2h 14j", SystemPanel.formatUptime(2 * 1440 + 14 * 60 + 35));
        // Every formatted uptime fits comfortably within the 4-column cell budget (<= 8 chars).
        for (long m : new long[] {0, 1, 14, 59, 60, 101, 252, 1439, 1440, 3755, 14_460}) {
            String s = SystemPanel.formatUptime(m);
            assertTrue(s + " too long", s.length() <= 8);
        }
    }

    @Test
    public void adbPortMovesToCaptionKeepingValueUnclipped() {
        assertEquals("DEBUG USB", SystemPanel.adbLabel(null));
        assertEquals("DEBUG USB", SystemPanel.adbLabel(""));
        assertEquals("DEBUG USB", SystemPanel.adbLabel("  "));
        assertEquals("DEBUG · :5555", SystemPanel.adbLabel("5555"));
    }

    @Test
    public void cpuFormattingAvoidsBogusZeroGhzOnVirtualizedKernels() {
        assertEquals("4×2.0GHz", SystemPanel.cpuHeader(4, 2_000_000));
        assertEquals("4×1.5GHz", SystemPanel.cpuHeader(4, 1_500_000));
        assertEquals("2 inti", SystemPanel.cpuHeader(2, 0));
        assertEquals("2 inti", SystemPanel.cpuHeader(2, 2_400)); // bogus <0.1 GHz kHz value

        assertArrayEquals(new String[] {"1.91 GHz", "CPU · 4 INTI"},
                SystemPanel.formatCpuCell(1.91, 4, 4));
        assertArrayEquals(new String[] {"2 Inti", "PROSESOR"},
                SystemPanel.formatCpuCell(0.0, 2, 2));
        assertArrayEquals(new String[] {"4 Inti", "PROSESOR"},
                SystemPanel.formatCpuCell(0.0, 0, 4));
    }
}
