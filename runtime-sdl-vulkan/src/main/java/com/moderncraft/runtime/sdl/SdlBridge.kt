package com.moderncraft.runtime.sdl

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import android.view.ViewGroup
import androidx.annotation.Keep
import com.moderncraft.runtime.RuntimeBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.libsdl.app.HIDDeviceManager
import org.libsdl.app.SDL
import org.libsdl.app.SDLActivity
import org.libsdl.app.SDLControllerManager
import org.libsdl.app.SDLSurface
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@Keep
object SdlBridge {
    private const val TAG = "SdlBridge"

    @JvmField
    @Volatile
    var windowWidth: Int = 1280

    @JvmField
    @Volatile
    var windowHeight: Int = 720

    private val _enabled = MutableStateFlow(false)
    val enabled = _enabled.asStateFlow()

    private val _relativeMouseMode = MutableStateFlow(false)
    val relativeMouseMode = _relativeMouseMode.asStateFlow()

    @JvmStatic
    fun isRelativeMouseMode(): Boolean = _relativeMouseMode.value

    @JvmStatic
    fun setRelativeMouseMode(enabled: Boolean) {
        _relativeMouseMode.value = enabled
    }

    @JvmStatic
    fun sendKey(androidKeycode: Int, pressed: Boolean) {
        if (!_enabled.value || androidKeycode <= 0) return
        if (pressed) {
            SDLActivity.onNativeKeyDown(androidKeycode)
        } else {
            SDLActivity.onNativeKeyUp(androidKeycode)
        }
    }

    private val mouseButtonMask = AtomicInteger(0)

    @JvmStatic
    fun sendMouseButton(buttonBit: Int, pressed: Boolean, x: Float, y: Float, relative: Boolean) {
        if (!_enabled.value) return
        val mask = mouseButtonMask.updateAndGet { cur ->
            if (pressed) cur or buttonBit else cur and buttonBit.inv()
        }
        val action = if (pressed) android.view.MotionEvent.ACTION_DOWN else android.view.MotionEvent.ACTION_UP
        SDLActivity.onNativeMouse(mask, action, x, y, relative)
    }

    @JvmStatic
    fun sendMouseMove(x: Float, y: Float, relative: Boolean) {
        if (!_enabled.value) return
        SDLActivity.onNativeMouse(mouseButtonMask.get(), android.view.MotionEvent.ACTION_MOVE, x, y, relative)
    }

    @JvmStatic
    fun showSoftKeyboard() {
        if (!_enabled.value) return
        mainHandler.post {
            SDLActivity.toggleLauncherSoftKeyboard()
        }
    }

    @Volatile
    private var jniReady = false

    @Volatile
    private var hidManager: HIDDeviceManager? = null

    @Volatile
    private var activityRef: WeakReference<Activity>? = null
    @Volatile
    private var layoutRef: WeakReference<ViewGroup>? = null
    @Volatile
    private var currentSurface: Surface? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    @JvmStatic
    fun getSdlEnabled(): Boolean = _enabled.value

    @JvmStatic
    fun setSdlEnabled(value: Boolean) {
        _enabled.value = value
    }

    @JvmStatic
    fun getSdlImeAutoShowEnabled(): Boolean = false

    @JvmStatic
    fun setNativeTextInputActive(active: Boolean): Boolean {
        if (!_enabled.value) return false
        return runCatching {
            RuntimeBridge.nativeSetTextInputActive(active)
        }.getOrElse {
            Log.w(TAG, "setNativeTextInputActive($active) failed", it)
            false
        }
    }

    @JvmStatic
    fun openLink(url: String?) {
        if (url.isNullOrBlank()) return
        val activity = activityRef?.get() ?: return
        mainHandler.post {
            runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                activity.startActivity(intent)
            }
        }
    }

    @JvmStatic
    fun prepareSurface(activity: Activity, layout: ViewGroup, surface: Surface, width: Int, height: Int) {
        windowWidth = width
        windowHeight = height
        activityRef = WeakReference(activity)
        layoutRef = WeakReference(layout)
        currentSurface = surface

        if (SDLActivity.getSDLSurface() == null) {
            SDL.initialize()
            SDL.setContext(activity)
            SDLActivity.externalInitialize(SDLSurface(activity), layout, surface)
        } else {
            SDLSurface.setNativeSurface(surface)
        }

        if (_enabled.value) {
            syncResolution(width, height)
        }
    }

    @JvmStatic
    fun updateSurfaceSize(width: Int, height: Int) {
        windowWidth = width
        windowHeight = height
        if (_enabled.value) {
            syncResolution(width, height)
        }
    }

    private fun syncResolution(width: Int, height: Int) {
        val sdlSurface = SDLActivity.getSDLSurface() ?: return
        sdlSurface.surfaceChanged()
        sdlSurface.nativeResize(width, height)
    }

    @JvmStatic
    fun onSurfaceDestroyed() {
        runCatching {
            SDLActivity.getSDLSurface()?.surfaceDestroyed()
        }.onFailure {
            Log.w(TAG, "surfaceDestroyed notification failed", it)
        }
        currentSurface = null
        SDLSurface.clearNativeSurface()
    }

    @JvmStatic
    @Synchronized
    fun setupJNI(): Boolean {
        if (!jniReady) {
            SDL.setupJNI()
            jniReady = true
            acquireHidDeviceManager()
            SDLControllerManager.pollInputDevicesSafely("jni-setup")
        }
        _enabled.value = true
        val surface = currentSurface
        if (surface != null && surface.isValid) {
            val registerTask = Runnable {
                val activity = activityRef?.get()
                val layout = layoutRef?.get()
                if (SDLActivity.getSDLSurface() == null) {
                    if (activity == null) return@Runnable
                    SDL.initialize()
                    SDL.setContext(activity)
                    SDLActivity.externalInitialize(SDLSurface(activity), layout, surface)
                } else {
                    SDLSurface.setNativeSurface(surface)
                }
                SDLActivity.getSDLSurface()?.let { sdlSurface ->
                    sdlSurface.surfaceChanged()
                    sdlSurface.nativeResize(windowWidth, windowHeight)
                }
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                registerTask.run()
            } else {
                val latch = CountDownLatch(1)
                mainHandler.post {
                    try {
                        registerTask.run()
                    } finally {
                        latch.countDown()
                    }
                }
                latch.await(2, TimeUnit.SECONDS)
            }
        }
        return true
    }

    private fun acquireHidDeviceManager() {
        if (hidManager != null) return
        val context = SDL.getContext() ?: activityRef?.get() ?: return
        runCatching {
            hidManager = HIDDeviceManager.acquire(context)
        }.onFailure {
            Log.w(TAG, "HIDDeviceManager acquire failed", it)
        }
    }

    @JvmStatic
    fun onHostPause() {
        if (!_enabled.value) return
        SDLActivity.nativeFocusChanged(false)
        SDLActivity.nativePause()
    }

    @JvmStatic
    fun onHostResume() {
        if (!_enabled.value) return
        SDLActivity.nativeResume()
        SDLActivity.nativeFocusChanged(true)
    }

    @JvmStatic
    fun teardown() {
        _enabled.value = false
        _relativeMouseMode.value = false
        mouseButtonMask.set(0)
        currentSurface = null
        SDLSurface.clearNativeSurface()
        hidManager?.let { mgr ->
            hidManager = null
            runCatching { HIDDeviceManager.release(mgr) }
        }
        activityRef = null
        layoutRef = null
        val resetTask = Runnable {
            runCatching { SDL.initialize() }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            resetTask.run()
        } else {
            mainHandler.post(resetTask)
        }
    }
}
