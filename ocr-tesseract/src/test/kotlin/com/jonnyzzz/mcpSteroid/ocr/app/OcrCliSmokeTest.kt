/* Copyright 2025-2026 Eugene Petrenko (mcp@jonnyzzz.com); Copyright 2025-2026 JetBrains. Use of this source code is governed by the Apache 2.0 license. */
package com.jonnyzzz.mcpSteroid.ocr.app

import com.jonnyzzz.mcpSteroid.ocr.OcrRect
import com.jonnyzzz.mcpSteroid.ocr.OcrResult
import com.jonnyzzz.mcpSteroid.ocr.OcrTextBlock
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Exercises the installed OCR distribution through the launch path used by the IDE. */
class OcrCliSmokeTest {
    @TempDir
    lateinit var tempDir: Path

    private val installDir: Path = Paths.get(
        requireNotNull(System.getProperty("ocr.test.install.dir")) {
            "System property 'ocr.test.install.dir' not set — run via Gradle (:ocr-tesseract:test)"
        }
    )

    @Test
    @DisplayName("OCR JSON preserves Unicode when the console charset is not UTF-8")
    fun unicodeOutput() {
        val result = OcrResult(listOf(OcrTextBlock("Ошибка в файле 🧪", OcrRect(1, 2, 30, 40))))
        val bytes = ByteArrayOutputStream()
        PrintStream(bytes, true, Charsets.US_ASCII).use { writeOcrResult(result, it) }

        assertEquals(result, json.decodeFromString(OcrResult.serializer(), bytes.toString(Charsets.UTF_8)))
    }

    @Test
    @DisplayName("The CLI recognizes HELLO OCR in a single line")
    fun `extract text from hello-ocr image`() {
        val result = runOcr("hello-ocr.png")
        assertContainsTokens(result, "HELLO", "OCR")
    }

    @Test
    @DisplayName("The CLI reads both lines of the multiline fixture")
    fun `extract text from multi-line image`() {
        val result = runOcr("multi-line.png")
        assertContainsTokens(result, "FIRST", "LINE", "SECOND")
    }

    @Test
    @DisplayName("The CLI preserves the digits and label in the numeric fixture")
    fun `extract text from numbers image`() {
        val result = runOcr("numbers.png")
        assertContainsTokens(result, "12345", "TEST")
    }

    @Test
    @DisplayName("The CLI reads the image and language from an argument file")
    fun `argfile expansion works`() {
        val imagePath = loadImagePath("hello-ocr.png")
        val argFile = tempDir.resolve("ocr.args")
        Files.writeString(argFile, "--image\n$imagePath\n--lang\neng\n--level\ntext_line")

        val output = runLauncher("@${argFile.toAbsolutePath()}")
        val result = json.decodeFromString(OcrResult.serializer(), output)
        assertContainsTokens(result, "HELLO", "OCR")
    }

    private fun runOcr(imageName: String): OcrResult {
        val imagePath = loadImagePath(imageName)
        val output = runLauncher("--image", imagePath, "--lang", "eng", "--level", "text_line")
        return json.decodeFromString(OcrResult.serializer(), output)
    }

    private fun runLauncher(vararg args: String): String {
        val isWindows = System.getProperty("os.name").lowercase().contains("windows")
        val command = if (isWindows) {
            // Match OcrProcessClient on Windows, including its short wildcard classpath.
            mutableListOf(
                Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(),
                "-cp", "${installDir.resolve("lib")}${File.separator}*",
                "com.jonnyzzz.mcpSteroid.ocr.app.OcrCliKt",
            )
        } else {
            // Ensure the launcher is executable
            val launcherFile = installDir.resolve("bin/ocr-tesseract")
            if (!Files.isExecutable(launcherFile)) {
                launcherFile.toFile().setExecutable(true)
            }
            mutableListOf(launcherFile.toString())
        }
        command.addAll(args)

        val stdout = tempDir.resolve("stdout.json")
        val stderr = tempDir.resolve("stderr.txt")
        val pb = ProcessBuilder(command)
            .directory(installDir.toFile())
            .redirectOutput(stdout.toFile())
            .redirectError(stderr.toFile())
        pb.environment()["JAVA_HOME"] = System.getProperty("java.home")

        val process = pb.start()
        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            error("OCR process timed out after 120s")
        }
        assertEquals(0, process.exitValue()) {
            "OCR process failed with exit code ${process.exitValue()}.\nstderr: ${Files.readString(stderr)}"
        }
        return Files.readString(stdout).trim()
    }

    private fun loadImagePath(name: String): String {
        val url = requireNotNull(javaClass.getResource("/ocr/$name")) { "Test image not found: /ocr/$name" }
        return Paths.get(url.toURI()).toAbsolutePath().toString()
    }

    private fun assertContainsTokens(result: OcrResult, vararg tokens: String) {
        val text = result.blocks.joinToString(" ") { it.text }
        val normalized = normalize(text)
        for (token in tokens) {
            assertTrue(normalized.contains(token)) {
                "Expected OCR output to contain '$token' in: $normalized"
            }
        }
    }

    private fun normalize(text: String): String {
        val builder = StringBuilder()
        for (ch in text.uppercase(Locale.ROOT)) {
            if (ch.isLetterOrDigit()) {
                builder.append(ch)
            } else {
                builder.append(' ')
            }
        }
        return builder.toString().replace("  ", " ").trim()
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
    }
}
