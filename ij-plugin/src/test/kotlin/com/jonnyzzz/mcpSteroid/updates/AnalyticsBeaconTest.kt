/* Copyright 2025-2026 Eugene Petrenko (mcp@jonnyzzz.com); Copyright 2025-2026 JetBrains. Use of this source code is governed by the Apache 2.0 license. */
package com.jonnyzzz.mcpSteroid.updates

import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.registry.Registry
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.posthog.server.PostHogConfig
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.net.InetSocketAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

class AnalyticsBeaconTest : BasePlatformTestCase() {
    fun testDefaultAndOptOutDoNotInitializeSdkEvenOnFlush() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val beacon = AnalyticsBeacon(scope)
        beacon.posthogConfig = { PostHogConfig.builder("local-test").host("http://127.0.0.1:1") }
        try {
            assertFalse(Registry.`is`("mcp.steroid.analytics.enabled", false))
            beacon.sendEventInternal("test_event", emptyMap())
            beacon.flush()
            assertFalse(beacon.isPosthogInitialized)
            Registry.get("mcp.steroid.analytics.enabled").setValue(false, testRootDisposable)
            beacon.sendEventInternal("test_event", emptyMap())
            beacon.flush()
            assertFalse(beacon.isPosthogInitialized)
        } finally {
            Disposer.dispose(beacon)
            scope.cancel()
        }
        assertFalse(beacon.isPosthogInitialized)
    }

    fun testOptInCapturesAndFlushesThroughRealSdkToLoopback() {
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
            if ("ide_loopback_test" in body) payload.complete(body)
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val beacon = AnalyticsBeacon(scope)
        beacon.posthogConfig = { PostHogConfig.builder("local-test").host("http://127.0.0.1:${server.address.port}") }
        try {
            Registry.get("mcp.steroid.analytics.enabled").setValue(true, testRootDisposable)
            // A single event stays below the SDK's automatic batch threshold, so delivery requires flush.
            beacon.sendEventInternal("loopback_test", mapOf("test_property" to "test_value"))
            beacon.flush()
            assertTrue(payload.get(10, TimeUnit.SECONDS).contains("test_value"))
            repeat(30) { beacon.sendEventInternal("test_event_$it", mapOf("key" to "value")) }
            beacon.flush()
        } finally {
            Disposer.dispose(beacon)
            scope.cancel()
            server.stop(0)
        }
    }
}
