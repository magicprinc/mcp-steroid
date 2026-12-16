package com.jonnyzzz.mcpSteroid.gradle

import org.w3c.dom.Element
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

private fun verifyDescriptor(input: InputStream) {
    val factory = DocumentBuilderFactory.newDefaultInstance().apply {
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
        setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
    }
    val root = factory.newDocumentBuilder().parse(input).documentElement
    check(root.tagName == "idea-plugin") { "Expected an IDEA plugin descriptor" }

    fun singleChild(name: String): Element {
        val nodes = root.getElementsByTagName(name)
        check(nodes.length == 1 && nodes.item(0).parentNode == root) { "Expected one direct <$name> in plugin.xml" }
        return nodes.item(0) as Element
    }

    check(singleChild("id").textContent.trim() == "com.jonnyzzz.mcp-steroid") { "Unexpected plugin ID" }
    val version = singleChild("idea-version")
    check(version.getAttribute("since-build") == "263" && version.getAttribute("until-build") == "263.*") {
        "The packaged plugin must support exactly IDE builds 263 through 263.*"
    }
}

fun verifyBundledPluginJars(libraries: Iterable<File>) {
    // The IDE owns SLF4J even if a dependency embeds it in a multi-release JAR.
    val slf4jClass = Regex("""(?:META-INF/versions/\d+/)?org/slf4j/.+\.class""")
    var descriptors = 0
    for (jar in libraries) {
        ZipFile(jar).use { archive ->
            for (entry in archive.entries()) {
                check(!slf4jClass.matches(entry.name)) { "${jar.name} bundles SLF4J classes that must come from the IDE" }
                if (entry.name == "META-INF/plugin.xml") {
                    archive.getInputStream(entry).use(::verifyDescriptor)
                    descriptors++
                }
            }
        }
    }
    check(descriptors == 1) { "Expected one META-INF/plugin.xml across plugin libraries, found $descriptors" }
}
