/* Copyright 2025-2026 Eugene Petrenko (mcp@jonnyzzz.com); Copyright 2025-2026 JetBrains. Use of this source code is governed by the Apache 2.0 license. */
package com.jonnyzzz.mcpSteroid.devrig

import com.jonnyzzz.mcpSteroid.testHelper.runWithCloseableStack
import com.posthog.server.PostHogConfig
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.parallel.ResourceLock

@ResourceLock("devrig.beacon.disabled")
class DevrigBeaconTest {
    @Test
    @DisplayName("Default and explicit opt-out do not initialize the SDK or write an ID")
    fun disabledDoesNotInitializeSdk(@TempDir tempDir: Path) {
        val previous = System.getProperty("devrig.beacon.disabled")
        try {
            for (setting in listOf(null, "true")) {
                if (setting == null) System.clearProperty("devrig.beacon.disabled")
                else System.setProperty("devrig.beacon.disabled", setting)
                lateinit var beacon: DevrigBeacon
                runWithCloseableStack { lifetime ->
                    beacon = DevrigBeacon(HomePaths(tempDir.resolve("home")), lifetime).apply {
                        posthogConfig = { PostHogConfig.builder("local-test").host("http://127.0.0.1:1") }
                    }
                    beacon.capture("test_event")
                    assertFalse(beacon.isPosthogInitialized)
                }
                assertFalse(beacon.isPosthogInitialized)
                assertFalse(Files.exists(tempDir.resolve("home/.devrig-user-id")))
            }
        } finally {
            if (previous == null) System.clearProperty("devrig.beacon.disabled")
            else System.setProperty("devrig.beacon.disabled", previous)
        }
    }

    @Test
    @DisplayName("Explicit opt-in captures and flushes through the real SDK to loopback")
    fun optInSendsToLoopback(@TempDir tempDir: Path) {
        val previous = System.getProperty("devrig.beacon.disabled")
        val payload = CompletableFuture<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val stream = if (exchange.requestHeaders.getFirst("Content-Encoding") == "gzip") {
                GZIPInputStream(exchange.requestBody)
            } else {
                exchange.requestBody
            }
            val body = stream.bufferedReader().use { it.readText() }
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
            if ("devrig_loopback_test" in body) payload.complete(body)
        }
        server.start()
        try {
            System.setProperty("devrig.beacon.disabled", "false")
            runWithCloseableStack { lifetime ->
                val beacon = DevrigBeacon(HomePaths(tempDir.resolve("home")), lifetime).apply {
                    posthogConfig = { PostHogConfig.builder("local-test").host("http://127.0.0.1:${server.address.port}") }
                }
                beacon.capture("loopback_test", mapOf("test_property" to "test_value"))
                assertTrue(payload.get(10, TimeUnit.SECONDS).contains("test_value"))
            }
        } finally {
            if (previous == null) System.clearProperty("devrig.beacon.disabled")
            else System.setProperty("devrig.beacon.disabled", previous)
            server.stop(0)
        }
    }
}
