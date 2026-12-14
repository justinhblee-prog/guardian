package com.guardian.adblock

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DnsUpstreamSpinnerOutlineTest {
    private fun mainActivitySource(): String {
        val candidates = listOf(
            File("src/main/java/com/guardian/adblock/MainActivity.kt"),
            File("android/app/src/main/java/com/guardian/adblock/MainActivity.kt")
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("MainActivity.kt source was not found from the Gradle test working directory")
    }

    @Test
    fun resolverSelectorDoesNotDrawAnInnerOutline() {
        val source = mainActivitySource()
        assertTrue(
            "DNS resolver selector must rely on its outer Spinner outline",
            Regex("""darkSpinnerAdapter\\(dnsOptions\\.map \\{ it\\.first \\}, selectedItemOutline = false\\)""")
                .containsMatchIn(source)
        )
    }

    @Test
    fun transportSelectorDoesNotDrawAnInnerOutline() {
        val source = mainActivitySource()
        assertTrue(
            "DNS transport selector must rely on its outer Spinner outline",
            Regex("""darkSpinnerAdapter\\(transportOptions\\.map \\{ it\\.first \\}, selectedItemOutline = false\\)""")
                .containsMatchIn(source)
        )
    }
}
