import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    id("com.gtnewhorizons.retrofuturagradle")
    id("com.gradleup.shadow")
    id("java-library")
}

group = property("mod_group").toString()
version = property("mod_version").toString()

base {
    archivesName.set("superchunk-1122")
}

java {
    withSourcesJar()
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(8))
    }
}

minecraft {
    mcVersion.set("1.12.2")
    username.set("Developer")
    extraRunJvmArguments.add("-Dmixin.debug.export=true")
}

repositories {
    mavenCentral()
    exclusiveContent {
        forRepository { maven("https://maven.cleanroommc.com") }
        filter { includeGroup("zone.rong") }
    }
    exclusiveContent {
        forRepository { maven("https://nexus.gtnewhorizons.com/repository/public/") }
        filter {
            includeGroupAndSubgroups("com.gtnewhorizons")
            includeGroup("com.github.GTNewHorizons")
        }
    }
}

val modEmbed: Configuration by configurations.creating {
    isCanBeResolved = true
    isCanBeConsumed = false
}

val lwjglVersion = property("lwjgl_version").toString()
val mixinBooterVersion = property("mixinbooter_version").toString()

dependencies {
    implementation("zone.rong:mixinbooter:$mixinBooterVersion")

    // Cleanroom ships org.lwjgl (core) at 3.4.1; only embed lwjgl-opencl Java bindings.
    compileOnly("org.lwjgl:lwjgl:$lwjglVersion")
    implementation("org.lwjgl:lwjgl-opencl:$lwjglVersion") {
        isTransitive = false
    }
    modEmbed("org.lwjgl:lwjgl-opencl:$lwjglVersion") {
        isTransitive = false
    }

    testImplementation("org.junit.jupiter:junit-jupiter:5.13.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.lwjgl:lwjgl:$lwjglVersion")
}

// Target Java 21 (Cleanroom Loader runtime JVM is Java 21+).
tasks.named<JavaCompile>("compileJava") {
    options.release.set(21)
    javaCompiler.set(javaToolchains.compilerFor {
        languageVersion.set(JavaLanguageVersion.of(21))
    })
}

tasks.named<JavaCompile>("compileTestJava") {
    options.release.set(21)
    javaCompiler.set(javaToolchains.compilerFor {
        languageVersion.set(JavaLanguageVersion.of(21))
    })
}

tasks.named<Test>("test") {
    useJUnitPlatform()
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(21))
    })
}

tasks.named<ProcessResources>("processResources") {
    inputs.property("version", project.version)
    inputs.property("mcversion", "1.12.2")
    filesMatching("mcmod.info") {
        expand(
            "version" to project.version,
            "mcversion" to "1.12.2"
        )
    }
}

tasks.named<Jar>("jar") {
    from(rootProject.file("LICENSE"))
    from(rootProject.file("NOTICE"))
    manifest {
        attributes(
            "FMLCorePluginContainsFMLMod" to "true",
            "ForceLoadAsMod" to "true",
            "MixinConfigs" to "mixins.superchunk.json",
            "SuperChunk-License" to "LGPL-3.0-only",
            "SuperChunk-Upstream" to "TheProKnightGamer/SuperChunk@bad6b42"
        )
    }
}

tasks.named<ShadowJar>("shadowJar") {
    archiveClassifier.set("all")
    configurations.set(listOf(modEmbed))
    exclude("module-info.class", "**/module-info.class")
}
