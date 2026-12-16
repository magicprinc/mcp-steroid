/* Copyright 2025-2026 Eugene Petrenko (mcp@jonnyzzz.com); Copyright 2025-2026 JetBrains. Use of this source code is governed by the Apache 2.0 license. */
package com.jonnyzzz.mcpSteroid.mcp

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class HttpAccessGuardTest {
    @Test
    @DisplayName("Both actual addresses must be loopback for anonymous local access")
    fun loopbackRequiresBothEndpoints() {
        assertTrue(HttpAccessGuard.localConnection("127.0.0.1", "127.0.0.1"))
        assertTrue(HttpAccessGuard.localConnection("0:0:0:0:0:0:0:1", "::1"))
        assertFalse(HttpAccessGuard.localConnection("192.0.2.1", "127.0.0.1"))
        assertFalse(HttpAccessGuard.localConnection("127.0.0.1", "192.0.2.1"))
        assertFalse(HttpAccessGuard.localConnection("localhost", "127.0.0.1"))
        assertFalse(HttpAccessGuard.localConnection("dead.beef", "127.0.0.1"))
    }

    @Test
    @DisplayName("Only exact local Host and canonical local Origin are accepted")
    fun localHostAndOrigin() {
        val allowed = setOf("host.docker.internal")
        assertTrue(HttpAccessGuard.allowedConnection("localhost:1234", "http://127.0.0.1:3000", true, allowed))
        for (host in listOf("evil.example", "localhost.evil", "localhost:0", "localhost:65536", "localhost:abc", "localhost,localhost", "host.docker.internal")) {
            assertFalse(HttpAccessGuard.allowedConnection(host, null, true, allowed), host)
        }
        for (origin in listOf("null", "http://evil.example", "http://localhost.evil", "http://localhost:0", "http://localhost:65536", "http://localhost/", "http://user@localhost", "http://localhost,http://localhost")) {
            assertFalse(HttpAccessGuard.allowedConnection("localhost", origin, true, allowed), origin)
        }
    }

    @Test
    @DisplayName("Nonlocal access requires an explicitly allowed Host and valid bearer")
    fun nonlocalRequiresHostAndBearer() {
        val host = "host.docker.internal:1234"
        assertFalse(HttpAccessGuard.allowedConnection(host, null, false, emptySet()))
        assertTrue(HttpAccessGuard.allowedConnection(host, null, false, setOf("host.docker.internal")))
        assertFalse(HttpAccessGuard.allowedConnection(host, "http://localhost:3000", false, setOf("host.docker.internal")))
        assertFalse(HttpAccessGuard.allowedConnection("localhost", null, false, emptySet()))
        val check: (String?) -> Boolean = { it == "Bearer synthetic-test" }
        assertFalse(HttpAccessGuard.authorizedMcp(false, null, check))
        assertFalse(HttpAccessGuard.authorizedMcp(false, "Bearer wrong", check))
        assertTrue(HttpAccessGuard.authorizedMcp(false, "Bearer synthetic-test", check))
        assertTrue(HttpAccessGuard.authorizedMcp(true, null, check))
    }

    @Test
    @DisplayName("Preflight only accepts supported methods and request headers")
    fun preflightValidation() {
        assertTrue(HttpAccessGuard.validPreflight("POST", "Authorization, Content-Type, MCP-Protocol-Version"))
        assertFalse(HttpAccessGuard.validPreflight("PATCH", "Authorization"))
        assertFalse(HttpAccessGuard.validPreflight("POST", "Authorization, X-Unapproved"))
        assertFalse(HttpAccessGuard.validPreflight("POST", "Authorization,"))
    }
}
