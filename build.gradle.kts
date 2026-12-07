import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

buildscript {
    repositories {
        mavenCentral()
    }
    dependencies {
        classpath("com.android.tools:r8:9.4.17")
        classpath("org.tukaani:xz:1.10")
        classpath("org.apache.commons:commons-compress:1.27.1")
    }
}

val preparePrebuiltRuntime by tasks.registering {
    group = "build setup"
    description = "Downloads and extracts prebuilt native .so libraries and slimmed JRE 25 from ModernCraftLauncher-Natives Releases"

    val nativesRepo = providers.gradleProperty("mcl.natives.repo").orElse("Xirren/ModernCraftLauncher-Natives")
    val nativesTag = providers.gradleProperty("mcl.natives.tag").orElse("natives-v1.0.0")
    val jre25Tag = providers.gradleProperty("mcl.jre25.tag").orElse("jre25-v1.0.0")
    val targetAbi = providers.gradleProperty("mcl.abi").orElse("arm64-v8a")
    val customBaseUrl = providers.gradleProperty("mcl.natives.baseUrl").orElse("")

    val cacheDir = layout.projectDirectory.dir(".gradle/mcl-natives")
    val jniLibsOut = layout.projectDirectory.dir("runtime-sdl-vulkan/build/prebuilt-jniLibs")
    val assetsOut = layout.projectDirectory.dir("app/build/prebuilt-assets")

    inputs.property("nativesRepo", nativesRepo)
    inputs.property("nativesTag", nativesTag)
    inputs.property("jre25Tag", jre25Tag)
    inputs.property("targetAbi", targetAbi)
    inputs.property("customBaseUrl", customBaseUrl)
    outputs.dir(jniLibsOut)
    outputs.dir(assetsOut)

    doLast {
        val repo = nativesRepo.get()
        val nTag = nativesTag.get()
        val jTag = jre25Tag.get()
        val abi = targetAbi.get()
        val customBase = customBaseUrl.get().trimEnd('/')

        val archives = listOf(
            Triple(nTag, "mcl-natives-$abi.tar.xz", if (customBase.isNotBlank()) "$customBase/mcl-natives-$abi.tar.xz" else "https://github.com/$repo/releases/download/$nTag/mcl-natives-$abi.tar.xz"),
            Triple(jTag, "mcl-jre25-$abi.tar.xz", if (customBase.isNotBlank()) "$customBase/mcl-jre25-$abi.tar.xz" else "https://github.com/$repo/releases/download/$jTag/mcl-jre25-$abi.tar.xz")
        )

        fun downloadWithRedirects(urlStr: String, dest: File) {
            if (dest.exists() && dest.length() > 0) {
                logger.lifecycle("[mcl-natives] Using cached ${dest.name}")
                return
            }
            dest.parentFile.mkdirs()
            logger.lifecycle("[mcl-natives] Downloading $urlStr ...")
            val tmp = File(dest.parentFile, "${dest.name}.tmp")
            var currentUrl = urlStr
            var redirects = 0
            while (true) {
                val conn = URI(currentUrl).toURL().openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 30_000
                conn.readTimeout = 120_000
                conn.setRequestProperty("User-Agent", "ModernCraftLauncher-Gradle")
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                        ?: error("Redirect ($code) without Location header for $currentUrl")
                    conn.disconnect()
                    currentUrl = URI(currentUrl).resolve(loc).toString()
                    if (++redirects > 10) error("Too many redirects for $urlStr")
                    continue
                }
                if (code != 200) {
                    conn.disconnect()
                    error("Failed to download $urlStr (HTTP $code)")
                }
                conn.inputStream.use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
                conn.disconnect()
                break
            }
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
        }

        val stamp = "$abi-$nTag-$jTag"
        val jniRoot = jniLibsOut.asFile
        val assetsRoot = assetsOut.asFile
        val marker = jniRoot.parentFile.resolve(".prebuilt-jniLibs.stamp")
        val assetsMarker = assetsRoot.parentFile.resolve(".prebuilt-assets.stamp")

        if (marker.exists() && assetsMarker.exists() &&
            marker.readText().trim() == stamp &&
            assetsMarker.readText().trim() == stamp &&
            jniRoot.exists() && assetsRoot.exists()
        ) {
            logger.lifecycle("[mcl-natives] Prebuilt runtime ($stamp) already extracted.")
            return@doLast
        }

        jniRoot.deleteRecursively()
        assetsRoot.deleteRecursively()
        jniRoot.mkdirs()
        assetsRoot.mkdirs()

        for ((tag, archiveName, url) in archives) {
            val cached = cacheDir.asFile.resolve("$tag/$archiveName")
            downloadWithRedirects(url, cached)

            logger.lifecycle("[mcl-natives] Extracting $archiveName ...")
            TarArchiveInputStream(XZInputStream(BufferedInputStream(cached.inputStream()))).use { tar ->
                while (true) {
                    val entry = tar.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val normalized = entry.name.removePrefix("./").replace('\\', '/')
                    val targetFile = when {
                        normalized.startsWith("jniLibs/") ->
                            jniRoot.resolve(normalized.removePrefix("jniLibs/"))
                        normalized.startsWith("assets/") ->
                            assetsRoot.resolve(normalized.removePrefix("assets/"))
                        else -> null
                    } ?: continue
                    targetFile.parentFile.mkdirs()
                    targetFile.outputStream().use { out -> tar.copyTo(out) }
                }
            }
        }

        marker.writeText(stamp)
        assetsMarker.writeText(stamp)
        logger.lifecycle("[mcl-natives] Prebuilt runtime ($stamp) ready.")
    }
}
