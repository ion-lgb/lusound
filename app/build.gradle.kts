import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.net.URI
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val ffmpegArm64 by configurations.creating { isTransitive = false }
val ffmpegX86_64 by configurations.creating { isTransitive = false }

val ffmpegJniLibsDir = layout.buildDirectory.dir("generated/ffmpeg/jniLibs")
val ffmpegIncludeDir = layout.buildDirectory.dir("generated/ffmpeg/include")
val ffmpegHeaderCacheFile = layout.buildDirectory.file("generated/ffmpeg/cache/ffmpeg-n7.1.tar.gz")

abstract class ExtractFfmpegLibsTask : DefaultTask() {
    @get:InputFiles
    abstract val arm64Jars: ConfigurableFileCollection

    @get:InputFiles
    abstract val x8664Jars: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun extract() {
        val neededLibs = setOf("libavutil.so", "libswresample.so", "libavcodec.so", "libavformat.so")
        val abiToFiles = mapOf(
            "arm64-v8a" to arm64Jars.files,
            "x86_64" to x8664Jars.files,
        )
        val outBase = outputDir.get().asFile
        abiToFiles.forEach { (abi, jars) ->
            val abiDir = File(outBase, abi).apply { mkdirs() }
            jars.forEach { jarFile ->
                ZipFile(jarFile).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.isDirectory) continue
                        val fileName = entry.name.substringAfterLast('/')
                        if (fileName in neededLibs && entry.name.startsWith("lib/")) {
                            val target = File(abiDir, fileName)
                            zip.getInputStream(entry).use { input ->
                                target.outputStream().use { output -> input.copyTo(output) }
                            }
                        }
                    }
                }
            }
        }
    }
}

val extractFfmpegLibs by tasks.registering(ExtractFfmpegLibsTask::class) {
    arm64Jars.from(ffmpegArm64)
    x8664Jars.from(ffmpegX86_64)
    outputDir.set(ffmpegJniLibsDir)
}

val prepareFfmpegHeaders by tasks.registering {
    val outDirProvider = ffmpegIncludeDir
    val cacheFileProvider = ffmpegHeaderCacheFile
    outputs.dir(outDirProvider)
    doLast {
        val cacheFile = cacheFileProvider.get().asFile
        cacheFile.parentFile.mkdirs()
        if (!cacheFile.exists() || cacheFile.length() == 0L) {
            val url = URI("https://github.com/FFmpeg/FFmpeg/archive/refs/tags/n7.1.tar.gz").toURL()
            val conn = url.openConnection().apply {
                connectTimeout = 20_000
                readTimeout = 60_000
            }
            val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
            conn.getInputStream().use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            if (!tmp.renameTo(cacheFile)) {
                tmp.copyTo(cacheFile, overwrite = true)
                tmp.delete()
            }
        }

        val allowedModules = setOf("libavcodec", "libavformat", "libavutil", "libswresample")
        val incDir = outDirProvider.get().asFile
        incDir.mkdirs()

        fun readFully(input: InputStream, buf: ByteArray, offset: Int, len: Int): Int {
            var total = 0
            while (total < len) {
                val n = input.read(buf, offset + total, len - total)
                if (n < 0) break
                total += n
            }
            return total
        }

        fun skipFully(input: InputStream, bytes: Long) {
            var rem = bytes
            val scratch = ByteArray(8192)
            while (rem > 0L) {
                val n = input.read(scratch, 0, minOf(rem, scratch.size.toLong()).toInt())
                if (n < 0) break
                rem -= n
            }
        }

        GZIPInputStream(BufferedInputStream(cacheFile.inputStream())).use { tar ->
            val header = ByteArray(512)
            var nextLongName: String? = null
            while (true) {
                val read = readFully(tar, header, 0, 512)
                if (read < 512 || header.all { it == 0.toByte() }) break

                val rawName = header.copyOfRange(0, 100).takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8)
                val prefix = header.copyOfRange(345, 500).takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8)
                val sizeStr = header.copyOfRange(124, 136).takeWhile { it != 0.toByte() && it != ' '.code.toByte() }
                    .toByteArray().toString(Charsets.UTF_8)
                val size = if (sizeStr.isEmpty()) 0L else sizeStr.toLong(8)
                val typeFlag = header[156].toInt().toChar()

                val fullPath = nextLongName ?: if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName
                nextLongName = null

                if (typeFlag == 'L') {
                    val data = ByteArray(size.toInt())
                    readFully(tar, data, 0, data.size)
                    nextLongName = data.toString(Charsets.UTF_8).trimEnd('\u0000')
                } else if (typeFlag == '0' || typeFlag == '\u0000') {
                    val rel = fullPath.substringAfter('/', "")
                    val module = rel.substringBefore('/', "")
                    if (module in allowedModules && rel.endsWith(".h")) {
                        val dest = File(incDir, rel)
                        dest.parentFile.mkdirs()
                        val data = ByteArray(size.toInt())
                        readFully(tar, data, 0, data.size)
                        dest.writeBytes(data)
                    } else {
                        skipFully(tar, size)
                    }
                } else {
                    skipFully(tar, size)
                }

                val rem = size % 512L
                if (rem != 0L) {
                    skipFully(tar, 512L - rem)
                }
            }
        }

        val avutilDir = File(incDir, "libavutil").apply { mkdirs() }
        File(avutilDir, "avconfig.h").writeText(
            """
            #ifndef AVUTIL_AVCONFIG_H
            #define AVUTIL_AVCONFIG_H
            #define AV_HAVE_BIGENDIAN 0
            #define AV_HAVE_FAST_UNALIGNED 1
            #endif
            """.trimIndent() + "\n",
            Charsets.UTF_8,
        )
        File(avutilDir, "ffversion.h").writeText(
            """
            #ifndef AVUTIL_FFVERSION_H
            #define AVUTIL_FFVERSION_H
            #define FFMPEG_VERSION "7.1"
            #endif
            """.trimIndent() + "\n",
            Charsets.UTF_8,
        )
    }
}

android {
    namespace = "app.lusound"
    compileSdk = 37
    ndkVersion = "27.3.13750724"
    defaultConfig {
        applicationId = "app.lusound"
        minSdk = 26
        targetSdk = 34
        versionCode = 11
        versionName = "0.11.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments(
                    "-DFFMPEG_INCLUDE_DIR=${ffmpegIncludeDir.get().asFile.invariantSeparatorsPath}",
                    "-DFFMPEG_LIB_DIR=${ffmpegJniLibsDir.get().asFile.invariantSeparatorsPath}",
                )
            }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    testOptions {
        // Some pure logic under test still reaches android.util.Log through the shared HTTP client.
        // Unit tests cannot load the framework, so stubs return defaults instead of throwing; tests
        // that need real Android behaviour belong in androidTest.
        unitTests.isReturnDefaultValues = true
    }
    sourceSets["androidTest"].assets.directories.add("$projectDir/schemas")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    signingConfigs {
        create("release") {
            val signingPath = providers.environmentVariable("LUSOUND_KEYSTORE").orNull
            if (signingPath != null) {
                storeFile = file(signingPath)
                storePassword = providers.environmentVariable("LUSOUND_STORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("LUSOUND_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("LUSOUND_KEY_PASSWORD").get()
            }
        }
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
dependencies {
    ffmpegArm64("org.bytedeco:ffmpeg:7.1-1.5.11:android-arm64")
    ffmpegX86_64("org.bytedeco:ffmpeg:7.1-1.5.11:android-x86_64")
    implementation("com.github.houbb:opencc4j:1.14.0")
    implementation("io.github.dokar3:quickjs-kt-android:1.1.3")
    implementation("com.squareup.okhttp3:okhttp:5.3.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.7.1")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.3.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.activity:activity-compose:1.12.3")
    implementation("androidx.compose.ui:ui:1.10.2")
    implementation("androidx.compose.foundation:foundation:1.10.2")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.media3:media3-exoplayer:1.7.1")
    implementation("androidx.media3:media3-session:1.7.1")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")
    implementation("io.coil-kt.coil3:coil-compose:3.3.0")
    implementation("org.jetbrains:annotations:26.1.0")
    // JVM unit tests cover pure logic only: no Android framework, no device, no network.
    // Anything needing a real provider, decoder, server or Keystore belongs in androidTest.
    // sqlite-jdbc backs TrackSourceMigrationTest, which executes the real migration SQL against a
    // real SQLite so that schema changes are verifiable without a device. Its bundled SQLite is
    // newer than any Android release, so the instrumented DatabaseMigrationTest stays authoritative.
    testImplementation("junit:junit:4.13.2")
    testImplementation("io.github.dokar3:quickjs-kt-jvm:1.1.3")
    testImplementation("org.xerial:sqlite-jdbc:3.53.4.0")
    // Lets protocol clients be exercised against a real HTTP stack without a device or a server.
    testImplementation("com.squareup.okhttp3:mockwebserver:5.3.2")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:5.3.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:rules:1.7.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.10.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.10.2")
}

tasks.configureEach {
    if (name.startsWith("configureCMake") || name.startsWith("buildCMake")) {
        dependsOn(extractFfmpegLibs, prepareFfmpegHeaders)
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(extractFfmpegLibs, ExtractFfmpegLibsTask::outputDir)
    }
}
