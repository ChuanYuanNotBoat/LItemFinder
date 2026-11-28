import java.security.MessageDigest

plugins {
    base
}

allprojects {
    group = "dev.litemfinder"
    version = providers.gradleProperty("mod_version").get()
    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
}

val releaseVersion = version.toString()
val releaseDirectory = layout.buildDirectory.dir("releases/$releaseVersion")
val installableJars = listOf("neoforge-1.21.1", "forge-1.20.1").map { module ->
    layout.projectDirectory.file("$module/build/libs/litemfinder-$module-$releaseVersion.jar")
}
val releaseNotes = layout.projectDirectory.file("docs/releases/$releaseVersion.md")

val validateRelease by tasks.registering {
    group = "distribution"
    description = "Requires a prepared release version and its release notes before packaging."
    doLast {
        check(!releaseVersion.endsWith("-SNAPSHOT", ignoreCase = true)) {
            "Development snapshots use check/build. Prepare a beta release version first; see docs/release-policy.md."
        }
        check(releaseNotes.asFile.isFile) {
            "Missing release notes: docs/releases/$releaseVersion.md. See docs/release-policy.md."
        }
    }
}

val releaseSources by tasks.registering(Zip::class) {
    group = "distribution"
    description = "Archives the complete workspace sources used for this release."
    dependsOn(validateRelease)
    archiveFileName = "litemfinder-$releaseVersion-sources.zip"
    destinationDirectory = releaseDirectory
    from(rootDir) {
        include("*.gradle.kts", "gradle.properties", "gradlew", "gradlew.bat", "gradle/**", ".github/**", ".gitignore",
                "LICENSE", "THIRD_PARTY_NOTICES.md", "README.md", "AGENTS.md", "docs/**", "release/**",
                "core/src/**", "core/build.gradle.kts", "storage-sqlite/src/**", "storage-sqlite/build.gradle.kts",
                "navigation-core/src/**", "navigation-core/build.gradle.kts",
                "navigation-neoforge-1.21.1/src/**", "navigation-neoforge-1.21.1/build.gradle.kts",
                "neoforge-1.21.1/src/**", "neoforge-1.21.1/build.gradle.kts",
                "forge-1.20.1/src/**", "forge-1.20.1/build.gradle", "client-ui/src/**")
    }
}
val releaseBundle by tasks.registering(Zip::class) {
    group = "distribution"
    dependsOn(validateRelease, ":neoforge-1.21.1:jar", ":forge-1.20.1:installableJar")
    archiveFileName = "litemfinder-$releaseVersion-release.zip"
    destinationDirectory = releaseDirectory
    from(installableJars)
    from("LICENSE", "THIRD_PARTY_NOTICES.md", "release/INSTALL.md")
    from(releaseNotes) { rename { "RELEASE_NOTES.md" } }
}
val releaseChecksums by tasks.registering {
    group = "distribution"
    dependsOn(releaseSources, releaseBundle, subprojects.map { "${it.path}:check" })
    val jarCopies = installableJars.map { jar -> releaseDirectory.map { it.file(jar.asFile.name) } }
    val checksumFile = releaseDirectory.map { it.file("SHA256SUMS") }
    inputs.files(installableJars, releaseSources.flatMap { it.archiveFile }, releaseBundle.flatMap { it.archiveFile })
    outputs.files(jarCopies, checksumFile)
    doLast {
        val jars = installableJars.zip(jarCopies).map { (source, target) ->
            source.asFile.copyTo(target.get().asFile, overwrite = true)
        }
        val artifacts = jars + listOf(releaseSources.get().archiveFile.get().asFile, releaseBundle.get().archiveFile.get().asFile)
        checksumFile.get().asFile.writeText(artifacts.joinToString("\n", postfix = "\n") { file ->
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val length = input.read(buffer)
                    if (length < 0) break
                    digest.update(buffer, 0, length)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) } + "  " + file.name
        })
    }
}
tasks.register("release") {
    group = "distribution"
    description = "Checks all modules and packages both installable JARs, complete sources, notes and SHA-256 checksums."
    dependsOn(releaseChecksums)
}

subprojects {
    repositories {
        mavenCentral()
    }
}
