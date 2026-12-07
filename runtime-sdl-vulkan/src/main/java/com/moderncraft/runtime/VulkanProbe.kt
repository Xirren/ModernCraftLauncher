package com.moderncraft.runtime

data class VulkanCapabilities(
    val supported: Boolean,
    val apiVersion: Int,
    val needsVkShim: Boolean
) {
    val major: Int get() = (apiVersion ushr 22) and 0x7F
    val minor: Int get() = (apiVersion ushr 12) and 0x3FF
    val patch: Int get() = apiVersion and 0xFFF

    val versionString: String
        get() = if (supported) "$major.$minor.$patch" else "Unavailable"
}

object VulkanProbe {
    init {
        System.loadLibrary("vulkan_checker")
    }

    @JvmStatic
    private external fun nativeProbe(): Long

    fun probe(): VulkanCapabilities {
        val raw = runCatching { nativeProbe() }.getOrDefault(0L)
        val flags = (raw and 0xFFFFFFFFL).toInt()
        val apiVersion = (raw ushr 32).toInt()
        val supported = (flags and 1) != 0
        val needsShim = (flags and 2) != 0
        return VulkanCapabilities(
            supported = supported,
            apiVersion = apiVersion,
            needsVkShim = needsShim
        )
    }
}
