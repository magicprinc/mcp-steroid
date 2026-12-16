/* Copyright 2025-2026 Eugene Petrenko (mcp@jonnyzzz.com); Copyright 2025-2026 JetBrains. Use of this source code is governed by the Apache 2.0 license. */
package com.jonnyzzz.mcpSteroid.mcp

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import java.net.InetAddress

/** Validates the actual connection and browser origin before any route is dispatched. */
object HttpAccessGuard {
    private val hostPattern = Regex("^(localhost|127\\.0\\.0\\.1)(?::([0-9]+))?$")
    private val originPattern = Regex("^https?://(localhost|127\\.0\\.0\\.1)(?::([0-9]+))?$")
    private val extraHostPattern = Regex("^[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?$")
    internal val requestHeaders = listOf(
        HttpHeaders.Authorization, HttpHeaders.ContentType, HttpHeaders.Accept, HttpHeaders.LastEventID,
        McpHttpTransport.SESSION_HEADER, McpHttpTransport.SESSION_NOTICE_HEADER, McpHttpTransport.PROTOCOL_VERSION_HEADER,
    )

    private fun validPort(port: String?): Boolean = port == null ||
        (port.length in 1..5 && port.all { it in '0'..'9' } && port.toIntOrNull()?.let { it in 1..65535 } == true)

    private fun matches(value: String, pattern: Regex): Boolean {
        val match = pattern.matchEntire(value) ?: return false
        return validPort(match.groups[2]?.value)
    }

    private fun loopback(address: String): Boolean {
        // Numeric literals only: never resolve a name supplied by a peer or a proxy.
        if (!address.contains(':')) {
            val octets = address.split('.')
            return octets.size == 4 && octets.all { part ->
                part.isNotEmpty() && part.all(Char::isDigit) && part.toIntOrNull()?.let { it in 0..255 } == true
            } && octets.first().toIntOrNull() == 127
        }
        if (!address.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == '.' || it == ':' }) return false
        return runCatching { InetAddress.getByName(address).isLoopbackAddress }.getOrDefault(false)
    }

    fun localConnection(remoteAddress: String, localAddress: String): Boolean =
        loopback(remoteAddress) && loopback(localAddress)

    private fun allowedExtraHost(value: String, extraHosts: Set<String>): Boolean {
        val parts = value.split(':')
        if (parts.size !in 1..2 || !validPort(parts.getOrNull(1))) return false
        return parts[0] in extraHosts && extraHostPattern.matches(parts[0])
    }

    private fun allowedOrigin(value: String): Boolean = matches(value, originPattern)

    fun allowedConnection(host: String, origin: String?, local: Boolean, extraHosts: Set<String>): Boolean =
        (if (local) matches(host, hostPattern) else allowedExtraHost(host, extraHosts)) &&
            (origin == null || (local && allowedOrigin(origin)))

    fun authorizedMcp(local: Boolean, authorization: String?, authorize: (String?) -> Boolean): Boolean =
        local || authorize(authorization)

    fun validPreflight(method: String?, headers: String?): Boolean {
        if (method !in setOf("GET", "POST", "DELETE")) return false
        return headers == null || headers.split(',').all { header ->
            requestHeaders.any { it.equals(header.trim(), ignoreCase = true) }
        }
    }

    /** Installs the guard at the application entry, including non-MCP routes. */
    fun Application.installHttpAccessGuard(extraHosts: Set<String> = emptySet()) {
        intercept(ApplicationCallPipeline.Plugins) {
            val request = call.request
            val hosts = request.headers.getAll(HttpHeaders.Host)
            val origins = request.headers.getAll(HttpHeaders.Origin)
            val local = localConnection(request.local.remoteAddress, request.local.localAddress)
            if (hosts?.size != 1 || (origins != null && origins.size != 1) ||
                !allowedConnection(hosts.single(), origins?.single(), local, extraHosts)) {
                call.respond(HttpStatusCode.Forbidden)
                finish()
            }
        }
    }
}
