import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import com.gtnewhorizons.retrofuturagradle.mcp.ReobfuscatedJar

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

// Build-time SPIR-V precompilation classpath (q-superchunk-port-0313):
// uses LWJGL shaderc + natives only at build time so the deployable jar
// carries precompiled .spv binaries and never requires shaderc at runtime.
val spirvCompileRuntime: Configuration by configurations.creating {
    isCanBeResolved = true
    isCanBeConsumed = false
}

val lwjglVersion = property("lwjgl_version").toString()
val mixinBooterVersion = property("mixinbooter_version").toString()

dependencies {
    implementation("zone.rong:mixinbooter:$mixinBooterVersion")
    annotationProcessor("zone.rong:mixinbooter:$mixinBooterVersion")
    annotationProcessor("org.ow2.asm:asm:9.7.1")
    annotationProcessor("org.ow2.asm:asm-tree:9.7.1")
    annotationProcessor("org.ow2.asm:asm-commons:9.7.1")
    annotationProcessor("org.ow2.asm:asm-util:9.7.1")

    // Cleanroom ships org.lwjgl (core) at 3.4.1.
    compileOnly("org.lwjgl:lwjgl:$lwjglVersion")

    // q-superchunk-port-0215: Vulkan compute migration (design: q-0214).
    // lwjgl-vulkan is pure Java bindings (loads the system libvulkan);
    // lwjgl-shaderc compiles GLSL to SPIR-V at runtime and needs its
    // natives at runtime, so it is a plain runtime dependency, not embedded
    // for relocation (its JNI library is extracted by LWJGL itself).
    compileOnly("org.lwjgl:lwjgl-vulkan:$lwjglVersion")
    implementation("org.lwjgl:lwjgl-vulkan:$lwjglVersion") {
        isTransitive = false
    }
    modEmbed("org.lwjgl:lwjgl-vulkan:$lwjglVersion") {
        isTransitive = false
    }
    implementation("org.lwjgl:lwjgl-shaderc:$lwjglVersion") {
        isTransitive = false
    }

    spirvCompileRuntime("org.lwjgl:lwjgl:$lwjglVersion")
    spirvCompileRuntime("org.lwjgl:lwjgl:$lwjglVersion:natives-linux")
    spirvCompileRuntime("org.lwjgl:lwjgl-shaderc:$lwjglVersion") {
        isTransitive = false
    }
    spirvCompileRuntime("org.lwjgl:lwjgl-shaderc:$lwjglVersion:natives-linux")

    testImplementation("org.junit.jupiter:junit-jupiter:5.13.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.lwjgl:lwjgl:$lwjglVersion")
    // q-superchunk-port-0065: without the natives classifier liblwjgl.so is
    // missing from the test classpath and every live GPU test silently
    // skips (false pass, gpu46 RESULT 2026-12-11). Harmless on non-Linux
    // hosts: it is just an extra jar whose natives are never loaded there.
    testRuntimeOnly("org.lwjgl:lwjgl:$lwjglVersion:natives-linux")
    // q-superchunk-port-0215: shaderc JNI natives for the Vulkan parity tests.
    testRuntimeOnly("org.lwjgl:lwjgl-shaderc:$lwjglVersion:natives-linux")
}

val mixinRefMapFile = layout.buildDirectory.file("generated/mixin/mixins.superchunk.refmap.json")
val mixinOutSrgFile = layout.buildDirectory.file("generated/mixin/mixins.superchunk.srg")
val mcpToSrgFile = mcpTasks.srgFile("mcp-srg.srg")

// Target Java 21 (Cleanroom Loader runtime JVM is Java 21+).
tasks.named<JavaCompile>("compileJava") {
    dependsOn(mcpTasks.taskGenerateForgeSrgMappings)
    outputs.file(mixinRefMapFile)
    outputs.file(mixinOutSrgFile)
    options.release.set(21)
    javaCompiler.set(javaToolchains.compilerFor {
        languageVersion.set(JavaLanguageVersion.of(21))
    })
    doFirst {
        mixinRefMapFile.get().asFile.parentFile.mkdirs()
    }
    options.compilerArgs.addAll(
        listOf(
            "-processor",
            "org.spongepowered.tools.obfuscation.MixinObfuscationProcessorTargets,org.spongepowered.tools.obfuscation.MixinObfuscationProcessorInjection",
            "-AreobfSrgFile=${mcpToSrgFile.get().asFile.absolutePath}",
            "-AoutRefMapFile=${mixinRefMapFile.get().asFile.absolutePath}",
            "-AoutSrgFile=${mixinOutSrgFile.get().asFile.absolutePath}",
            "-AdefaultObfuscationEnv=searge"
        )
    )
}

tasks.named<JavaCompile>("compileTestJava") {
    options.release.set(21)
    javaCompiler.set(javaToolchains.compilerFor {
        languageVersion.set(JavaLanguageVersion.of(21))
    })
}

val spirvOutDir = layout.buildDirectory.dir("generated/spirv")
val kernelsSrcDir = layout.projectDirectory.dir("src/main/resources/assets/superchunk/kernels")

val precompileSpirv = tasks.register<JavaExec>("precompileSpirv") {
    group = "build"
    description = "Precompiles GLSL compute kernels to SPIR-V (.spv) via LWJGL shaderc at build time."
    dependsOn(tasks.named("compileJava"))
    inputs.dir(kernelsSrcDir)
    outputs.dir(spirvOutDir)
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(21))
    })
    classpath(
        sourceSets.main.get().output.classesDirs,
        spirvCompileRuntime
    )
    mainClass.set("dev.superchunk.gpu.VkGlslCompiler")
    args(
        kernelsSrcDir.asFile.absolutePath,
        spirvOutDir.get().dir("assets/superchunk/kernels").asFile.absolutePath
    )
}

tasks.named<Test>("test") {
    dependsOn(precompileSpirv)
    classpath += files(spirvOutDir)
    useJUnitPlatform()
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(21))
    })
    // q-superchunk-port-0065: live-device test runs pass
    // -Dsuperchunk.test.requireVulkan=true to the Gradle JVM; forward it
    // (and the documented deviceFilter) to the test JVM, otherwise the live
    // Vulkan tests skip and the run is a false pass. Not forced to true
    // here: GPU-less runs must keep skipping.
    for (key in listOf("superchunk.test.requireVulkan", "superchunk.test.deviceFilter",
            // superchunk-optloop-1213: optimization harness manifest/bench/gen selectors
            "superchunk.opt.manifest", "superchunk.opt.benchCase", "superchunk.opt.genSpec",
            // q-superchunk-port-0515: opt-in gate for TerrVanillaParityDiagTest
            "superchunk.diag.terrParity")) {
        System.getProperty(key)?.let { systemProperty(key, it) }
    }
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
    dependsOn(tasks.named("compileJava"), precompileSpirv)
    from(mixinRefMapFile)
    from(spirvOutDir)
    from(rootProject.file("LICENSE"))
    from(rootProject.file("NOTICE"))
    manifest {
        attributes(
            "FMLCorePluginContainsFMLMod" to "true",
            "ForceLoadAsMod" to "true",
            "MixinConfigs" to "mixins.superchunk.json,mixins.superchunk.c2me.json,mixins.superchunk.vmp.json,mixins.superchunk.notickvd.json,mixins.superchunk.worldgen-details.json,mixins.superchunk.lithium.json",
            "SuperChunk-License" to "LGPL-3.0-only",
            "SuperChunk-Upstream" to "TheProKnightGamer/SuperChunk@bad6b42"
        )
    }
}

tasks.named<ShadowJar>("shadowJar") {
    dependsOn(tasks.named("compileJava"), precompileSpirv)
    from(mixinRefMapFile)
    from(spirvOutDir)
    // Match the plain jar: the deployable -all jar must carry the license
    // texts too (shadow does not inherit jar's from() entries).
    from(rootProject.file("LICENSE"))
    from(rootProject.file("NOTICE"))
    // q-superchunk-port-0119: mirror the jar/reobfJar pair (RFG renames the
    // plain jar to classifier "dev" and reobfJar emits the deployable
    // no-classifier jar). The raw shadow output is MCP-named, so it gets
    // "all-dev"; reobfShadowJar below emits the deployable "all" jar.
    archiveClassifier.set("all-dev")
    configurations.set(listOf(modEmbed))
    relocate("org.lwjgl.vulkan", "dev.superchunk.shaded.org.lwjgl.vulkan")
    exclude("module-info.class", "**/module-info.class")
}

tasks.withType<ReobfuscatedJar>().configureEach {
    dependsOn(tasks.named("compileJava"))
    extraSrgFiles.from(mixinOutSrgFile)
}

// q-superchunk-port-0026/0119: the -all (shadow) jar must go through reobf
// like the plain jar does, otherwise it ships with MCP names and crashes at
// runtime with NoSuchFieldError/NoSuchMethodError (SUPERCHUNK-REOBF-0025).
// RFG only auto-registers reobfJar for the plain jar task, so register the
// shadow counterpart here, inheriting every mapping input lazily from
// reobfJar (srg/csv/exceptor/recompiled-MC/reference classpath) so the two
// can never drift. extraSrgFiles (mixin outSrg) comes from the withType
// configureEach above, which covers this task too.
val reobfJarTask = tasks.named<ReobfuscatedJar>("reobfJar")
tasks.register<ReobfuscatedJar>("reobfShadowJar") {
    group = "build"
    description = "Reobfuscates the shadow (-all-dev) jar into the deployable -all jar."
    dependsOn(tasks.named("shadowJar"))
    inputJar.set(tasks.named<ShadowJar>("shadowJar").flatMap { it.archiveFile })
    archiveClassifier.set("all")
    mcVersion.set(reobfJarTask.flatMap { it.mcVersion })
    srg.set(reobfJarTask.flatMap { it.srg })
    fieldCsv.set(reobfJarTask.flatMap { it.fieldCsv })
    methodCsv.set(reobfJarTask.flatMap { it.methodCsv })
    exceptorCfg.set(reobfJarTask.flatMap { it.exceptorCfg })
    recompMcJar.set(reobfJarTask.flatMap { it.recompMcJar })
    extraSrgEntries.set(reobfJarTask.flatMap { it.extraSrgEntries })
    referenceClasspath.from(reobfJarTask.map { it.referenceClasspath })
}

// assemble must leave both deployable (reobfuscated) jars behind, not just
// the MCP-named -dev/-all-dev intermediates.
tasks.named("assemble") {
    dependsOn("reobfJar", "reobfShadowJar")
}
