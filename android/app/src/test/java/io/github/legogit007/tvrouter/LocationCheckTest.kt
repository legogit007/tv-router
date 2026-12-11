package io.github.legogit007.tvrouter

import io.github.legogit007.tvrouter.LocationCheck.Row
import io.github.legogit007.tvrouter.LocationCheck.Seen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationCheckTest {
    @Test
    fun namesBecomeCodes() {
        assertEquals("SG", LocationCheck.codeFor("Singapore"))
        assertEquals("IN", LocationCheck.codeFor(" india "))
        assertEquals("US", LocationCheck.codeFor("United States"))
        assertNull(LocationCheck.codeFor("Atlantis"))
    }

    @Test
    fun elsewhereAndFlags() {
        // The JioHotstar case: an IN exit Cloudflare places in Singapore.
        val r = Row(
            "IN",
            "146.70.142.134",
            listOf(
                Seen("Cloudflare", "SG"),
                Seen("country.is (MaxMind)", "IN"),
                Seen("ipapi.is", null, error = "daily limit"),
                Seen("proxycheck.io", "IN", vpn = true, hosting = true, operator = "Example VPN")
            )
        )
        assertEquals(listOf("Cloudflare"), r.elsewhere.map { it.source })
        assertTrue(r.flagged)
        // UK configs match services' GB.
        val uk = Row("UK", "198.51.100.1", listOf(Seen("Cloudflare", "GB")))
        assertTrue(uk.elsewhere.isEmpty())
        assertFalse(uk.flagged)
    }
}
