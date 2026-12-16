import org.gradle.api.attributes.Usage
import org.gradle.api.tasks.bundling.Zip
import java.util.SortedSet

plugins {
    base
}

// Use the installed package manager. Gradle's pnpm setup task bootstraps it via npm.
val pnpm = if (System.getProperty("os.name").startsWith("Windows")) "pnpm.cmd" else "pnpm"

val pnpmInstall = tasks.register<Exec>("pnpmInstall") {
    commandLine(pnpm, "install", "--frozen-lockfile", "--ignore-scripts")
    inputs.files("package.json", "pnpm-lock.yaml")
    outputs.dir("node_modules")
}

val packageVersion = version.toString()
val preparePackageFiles = tasks.register("preparePackageFiles") {
    group = "devrig"
    description = "Stage package.json with the release version"

    val sourcePackageJson = projectDir.resolve("package.json")
    val outputDir = layout.buildDirectory.dir("package")

    inputs.property("projectVersion", packageVersion)
    inputs.file(sourcePackageJson)
    outputs.dir(outputDir)

    doLast {
        val dir = outputDir.get().asFile
        dir.mkdirs()

        // Patch package.json version
        val pkgJson = sourcePackageJson.readText()
        dir.resolve("package.json").writeText(
            pkgJson.replace(
                Regex(""""version"\s*:\s*"[^"]*""""),
                """"version": "$packageVersion""""
            )
        )
    }
}

val pnpmBuild = tasks.register<Exec>("pnpmBuild") {
    group = "devrig"
    dependsOn(pnpmInstall)
    commandLine(pnpm, "run", "build")
    inputs.files(fileTree(projectDir.resolve("src")))
    inputs.file(projectDir.resolve("esbuild.config.mjs"))
    inputs.file(projectDir.resolve("package.json"))
    inputs.file(projectDir.resolve("pnpm-lock.yaml"))
    inputs.file(projectDir.resolve("tsconfig.json"))
    outputs.file(projectDir.resolve("dist/index.js"))
}

val pnpmTest = tasks.register<Exec>("pnpmTest") {
    group = "verification"
    dependsOn(pnpmBuild)
    commandLine(pnpm, "run", "test:built")
}

val devrigNpmPackageZip = tasks.register<Zip>("devrigNpmPackageZip") {
    group = "devrig"
    description = "Build distributable devrig npm package for integration tests"
    dependsOn(pnpmBuild, preparePackageFiles)

    archiveBaseName.set("devrig-npm")
    archiveVersion.set(project.version.toString())
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))

    from(layout.buildDirectory.dir("package")) {
        include("package.json")
    }
    from(projectDir.resolve("dist")) {
        into("dist")
    }
    from(projectDir) {
        include("LICENSE", "pnpm-lock.yaml")
    }
}

val devrigNpmPackageElements = configurations.create("devrigNpmPackageElements") {
    isCanBeConsumed = true
    isCanBeResolved = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage::class, "devrig-npm-package"))
    }
}

artifacts {
    add(devrigNpmPackageElements.name, devrigNpmPackageZip)
}

tasks.named("assemble") {
    dependsOn(devrigNpmPackageZip)
}

// Locks down what `devrigNpmPackageZip` ships so a stray `from(...)` block in this build script
// or a renamed dist artefact can't silently change what the npm devrig package installs.
// Modelled on :ij-plugin's `verifyBundledLibraries`. Update `expectedFiles` when the
// change is intentional.
val verifyPackageFiles = tasks.register("verifyPackageFiles") {
    group = "verification"
    description = "List and verify files bundled in the devrig npm package zip"
    dependsOn(devrigNpmPackageZip)
    doLast {
        val zip = devrigNpmPackageZip.get().outputs.files.singleFile

        val allFiles: SortedSet<String> = run {
            val collected = mutableListOf<String>()
            zipTree(zip).visit {
                if (!isDirectory) {
                    val path = relativePath.pathString
                    collected += if (permissions.user.execute) "$path:X" else path
                }
            }
            collected
        }.toSortedSet()

        val expectedFiles = sortedSetOf(
            "LICENSE",
            "package.json",
            "pnpm-lock.yaml",
            "dist/index.js",
        ).toSortedSet()

        if (allFiles != expectedFiles) {
            val missing = expectedFiles - allFiles
            val unexpected = allFiles - expectedFiles
            throw GradleException(buildString {
                appendLine("Bundled files mismatch in :npx devrig package zip!")
                if (missing.isNotEmpty()) {
                    appendLine("Missing entries:")
                    missing.forEach { appendLine("  - $it") }
                }
                if (unexpected.isNotEmpty()) {
                    appendLine("Unexpected entries:")
                    unexpected.forEach { appendLine("  - $it") }
                }
                appendLine()
                appendLine("Actual entries:")
                allFiles.forEach { appendLine("  - $it") }
                appendLine()
                appendLine("Update `expectedFiles` in npx/build.gradle.kts if this change is intentional.")
            })
        }
    }
}

devrigNpmPackageZip.configure {
    finalizedBy(verifyPackageFiles)
}

tasks.named("check") {
    dependsOn(pnpmTest)
    dependsOn(verifyPackageFiles)
}
