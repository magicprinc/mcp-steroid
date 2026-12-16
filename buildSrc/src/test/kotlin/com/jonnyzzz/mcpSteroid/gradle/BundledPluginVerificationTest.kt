package com.jonnyzzz.mcpSteroid.gradle

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertFailsWith

class BundledPluginVerificationTest {
    private val id = "<id>com.jonnyzzz.mcp-steroid</id>"
    private val version = """<idea-version since-build="263" until-build="263.*"/>"""
    private val descriptor = "<idea-plugin>$id$version</idea-plugin>"

    @Test
    fun `one descriptor with the private range and ordinary libraries passes`() {
        withLibraries(null, descriptor) { verifyBundledPluginJars(it) }
    }

    @Test
    fun `missing or duplicate descriptor across libraries fails`() {
        withLibraries(null) { assertFailsWith<IllegalStateException> { verifyBundledPluginJars(it) } }
        withLibraries(descriptor, descriptor) { assertFailsWith<IllegalStateException> { verifyBundledPluginJars(it) } }
    }

    @Test
    fun `wrong identity and absent duplicate or changed bounds fail`() {
        val invalid = listOf(
            descriptor.replace(id, "<id>another.plugin</id>"),
            descriptor.replace(id, id + id),
            descriptor.replace(version, ""),
            descriptor.replace(version, version + version),
            descriptor.replace("since-build=\"263\"", ""),
            descriptor.replace("until-build=\"263.*\"", ""),
            descriptor.replace("since-build=\"263\"", "since-build=\"262\""),
            descriptor.replace("263.*", "263.8311"),
            descriptor.replace("263.*", "264.*"),
        )
        for (xml in invalid) {
            withLibraries(xml) { assertFailsWith<IllegalStateException>(xml) { verifyBundledPluginJars(it) } }
        }
    }

    @Test
    fun `embedded logging API remains rejected in a multi-release library`() {
        withLibraries(descriptor, entry = "META-INF/versions/21/org/slf4j/Logger.class") {
            assertFailsWith<IllegalStateException> { verifyBundledPluginJars(it) }
        }
    }

    private fun withLibraries(
        vararg descriptors: String?,
        entry: String = "example/Library.class",
        check: (List<File>) -> Unit,
    ) {
        val dir = createTempDirectory("plugin-libs").toFile()
        try {
            val jars = descriptors.mapIndexed { i, xml ->
                val jar = dir.resolve("$i.jar")
                ZipOutputStream(jar.outputStream()).use { out ->
                    out.putNextEntry(ZipEntry(entry))
                    if (xml != null) {
                        out.putNextEntry(ZipEntry("META-INF/plugin.xml"))
                        out.write(xml.toByteArray())
                    }
                }
                jar
            }
            check(jars)
        } finally {
            dir.deleteRecursively()
        }
    }
}
