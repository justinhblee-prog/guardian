package com.guardian.adblock

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DnsTcpSocketProtectionOrderTest {
    private fun vpnServiceSource(): String {
        val candidates = listOf(
            File("src/main/java/com/guardian/adblock/GuardianVpnService.kt"),
            File("android/app/src/main/java/com/guardian/adblock/GuardianVpnService.kt")
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("GuardianVpnService.kt source was not found from the Gradle test working directory")
    }

    private fun tcpForwarder(source: String): String {
        val start = source.indexOf("private fun forwardDnsTcp(")
        require(start >= 0) { "forwardDnsTcp implementation was not found" }
        val end = source.indexOf("\n    private fun ", start + 1)
        require(end > start) { "forwardDnsTcp function boundary was not found" }
        return source.substring(start, end)
    }

    @Test
    fun tcpSocketIsBoundAndProtectedBeforeConnectingToUpstream() {
        val body = tcpForwarder(vpnServiceSource())
        val bind = body.indexOf("socket.bind(InetSocketAddress(0))")
        val protect = body.indexOf("if (!protect(socket))")
        val connect = body.indexOf("socket.connect(InetSocketAddress(upstreamAddress, 53), 3500)")

        assertTrue("TCP socket must bind an ephemeral local port before protect()", bind >= 0)
        assertTrue("TCP socket must be protected before outbound connect()", protect > bind)
        assertTrue("TCP socket must connect only after protect() succeeds", connect > protect)
    }

    @Test
    fun tcpProtectionFailureRetainsDiagnosticStateLogging() {
        val body = tcpForwarder(vpnServiceSource())
        assertTrue(
            "TCP protection rejection should log VPN and socket descriptor state",
            body.contains("vpnPrepared=") &&
                body.contains("bound=\${socket.isBound}") &&
                body.contains("localPort=\${socket.localPort}")
        )
    }
}
