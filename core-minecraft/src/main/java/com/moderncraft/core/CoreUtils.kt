package com.moderncraft.core

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal object CoreFileUtils {
    inline fun writeFileAtomically(target: File, write: (File) -> Unit) {
        val parent = target.parentFile ?: File(".")
        parent.mkdirs()
        val prefix = ".${target.name}".let { if (it.length < 3) "${it}___" else it }.take(48)
        val tmp = File.createTempFile(prefix, ".tmp", parent)
        try {
            write(tmp)
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    fun copyFileAtomically(source: File, target: File) {
        writeFileAtomically(target) { tmp ->
            source.inputStream().use { inp ->
                FileOutputStream(tmp).use { out ->
                    inp.copyTo(out)
                }
            }
        }
    }

    fun resolveSafeChild(baseDir: File, relativePath: String): File {
        require(relativePath.isNotBlank() && !File(relativePath).isAbsolute) {
            "检测到非法相对路径: $relativePath"
        }
        val baseCanonical = baseDir.canonicalFile
        val target = File(baseCanonical, relativePath).canonicalFile
        val basePrefix = baseCanonical.path.let {
            if (it.endsWith(File.separator)) it else it + File.separator
        }
        require(target.path.startsWith(basePrefix)) {
            "检测到越界路径: $relativePath"
        }
        return target
    }
}

internal inline fun <T> runCatchingCancellable(block: () -> T): Result<T> {
    return try {
        Result.success(block())
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }
}

internal fun JsonObject.objOrNull(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.arrOrNull(key: String): JsonArray? = this[key] as? JsonArray
internal fun JsonObject.strOrNull(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.intOrNull(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.longOrNull(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.boolOrNull(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
