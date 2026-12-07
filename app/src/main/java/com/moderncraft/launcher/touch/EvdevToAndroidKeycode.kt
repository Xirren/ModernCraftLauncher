package com.moderncraft.launcher.touch

import android.view.KeyEvent
import android.view.MotionEvent

/**
 * Maps Linux evdev keycodes (used in FCL controller JSONs) to Android KeyEvent keycodes
 * accepted by SDL3's SDLActivity.onNativeKeyDown/Up, plus pseudo mouse codes 1000..1002.
 */
object EvdevToAndroidKeycode {
    const val MOUSE_LEFT = 1000
    const val MOUSE_MIDDLE = 1001
    const val MOUSE_RIGHT = 1002

    fun isMouseCode(code: Int): Boolean = code in MOUSE_LEFT..MOUSE_RIGHT

    fun toAndroidMouseButton(code: Int): Int = when (code) {
        MOUSE_LEFT -> MotionEvent.BUTTON_PRIMARY
        MOUSE_RIGHT -> MotionEvent.BUTTON_SECONDARY
        MOUSE_MIDDLE -> MotionEvent.BUTTON_TERTIARY
        else -> 0
    }

    fun toAndroidKeycode(evdev: Int): Int = when (evdev) {
        1 -> KeyEvent.KEYCODE_ESCAPE
        2 -> KeyEvent.KEYCODE_1
        3 -> KeyEvent.KEYCODE_2
        4 -> KeyEvent.KEYCODE_3
        5 -> KeyEvent.KEYCODE_4
        6 -> KeyEvent.KEYCODE_5
        7 -> KeyEvent.KEYCODE_6
        8 -> KeyEvent.KEYCODE_7
        9 -> KeyEvent.KEYCODE_8
        10 -> KeyEvent.KEYCODE_9
        11 -> KeyEvent.KEYCODE_0
        12 -> KeyEvent.KEYCODE_MINUS
        13 -> KeyEvent.KEYCODE_EQUALS
        14 -> KeyEvent.KEYCODE_DEL
        15 -> KeyEvent.KEYCODE_TAB
        16 -> KeyEvent.KEYCODE_Q
        17 -> KeyEvent.KEYCODE_W
        18 -> KeyEvent.KEYCODE_E
        19 -> KeyEvent.KEYCODE_R
        20 -> KeyEvent.KEYCODE_T
        21 -> KeyEvent.KEYCODE_Y
        22 -> KeyEvent.KEYCODE_U
        23 -> KeyEvent.KEYCODE_I
        24 -> KeyEvent.KEYCODE_O
        25 -> KeyEvent.KEYCODE_P
        26 -> KeyEvent.KEYCODE_LEFT_BRACKET
        27 -> KeyEvent.KEYCODE_RIGHT_BRACKET
        28 -> KeyEvent.KEYCODE_ENTER
        29 -> KeyEvent.KEYCODE_CTRL_LEFT
        30 -> KeyEvent.KEYCODE_A
        31 -> KeyEvent.KEYCODE_S
        32 -> KeyEvent.KEYCODE_D
        33 -> KeyEvent.KEYCODE_F
        34 -> KeyEvent.KEYCODE_G
        35 -> KeyEvent.KEYCODE_H
        36 -> KeyEvent.KEYCODE_J
        37 -> KeyEvent.KEYCODE_K
        38 -> KeyEvent.KEYCODE_L
        39 -> KeyEvent.KEYCODE_SEMICOLON
        40 -> KeyEvent.KEYCODE_APOSTROPHE
        41 -> KeyEvent.KEYCODE_GRAVE
        42 -> KeyEvent.KEYCODE_SHIFT_LEFT
        43 -> KeyEvent.KEYCODE_BACKSLASH
        44 -> KeyEvent.KEYCODE_Z
        45 -> KeyEvent.KEYCODE_X
        46 -> KeyEvent.KEYCODE_C
        47 -> KeyEvent.KEYCODE_V
        48 -> KeyEvent.KEYCODE_B
        49 -> KeyEvent.KEYCODE_N
        50 -> KeyEvent.KEYCODE_M
        51 -> KeyEvent.KEYCODE_COMMA
        52 -> KeyEvent.KEYCODE_PERIOD
        53 -> KeyEvent.KEYCODE_SLASH
        54 -> KeyEvent.KEYCODE_SHIFT_RIGHT
        56 -> KeyEvent.KEYCODE_ALT_LEFT
        57 -> KeyEvent.KEYCODE_SPACE
        58 -> KeyEvent.KEYCODE_CAPS_LOCK
        59 -> KeyEvent.KEYCODE_F1
        60 -> KeyEvent.KEYCODE_F2
        61 -> KeyEvent.KEYCODE_F3
        62 -> KeyEvent.KEYCODE_F4
        63 -> KeyEvent.KEYCODE_F5
        64 -> KeyEvent.KEYCODE_F6
        65 -> KeyEvent.KEYCODE_F7
        66 -> KeyEvent.KEYCODE_F8
        67 -> KeyEvent.KEYCODE_F9
        68 -> KeyEvent.KEYCODE_F10
        87 -> KeyEvent.KEYCODE_F11
        88 -> KeyEvent.KEYCODE_F12
        97 -> KeyEvent.KEYCODE_CTRL_RIGHT
        100 -> KeyEvent.KEYCODE_ALT_RIGHT
        102 -> KeyEvent.KEYCODE_MOVE_HOME
        103 -> KeyEvent.KEYCODE_DPAD_UP
        104 -> KeyEvent.KEYCODE_PAGE_UP
        105 -> KeyEvent.KEYCODE_DPAD_LEFT
        106 -> KeyEvent.KEYCODE_DPAD_RIGHT
        107 -> KeyEvent.KEYCODE_MOVE_END
        108 -> KeyEvent.KEYCODE_DPAD_DOWN
        109 -> KeyEvent.KEYCODE_PAGE_DOWN
        110 -> KeyEvent.KEYCODE_INSERT
        111 -> KeyEvent.KEYCODE_FORWARD_DEL
        else -> KeyEvent.KEYCODE_UNKNOWN
    }

    val PRESET_KEYS: List<Pair<Int, String>> = listOf(
        1000 to "鼠标左键 (PRI)",
        1002 to "鼠标右键 (SEC)",
        1001 to "鼠标中键 (MID)",
        17 to "W (前进)",
        31 to "S (后退)",
        30 to "A (左移)",
        32 to "D (右移)",
        57 to "Space (跳跃)",
        42 to "Left Shift (潜行)",
        29 to "Left Ctrl (疾跑)",
        18 to "E (背包)",
        16 to "Q (丢弃)",
        33 to "F (副手切换)",
        20 to "T (聊天)",
        15 to "Tab (玩家列表)",
        1 to "Esc (暂停/返回)",
        61 to "F3 (调试)",
        63 to "F5 (切换视角)",
        59 to "F1 (隐藏HUD)",
        60 to "F2 (截图)",
        2 to "1 (快捷栏1)",
        3 to "2 (快捷栏2)",
        4 to "3 (快捷栏3)",
        5 to "4 (快捷栏4)",
        6 to "5 (快捷栏5)",
        7 to "6 (快捷栏6)",
        8 to "7 (快捷栏7)",
        9 to "8 (快捷栏8)",
        10 to "9 (快捷栏9)",
        103 to "方向键 ↑ (Up)",
        108 to "方向键 ↓ (Down)",
        105 to "方向键 ← (Left)",
        106 to "方向键 → (Right)",
        48 to "B",
        35 to "H",
        46 to "C",
        45 to "X",
        44 to "Z",
        47 to "V",
        34 to "G",
        19 to "R",
        28 to "Enter (回车)",
        14 to "Backspace (退格)"
    )

    fun labelForCode(code: Int): String {
        PRESET_KEYS.firstOrNull { it.first == code }?.let { return it.second }
        return "键码 $code"
    }
}
