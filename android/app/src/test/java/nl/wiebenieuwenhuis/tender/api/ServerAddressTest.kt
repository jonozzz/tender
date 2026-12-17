package nl.wiebenieuwenhuis.tender.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerAddressTest {
    /** Half-typed or odd hosts that pass the parser but that OkHttp refuses must not crash the connect screen. */
    @Test fun hostsOkHttpRefusesGiveNoCandidates() {
        for (raw in listOf("192.168..1", "nvr..local", "[1::2::3]", "a".repeat(64) + ".local")) {
            assertTrue(raw, ServerAddress.candidates(raw).isEmpty())
        }
    }

    @Test fun ordinaryAddressesStillWork() {
        assertEquals("http://192.168.1.20:8971/", ServerAddress.candidates("192.168.1.20").first().toString())
        assertEquals("https://nvr.example.com/", ServerAddress.candidates("nvr.example.com").first().toString())
        assertEquals("http://[fd00::1]:5000/", ServerAddress.candidates("[fd00::1]:5000").first().toString())
    }
}
