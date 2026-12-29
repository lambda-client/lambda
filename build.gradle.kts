/*
 * Copyright 2026 Lambda
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

import net.fabricmc.loom.build.nesting.NestableJarGenerationTask
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.util.*

buildscript {
    val xzVersion: String by project
    repositories { mavenCentral() }
    dependencies { classpath("org.tukaani:xz:$xzVersion") }
}

val modId: String by project
val mavenGroup: String by project
val modVersion: String by project
val minecraftVersion: String by project
val yarnMappings: String by project
val fabricLoaderVersion: String by project
val fabricApiVersion: String by project
val kotlinFabricVersion: String by project
val discordIPCVersion: String by project
val junixsocketVersion: String by project
val classGraphVersion: String by project
val exp4jVersion: String by project
val xzVersion: String by project
val kotlinVersion: String by project
val ktorVersion: String by project
val jacksonVersion: String by project
val mockkVersion: String by project
val lwjglVersion: String by project
val sodiumVersion: String by project
val litematicaVersion: String by project
val maLiLibVersion: String by project
val composeVersion: String by project
val skikoVersion: String by project

val skikoPlatforms = listOf("windows-x64", "windows-arm64", "linux-x64", "linux-arm64", "macos-x64", "macos-arm64")

val libs = file("libs")
val targets = listOf("fabric.mod.json")
val replacements = file("gradle.properties").inputStream().use { stream ->
    Properties().apply { load(stream) }
}.map { (k, v) -> k.toString() to v.toString() }.toMap().toMutableMap()

plugins {
    kotlin("jvm") version "2.3.21"
	kotlin("plugin.compose") version "2.3.21"
    id("org.jetbrains.dokka") version "2.1.0"
    id("fabric-loom") version "1.17-SNAPSHOT"
    id("maven-publish")
}

group = mavenGroup

val isDevBuild = project.hasProperty("mavenType") && project.property("mavenType") == "dev"
val buildNum = if (project.hasProperty("buildNumber")) project.property("buildNumber") as String else null

version = if (isDevBuild && buildNum != null) {
    "$modVersion+$minecraftVersion-dev.$buildNum"
} else {
    "$modVersion+$minecraftVersion"
}
replacements["modVersion"] = version.toString()

base.archivesName = modId

// We need to force it using lwjgl 3.3.3 because of 3.3.4 poor support for Wayland protocol
configurations.all {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.lwjgl") {
            useVersion(lwjglVersion)
        }
		if (requested.group == "org.jetbrains.skiko") {
			useVersion(skikoVersion)
		}
    }
}

repositories {
    mavenLocal() // Allow the use of local repositories
    maven("https://maven.lambda-client.org/releases")
    maven("https://maven.2b2t.vc/releases") // Baritone
    maven("https://jitpack.io") // KDiscordIPC
    maven("https://api.modrinth.com/maven")
	google()
    mavenCentral()

    // Allow the use of local libraries
    flatDir {
        dirs(libs)
    }
}

fabricApi {
    @Suppress("UnstableApiUsage")
    configureTests {
        modId = "${base.archivesName}-tests"
        eula = true
        createSourceSet = true

        enableGameTests = false
        enableClientGameTests = true
        clearRunDirectory = false
    }
}

loom {
    uncompressNestedJars = true
    accessWidenerPath = file("src/main/resources/$modId.accesswidener")

    // Apply access wideners transitively (other mods)
    enableTransitiveAccessWideners = true

    runs {
        all {
            systemProperties.putAll(mapOf(
                Pair("lambda.dev", "youtu.be/RYnFIRc0k6E"),
                Pair("org.lwjgl.util.Debug", "true"),
                Pair("org.lwjgl.util.DebugFunctions", "true"),
                Pair("mixin.debug.export", "true")
            ))

//            //property("org.lwjgl.util.DebugAllocator", "true")
//            //property("org.lwjgl.util.DebugAllocator.fast", "true")

            programArguments.addAll("--username", "Steve", "--uuid", "8667ba71b85a4004af54457a9734eed7", "--accessToken", "****")
            jvmArguments.addAll("-XX:+HeapDumpOnOutOfMemoryError", "-XX:+CreateCoredumpOnCrash")
        }

        // Lambda cancels packets on the netty thread, which the game test packet counter cannot follow
        matching { it.name == "clientGameTest" }.configureEach {
            property("fabric.client.gametest.disableNetworkSynchronizer", "true")
        }
    }
}

val includeLib: Configuration by configurations.creating
val includeMod: Configuration by configurations.creating
val bundleLib: Configuration by configurations.creating { isCanBeConsumed = false }
val skikoNatives: Configuration by configurations.creating { isTransitive = false }
configurations.runtimeOnly { extendsFrom(skikoNatives) }

fun DependencyHandlerScope.setupConfigurations() {
    includeLib.dependencies.forEach {
        implementation(it)
        include(it)
    }

    includeMod.dependencies.forEach {
        modImplementation(it)
        include(it)
    }

    bundleLib.dependencies.forEach {
        api(it)
    }
}

dependencies {
    // Read this if you'd like to understand the gradle dependency hell
    // https://medium.com/@nagendra.raja/understanding-configurations-and-dependencies-in-gradle-ad0827619501

    minecraft("com.mojang:minecraft:$minecraftVersion")
    mappings("net.fabricmc:yarn:$minecraftVersion+$yarnMappings:v2")

    // Fabric
    modImplementation("net.fabricmc:fabric-loader:$fabricLoaderVersion")
    modImplementation("net.fabricmc.fabric-api:fabric-api:$fabricApiVersion+$minecraftVersion")
    modImplementation("net.fabricmc:fabric-language-kotlin:$kotlinFabricVersion.$kotlinVersion")

    // Add dependencies on the required Kotlin modules.
    includeLib("io.github.classgraph:classgraph:${classGraphVersion}")
    includeLib("com.github.caoimhebyrne:KDiscordIPC:$discordIPCVersion")
    includeLib("com.kohlschutter.junixsocket:junixsocket-common:$junixsocketVersion")
    includeLib("com.kohlschutter.junixsocket:junixsocket-native-common:$junixsocketVersion")
	includeLib("net.objecthunter:exp4j:$exp4jVersion")
	includeLib("org.tukaani:xz:$xzVersion")


	listOf("runtime:runtime", "ui:ui", "foundation:foundation").forEach { module ->
		bundleLib("org.jetbrains.compose.$module-desktop:$composeVersion") {
			exclude(group = "org.jetbrains.kotlin")
			exclude(group = "org.jetbrains.kotlinx")
		}
	}
	skikoPlatforms.forEach { platform ->
		skikoNatives("org.jetbrains.skiko:skiko-awt-runtime-$platform:$skikoVersion") {
			exclude(group = "org.jetbrains.kotlin")
			exclude(group = "org.jetbrains.kotlinx")
		}
	}

    // Ktor
    bundleLib("io.ktor:ktor-client-cio:$ktorVersion") {
        exclude(group = "org.jetbrains.kotlin")
        exclude(group = "org.jetbrains.kotlinx")
        exclude(group = "org.slf4j")
    }
    includeLib("io.ktor:ktor-client-content-negotiation:$ktorVersion")
    includeLib("io.ktor:ktor-serialization-gson:$ktorVersion")
    includeLib("com.fasterxml.jackson.core:jackson-annotations:2.21")
    includeLib("tools.jackson.core:jackson-core:$jacksonVersion")
    includeLib("tools.jackson.core:jackson-databind:$jacksonVersion")
    includeLib("tools.jackson.module:jackson-module-kotlin:$jacksonVersion")

    // Add mods
    modImplementation("com.github.rfresh2:baritone-fabric:$minecraftVersion-SNAPSHOT")
    modCompileOnly("maven.modrinth:sodium:$sodiumVersion")
    modCompileOnly("maven.modrinth:malilib:$maLiLibVersion")
    modCompileOnly("maven.modrinth:litematica:$litematicaVersion")

	// DevLogin
	modRuntimeOnly("com.ptsmods:devlogin:3.5.1:fabric")

    // Test implementations
    testImplementation(kotlin("test"))
    testImplementation("io.mockk:mockk:${mockkVersion}")

    // Finish the configuration
    setupConfigurations()
}

tasks {
    test {
        useJUnitPlatform {
            excludeTags("bedrock-corpus", "bench", "field-dumps")
        }
        maxHeapSize = "4g"
        jvmArgs("-XX:+EnableDynamicAgentLoading", "-Xshare:off")
    }

    register<Test>("bench") {
        description = "Planner wall-time benchmark: us per coarse node, per simulated tick, per expansion."
        group = "verification"
        testClassesDirs = sourceSets["test"].output.classesDirs
        classpath = sourceSets["test"].runtimeClasspath
        useJUnitPlatform {
            includeTags("bench")
        }
        maxHeapSize = "4g"
        jvmArgs("-XX:+EnableDynamicAgentLoading", "-Xshare:off")
        testLogging { showStandardStreams = true }
        outputs.upToDateWhen { false }
    }

    register<Test>("fieldDumps") {
        description = "Replays the newest captured dump of every field case at production tempo."
        group = "verification"
        testClassesDirs = sourceSets["test"].output.classesDirs
        classpath = sourceSets["test"].runtimeClasspath
        useJUnitPlatform {
            includeTags("field-dumps")
        }
        maxHeapSize = "8g"
        jvmArgs("-XX:+EnableDynamicAgentLoading", "-Xshare:off")
        workingDir = rootDir
        testLogging { showStandardStreams = true }
        outputs.upToDateWhen { false }
    }

    register<Test>("bedrockCorpus") {
        description = "Runs deterministic randomized end-to-end paths over a large exposed-bedrock field."
        group = "verification"
        testClassesDirs = sourceSets["test"].output.classesDirs
        classpath = sourceSets["test"].runtimeClasspath
        useJUnitPlatform {
            includeTags("bedrock-corpus")
        }
        maxHeapSize = "4g"
        jvmArgs("-XX:+EnableDynamicAgentLoading", "-Xshare:off")
        if (project.findProperty("rebaseline") == "true") {
            systemProperty("lambda.pathing.rebaseline", "true")
        }
        testLogging { showStandardStreams = true }
        outputs.upToDateWhen { false }
    }

    withType<JavaExec>().matching { it.name == "runClientGameTest" }.configureEach {
        (project.findProperty("gametest.filter") as String?)?.let { jvmArgs("-Dlambda.gametest.filter=$it") }
        if (project.hasProperty("gametest.quick")) jvmArgs("-Dlambda.gametest.quick=true")
        jvmArgs("-Dlambda.gametest.report=${layout.buildDirectory.dir("reports/gametest").get().asFile.absolutePath}")
        jvmArgs("-Dfabric.client.gametest.disableNetworkSynchronizer=true")
        environment("ALSOFT_DRIVERS", "null")
    }

    val bundleJars = register<NestableJarGenerationTask>("bundleJars") {
        from(bundleLib)
        uncompressNestedJars = true
        outputDirectory = layout.buildDirectory.dir("bundledJars")
    }

    val packNatives = register<Zip>("packNatives") {
        from({ skikoNatives.map(::zipTree) })
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
        entryCompression = ZipEntryCompression.STORED
        destinationDirectory = layout.buildDirectory.dir("natives")
        archiveFileName = "natives.zip.xz"
        outputs.cacheIf { true }
        doLast {
            val file = archiveFile.get().asFile
            val zip = file.readBytes()
            XZOutputStream(file.outputStream(), LZMA2Options(9)).use { it.write(zip) }
        }
    }

    jar {
        from(packNatives)
        from({ skikoNatives.map(::zipTree) }) {
            include("*.sha256")
            duplicatesStrategy = DuplicatesStrategy.EXCLUDE
        }
    }

    remapJar {
        nestedJars.from(bundleJars.map { it.outputDirectory.asFileTree })
        archiveVersion = "$modVersion+$minecraftVersion"
    }

    processResources {
        inputs.properties(replacements)
        filesMatching(targets) { expand(replacements) }

        // Forces the task to always run
        outputs.upToDateWhen { false }
    }
}

kotlin {
    sourceSets {
        named("test") { kotlin.srcDir("src/testSupport/kotlin") }
        named("gametest") { kotlin.srcDir("src/testSupport/kotlin") }
    }

    compilerOptions {
        freeCompilerArgs.addAll("-Xcontext-parameters", "-Xconsistent-data-class-copy-visibility", "-Xannotation-default-target=param-property")
        // DSL markers on functions are kept for IDE highlighting, https://youtrack.jetbrains.com/issue/KT-83668
        freeCompilerArgs.add("-Xwarning-level=DSL_MARKER_APPLIED_TO_WRONG_TARGET:disabled")
    }

    jvmToolchain(21)
}

java {
    withSourcesJar()

    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

publishing {
    val mavenType = project.findProperty("mavenType").toString()
    val mavenUrl = "https://maven.lambda-client.org/${mavenType}"
    val versionBase = "$modVersion+$minecraftVersion"

    val finalVersion =
        if (mavenType == "dev") {
            val buildNumber = project.findProperty("buildNumber").toString()
            "$versionBase-dev.$buildNumber"
        } else versionBase

    publications {
        create<MavenPublication>("maven") {
            groupId = mavenGroup
            artifactId = modId
            version = finalVersion

            from(components["java"])
        }
    }

    repositories {
        maven(mavenUrl) {
            name = "lambda-maven"

            credentials {
                username = project.findProperty("mavenUsername").toString()
                password = project.findProperty("mavenPassword").toString()
            }

            authentication {
                create<BasicAuthentication>("basic")
            }
        }
    }
}
