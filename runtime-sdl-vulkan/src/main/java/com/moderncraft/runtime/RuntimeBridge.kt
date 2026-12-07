package com.moderncraft.runtime

import android.util.Log
import androidx.annotation.Keep
import com.moderncraft.runtime.sdl.SdlBridge

@Keep
class RuntimeBridge(
    private val onLogLine: (String) -> Unit,
    private val onExitCallback: (Int) -> Unit
) {
    companion object {
        private const val TAG = "RuntimeBridge"
        private const val NOTIF_TYPE_SDL = 1
        private const val ACTION_INIT_LAUNCHER_INTEGRATION = 1
        private const val ACTION_SET_RELATIVE_MOUSE = 2

        init {
            System.loadLibrary("mcl_runtime")
        }

        @JvmStatic
        external fun nativeSetEnv(key: String, value: String)

        @JvmStatic
        external fun nativeChdir(path: String): Int

        @JvmStatic
        external fun nativeDlopen(name: String): Long

        @JvmStatic
        external fun nativeSetLdLibraryPath(path: String)

        @JvmStatic
        external fun nativeInitializeHooks()

        @JvmStatic
        external fun nativePrepareVulkanLoader(): Boolean

        @JvmStatic
        external fun nativeSetTextInputActive(active: Boolean): Boolean

        @Keep
        @JvmStatic
        fun onNativeNotify(type: Int, actions: IntArray): Boolean {
            val isSdl = (type == 0 || type == NOTIF_TYPE_SDL)
            if (!isSdl) return false

            if (actions.size >= 2 && actions[0] == ACTION_SET_RELATIVE_MOUSE) {
                SdlBridge.setRelativeMouseMode(actions[1] != 0)
                return true
            }

            val isInit = actions.isEmpty() || actions[0] == 0 || actions[0] == ACTION_INIT_LAUNCHER_INTEGRATION
            if (isInit) {
                return try {
                    System.loadLibrary("SDL3")
                    SdlBridge.setupJNI()
                    true
                } catch (t: Throwable) {
                    Log.e(TAG, "Failed to initialize SDL3 launcher integration", t)
                    false
                }
            }
            return false
        }
    }

    external fun nativeRedirectStdio(): Int
    external fun nativeSetupExitTrap()

    @Keep
    fun onNativeLog(text: String) {
        onLogLine(text)
    }

    @Keep
    fun onNativeExit(code: Int) {
        onExitCallback(code)
    }
}
