# Bundled licenses

This directory aggregates the licensing material of every third-party
component shipped inside the devrig distribution. Files
also exist in each component's own folder; this index is the
operator-facing single point of reference.

## Components

| Component | License location |
|---|---|
| 7-Zip (NSIS-capable Unix builds)     | `seven-zip/License.txt`        |
| MCP Steroid (devrig + IntelliJ plugin) | `mcp-steroid/EULA`       |

## License summaries

* **7-Zip** — LGPL v2.1 or later, with unRAR restriction (we don't
  ship the RAR codec). Upstream: https://www.7-zip.org/license.txt.
* **MCP Steroid** — see `mcp-steroid/EULA`.

## Externally fetched components

The DevRig ZIP does not include a JVM. The install scripts download a
Java 25 JDK for the host platform and check its SHA-256 digest before
unpacking it. The JDK's license files are in the installed JDK directory.

When running directly from the ZIP, use Java 25. The launcher checks
`DEVRIG_JAVA_HOME` first, then `JAVA_HOME`, then `java` on `PATH`.
