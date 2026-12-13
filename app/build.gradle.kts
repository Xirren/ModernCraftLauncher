import com.android.build.gradle.tasks.MergeSourceSetFolders
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.util.Properties
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

buildscript {
    repositories {
        mavenCentral()
    }
    dependencies {
        classpath("org.tukaani:xz:1.10")
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val targetAbi = providers.gradleProperty("mcl.abi").orElse("arm64-v8a").get()
val enableCustomVulkanDrivers = targetAbi == "arm64-v8a"

android {
    namespace = "com.moderncraft.launcher"
    compileSdk = libs.versions.compileSdk.get().toInt()
    buildToolsVersion = libs.versions.buildTools.get()
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        applicationId = "com.moderncraft.launcher"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 120
        versionName = "1.2.0"

        val localProps = Properties().apply {
            val f = rootProject.file("local.properties")
            if (f.isFile) f.inputStream().use { load(it) }
        }
        val msaClientId = providers.gradleProperty("mcl.msa.clientId").orNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: localProps.getProperty("mcl.msa.clientId")?.trim()?.takeIf { it.isNotEmpty() }
            ?: System.getenv("MCL_MSA_CLIENT_ID")?.trim()?.takeIf { it.isNotEmpty() }
            ?: ""
        val msaRedirectHost = providers.gradleProperty("mcl.msa.redirectHost").orNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: localProps.getProperty("mcl.msa.redirectHost")?.trim()?.takeIf { it.isNotEmpty() }
            ?: "127.0.0.1"
        val msaCallbackPath = providers.gradleProperty("mcl.msa.callbackPath").orNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: localProps.getProperty("mcl.msa.callbackPath")?.trim()?.takeIf { it.isNotEmpty() }
            ?: "/callback"
        buildConfigField("String", "MSA_CLIENT_ID", "\"${msaClientId.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        buildConfigField("String", "MSA_REDIRECT_HOST", "\"${msaRedirectHost.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        buildConfigField("String", "MSA_CALLBACK_PATH", "\"${msaCallbackPath.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        buildConfigField("boolean", "CUSTOM_VULKAN_DRIVERS_SUPPORTED", enableCustomVulkanDrivers.toString())

        ndk {
            abiFilters += listOf(targetAbi)
        }
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("KEYSTORE_FILE")
            if (!keystorePath.isNullOrBlank()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            val hasReleaseKeystore = !System.getenv("KEYSTORE_FILE").isNullOrBlank()
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += listOf("**/libbytehook.so")
            excludes += listOf("**/libSDL2.so")
        }
    }

    sourceSets {
        getByName("main") {
            assets.directories.add(layout.buildDirectory.dir("prebuilt-assets").get().asFile.absolutePath)
            if (enableCustomVulkanDrivers) {
                assets.directories.add(layout.buildDirectory.dir("bundled-drivers").get().asFile.absolutePath)
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

val lwjglRuntime by configurations.creating {
    isTransitive = false
}

dependencies {
    implementation(project(":core-minecraft"))
    implementation(project(":runtime-sdl-vulkan"))

    // 100% clean official Maven Central LWJGL 3.4.3 jars (zero Pojav/GLFW/LWJGLX patches)
    val lwjglVer = "3.4.3"
    listOf(
        "lwjgl",
        "lwjgl-sdl",
        "lwjgl-vulkan",
        "lwjgl-vma",
        "lwjgl-shaderc",
        "lwjgl-spvc",
        "lwjgl-openal",
        "lwjgl-stb",
        "lwjgl-freetype",
        "lwjgl-opengl"
    ).forEach { artifact ->
        lwjglRuntime("org.lwjgl:$artifact:$lwjglVer")
    }

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.commons.compress)
    implementation(libs.xz)
}

// Package official LWJGL 3.4.1 jars as STORED zips inside a single LZMA2 tar.xz (~3 MB instead of 11 MB)
tasks.withType<MergeSourceSetFolders>().configureEach {
    if (name.endsWith("Assets")) {
        inputs.files(lwjglRuntime)
        doLast {
            val outRoot = outputDir.get().asFile
            val lwjglJarsDir = outRoot.resolve("runtime/lwjgl/3.4.3")
            lwjglJarsDir.mkdirs()
            val tarXzFile = lwjglJarsDir.resolve("lwjgl.tar.xz")
            XZOutputStream(BufferedOutputStream(tarXzFile.outputStream()), LZMA2Options(7)).use { tarOut ->
                lwjglRuntime.files.sortedBy { it.name }.forEach { srcJar ->
                    val storedJarBytes = ByteArrayOutputStream()
                    ZipFile(srcJar).use { zf ->
                        ZipOutputStream(storedJarBytes).use { zos ->
                            val entries = zf.entries()
                            while (entries.hasMoreElements()) {
                                val entry = entries.nextElement()
                                val data = if (entry.isDirectory) ByteArray(0) else zf.getInputStream(entry).readBytes()
                                val newEntry = ZipEntry(entry.name)
                                newEntry.method = ZipEntry.STORED
                                newEntry.size = data.size.toLong()
                                newEntry.compressedSize = data.size.toLong()
                                val crc = CRC32()
                                crc.update(data)
                                newEntry.crc = crc.value
                                zos.putNextEntry(newEntry)
                                if (data.isNotEmpty()) zos.write(data)
                                zos.closeEntry()
                            }
                        }
                    }
                    val jarData = storedJarBytes.toByteArray()
                    // Write standard 512-byte POSIX ustar header
                    val header = ByteArray(512)
                    val nameBytes = srcJar.name.toByteArray(Charsets.UTF_8)
                    System.arraycopy(nameBytes, 0, header, 0, minOf(nameBytes.size, 100))
                    "0000644\u0000".toByteArray().copyInto(header, 100)
                    "0000000\u0000".toByteArray().copyInto(header, 108)
                    "0000000\u0000".toByteArray().copyInto(header, 116)
                    String.format("%011o\u0000", jarData.size).toByteArray().copyInto(header, 124)
                    "00000000000\u0000".toByteArray().copyInto(header, 136)
                    for (i in 148 until 156) header[i] = ' '.code.toByte()
                    header[156] = '0'.code.toByte()
                    "ustar\u000000".toByteArray().copyInto(header, 257)
                    val chksum = header.sumOf { it.toInt() and 0xFF }
                    String.format("%06o\u0000 ", chksum).toByteArray().copyInto(header, 148)
                    tarOut.write(header)
                    tarOut.write(jarData)
                    val pad = (512 - (jarData.size % 512)) % 512
                    if (pad > 0) tarOut.write(ByteArray(pad))
                }
                tarOut.write(ByteArray(1024)) // EOF two zero blocks
            }
            lwjglJarsDir.resolve("version").writeText("3.4.3-selfbuilt-xz1")
        }
    }
}

tasks.named("preBuild") {
    dependsOn(rootProject.tasks.named("preparePrebuiltRuntime"))
    if (enableCustomVulkanDrivers) {
        dependsOn(rootProject.tasks.named("prepareTurnipDrivers"))
    }
}
