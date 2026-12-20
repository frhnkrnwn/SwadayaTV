package com.swadaya.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * The crest URL check behind the remote's /api/crest: only the football data providers'
 * own logo hosts may be fetched through the TV, so the route can't become an open proxy.
 */
public class CrestsTest {
    @Test
    public void acceptsEveryHostTheDataUses() {
        assertTrue(Crests.urlLogoSah("https://a.espncdn.com/i/teamlogos/soccer/500/359.png"));
        assertTrue(Crests.urlLogoSah("https://crests.football-data.org/65.png"));
        assertTrue(Crests.urlLogoSah("https://r2.thesportsdb.com/images/media/team/badge/abc.png"));
        assertTrue(Crests.urlLogoSah("https://images.fotmob.com/image_resources/logo/teamlogo/165191.png"));
        assertTrue(Crests.urlLogoSah("https://assets.ileague.id/uploads/images/logo/95/h/50/12.png"));
    }

    @Test
    public void acceptsAnUppercaseHost() {
        assertTrue(Crests.urlLogoSah("https://A.ESPNCDN.COM/i/teamlogos/soccer/500/359.png"));
    }

    @Test
    public void rejectsPlainHttp() {
        assertFalse(Crests.urlLogoSah("http://a.espncdn.com/i/teamlogos/soccer/500/359.png"));
    }

    @Test
    public void rejectsHostsThatOnlyLookAlike() {
        assertFalse(Crests.urlLogoSah("https://a.espncdn.com.evil.com/359.png"));
        assertFalse(Crests.urlLogoSah("https://evil-a.espncdn.com/359.png"));
        assertFalse(Crests.urlLogoSah("https://espncdn.com/359.png"));
        // The userinfo trick: the real host here is evil.com, not a.espncdn.com.
        assertFalse(Crests.urlLogoSah("https://a.espncdn.com@evil.com/359.png"));
    }

    @Test
    public void rejectsOtherHostsAndGarbage() {
        assertFalse(Crests.urlLogoSah("https://example.com/logo.png"));
        assertFalse(Crests.urlLogoSah("https://"));
        assertFalse(Crests.urlLogoSah("bukan url"));
        assertFalse(Crests.urlLogoSah(""));
        assertFalse(Crests.urlLogoSah(null));
    }

    @Test
    public void warnaHandlesMinValueHashCodeSafely() {
        // "polygenelubricants".hashCode() == Integer.MIN_VALUE in Java.
        assertEquals(Integer.MIN_VALUE, "polygenelubricants".hashCode());
        int c = Crests.warna("polygenelubricants");
        assertTrue(c != 0);
        assertTrue(Crests.warna(null) != 0);
    }
}
