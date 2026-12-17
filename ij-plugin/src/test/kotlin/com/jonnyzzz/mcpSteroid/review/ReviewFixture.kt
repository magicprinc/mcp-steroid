package com.jonnyzzz.mcpSteroid.review

import java.nio.file.Path
import java.util.concurrent.TimeUnit

internal fun fixtureGit(dir: Path, vararg args: String): String {
    val cmd = listOf("git", "-C", dir.toString(), "-c", "user.name=Review", "-c", "user.email=test@example.invalid",
        "-c", "core.autocrlf=false", "-c", "commit.gpgSign=false", "-c", "core.hooksPath=") + args
    val builder = ProcessBuilder(cmd).redirectErrorStream(true)
    builder.environment().keys.removeIf { it.startsWith("GIT_", ignoreCase = true) }
    val process = builder.start()
    try {
        check(process.waitFor(20, TimeUnit.SECONDS) && process.exitValue() == 0) { "Fixture Git operation failed" }
        return process.inputStream.bufferedReader().use { it.readText().trim() }
    } finally {
        process.destroyForcibly()
    }
}
