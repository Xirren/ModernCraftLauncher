package com.moderncraft.launcher.touch

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.moderncraft.runtime.sdl.SdlBridge
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Lightweight pure-SDL3 touch overlay supporting FCL controller layouts (e.g. 916.json),
 * multi-touch buttons, background look/tap touchpad, and live drag-to-reposition edit mode.
 */
class TouchOverlayView(
    context: Context,
    private var layout: FclControllerLayout,
    private val onOpenMenu: () -> Unit
) : View(context) {

    fun updateLayout(newLayout: FclControllerLayout) {
        if (layout === newLayout) return
        releaseAllInputs()
        layout = newLayout
        rects.clear()
        invalidate()
    }

    var editMode: Boolean = false
        set(value) {
            field = value
            if (value) releaseAllButtons()
            invalidate()
        }

    var forceTouchMouseMode: Boolean = false
        set(value) {
            field = value
            if (value && cursorX < 0f && width > 0 && height > 0) {
                cursorX = width / 2f
                cursorY = height / 2f
                SdlBridge.sendMouseMove(cursorX, cursorY, false)
            }
            invalidate()
        }

    // Virtual cursor position (visible when forceTouchMouseMode is active outside relative camera mode)
    private var cursorX: Float = -1f
    private var cursorY: Float = -1f
    private val cursorPath = Path()
    private val cursorFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val cursorStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.BLACK
        strokeWidth = dp(1.5f)
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val editBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x55FFFFFF
        strokeWidth = dp(1f)
    }
    private val editSelectedBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFFFFFFF.toInt()
        strokeWidth = dp(2f)
    }
    private val editSelectedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x2690CAF9
    }
    private val editGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x12FFFFFF
        strokeWidth = dp(0.75f)
    }

    private val rects = HashMap<String, RectF>()
    private val activeButtonByPointer = HashMap<Int, FclButton>()
    private val toggledKeepButtons = HashSet<String>()
    private val uiHandler = Handler(Looper.getMainLooper())

    var selectedEditButtonId: String? = null
        set(value) {
            field = value
            invalidate()
        }
    var showEditGrid: Boolean = false
    var onEditButtonTap: ((FclButton) -> Unit)? = null
    var onEditEmptyTap: (() -> Unit)? = null
    var onEditDragChanged: ((FclButton?) -> Unit)? = null

    // Edit-mode drag tracking
    private var editingButton: FclButton? = null
    private var editDragOffsetX = 0f
    private var editDragOffsetY = 0f
    private var editDownX = 0f
    private var editDownY = 0f
    private var editDragged = false

    // Background touchpad tracking (camera look in-game, direct tap in menus)
    private enum class TouchpadMode { RELATIVE, VIRTUAL_CURSOR, DIRECT_ABSOLUTE }
    private var touchpadDownMode: TouchpadMode? = null
    private var touchpadPointerId: Int = MotionEvent.INVALID_POINTER_ID
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var touchpadMoved = false
    private var longPressMining = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val longPressRunnable = Runnable {
        if (touchpadPointerId != MotionEvent.INVALID_POINTER_ID && !touchpadMoved && SdlBridge.isRelativeMouseMode()) {
            longPressMining = true
            SdlBridge.sendMouseButton(MotionEvent.BUTTON_PRIMARY, true, 0f, 0f, true)
        }
    }

    private fun dp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private fun computeButtonRect(btn: FclButton, sw: Float, sh: Float): RectF {
        val bw = if (btn.sizeType == "ABSOLUTE") {
            dp(btn.absWidth.toFloat())
        } else {
            val ref = if (btn.widthRef == "SCREEN_WIDTH") sw else sh
            ref * (btn.widthSize / 1000f)
        }
        val bh = if (btn.sizeType == "ABSOLUTE") {
            dp(btn.absHeight.toFloat())
        } else {
            val ref = if (btn.heightRef == "SCREEN_WIDTH") sw else sh
            ref * (btn.heightSize / 1000f)
        }
        val left = ((sw - bw) * (btn.xPos / 1000f)).roundToInt().toFloat()
        val top = ((sh - bh) * (btn.yPos / 1000f)).roundToInt().toFloat()
        val right = (left + bw).roundToInt().toFloat()
        val bottom = (top + bh).roundToInt().toFloat()
        return RectF(left, top, right, bottom)
    }

    private fun visibleButtons(): List<FclButton> {
        val inGame = SdlBridge.isRelativeMouseMode()
        return layout.groups
            .filter { it.visible || editMode }
            .flatMap { it.buttons }
            .filter { btn ->
                editMode || when (btn.visibilityType) {
                    "IN_GAME" -> inGame
                    "OUT_GAME" -> !inGame
                    else -> true
                }
            }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val sw = width.toFloat()
        val sh = height.toFloat()
        if (sw <= 0f || sh <= 0f) return

        rects.clear()
        val pressedIds = activeButtonByPointer.values.map { it.id }.toSet()

        if (editMode && showEditGrid) {
            val step = dp(32f)
            var gx = step
            while (gx < sw) {
                canvas.drawLine(gx, 0f, gx, sh, editGridPaint)
                gx += step
            }
            var gy = step
            while (gy < sh) {
                canvas.drawLine(0f, gy, sw, gy, editGridPaint)
                gy += step
            }
        }

        for (btn in visibleButtons()) {
            val rect = computeButtonRect(btn, sw, sh)
            rects[btn.id] = rect

            val style = layout.styles[btn.styleName] ?: FclButtonStyle("Default")
            val isPressed = btn.id in pressedIds ||
                btn.id in toggledKeepButtons ||
                (btn.pressEvent.switchMouseMode && forceTouchMouseMode)

            val fill = if (isPressed) style.fillColorPressed else style.fillColor
            val stroke = if (isPressed) style.strokeColorPressed else style.strokeColor
            val strokeW = if (isPressed) style.strokeWidthPressed else style.strokeWidth
            val radius = (if (isPressed) style.cornerRadiusPressed else style.cornerRadius) / 10f
            val txtColor = if (isPressed) style.textColorPressed else style.textColor

            if (fill != 0) {
                fillPaint.color = fill
                canvas.drawRoundRect(rect, dp(radius), dp(radius), fillPaint)
            }
            if (stroke != 0 && strokeW > 0) {
                strokePaint.color = stroke
                strokePaint.strokeWidth = dp(strokeW / 10f)
                canvas.drawRoundRect(rect, dp(radius), dp(radius), strokePaint)
            }
            if (editMode) {
                val isSelected = btn.id == selectedEditButtonId || btn.id == editingButton?.id
                if (isSelected) {
                    canvas.drawRoundRect(rect, dp(radius), dp(radius), editSelectedFillPaint)
                    canvas.drawRoundRect(rect, dp(radius), dp(radius), editSelectedBorderPaint)
                } else {
                    canvas.drawRoundRect(rect, dp(radius), dp(radius), editBorderPaint)
                }
            }

            if (btn.text.isNotEmpty()) {
                textPaint.color = if (txtColor == 0) Color.WHITE else txtColor
                textPaint.textSize = sp(style.textSize.coerceAtLeast(10f))
                val fm = textPaint.fontMetrics
                val baseline = rect.centerY() - (fm.ascent + fm.descent) / 2f
                canvas.drawText(btn.text, rect.centerX(), baseline, textPaint)
            }
        }

        if (!editMode && forceTouchMouseMode && !SdlBridge.isRelativeMouseMode()) {
            drawVirtualCursor(canvas, sw, sh)
        }
    }

    private fun drawVirtualCursor(canvas: Canvas, sw: Float, sh: Float) {
        if (cursorX < 0f || cursorY < 0f) {
            cursorX = sw / 2f
            cursorY = sh / 2f
        }
        val s = dp(22f)
        cursorPath.reset()
        cursorPath.moveTo(cursorX, cursorY)
        cursorPath.lineTo(cursorX, cursorY + s)
        cursorPath.lineTo(cursorX + s * 0.34f, cursorY + s * 0.72f)
        cursorPath.lineTo(cursorX + s * 0.56f, cursorY + s * 1.12f)
        cursorPath.lineTo(cursorX + s * 0.74f, cursorY + s * 1.02f)
        cursorPath.lineTo(cursorX + s * 0.52f, cursorY + s * 0.64f)
        cursorPath.lineTo(cursorX + s * 0.84f, cursorY + s * 0.62f)
        cursorPath.close()
        canvas.drawPath(cursorPath, cursorFillPaint)
        canvas.drawPath(cursorPath, cursorStrokePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (editMode) return handleEditTouch(event)

        val action = event.actionMasked
        val idx = event.actionIndex
        val pointerId = event.getPointerId(idx)

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val x = event.getX(idx)
                val y = event.getY(idx)
                val hit = findButtonAt(x, y)
                if (hit != null) {
                    activeButtonByPointer[pointerId] = hit
                    onButtonDown(hit)
                    invalidate()
                } else if (touchpadPointerId == MotionEvent.INVALID_POINTER_ID) {
                    touchpadPointerId = pointerId
                    touchDownX = x
                    touchDownY = y
                    lastTouchX = x
                    lastTouchY = y
                    touchpadMoved = false
                    longPressMining = false

                    if (!SdlBridge.isRelativeMouseMode() && !forceTouchMouseMode) {
                        // Menu/GUI mode: direct absolute cursor move + left button down
                        touchpadDownMode = TouchpadMode.DIRECT_ABSOLUTE
                        SdlBridge.sendMouseMove(x, y, false)
                        SdlBridge.sendMouseButton(MotionEvent.BUTTON_PRIMARY, true, x, y, false)
                    } else {
                        touchpadDownMode = if (SdlBridge.isRelativeMouseMode()) {
                            TouchpadMode.RELATIVE
                        } else {
                            TouchpadMode.VIRTUAL_CURSOR
                        }
                        uiHandler.postDelayed(longPressRunnable, 350L)
                    }
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (touchpadPointerId != MotionEvent.INVALID_POINTER_ID) {
                    val tpIdx = event.findPointerIndex(touchpadPointerId)
                    if (tpIdx >= 0) {
                        val x = event.getX(tpIdx)
                        val y = event.getY(tpIdx)
                        val dx = x - lastTouchX
                        val dy = y - lastTouchY
                        lastTouchX = x
                        lastTouchY = y

                        if (!touchpadMoved && hypot((x - touchDownX).toDouble(), (y - touchDownY).toDouble()) > touchSlop) {
                            touchpadMoved = true
                            uiHandler.removeCallbacks(longPressRunnable)
                        }

                        when (touchpadDownMode) {
                            TouchpadMode.RELATIVE -> {
                                SdlBridge.sendMouseMove(dx * 1.2f, dy * 1.2f, true)
                            }
                            TouchpadMode.VIRTUAL_CURSOR -> {
                                if (cursorX < 0f || cursorY < 0f) {
                                    cursorX = width / 2f
                                    cursorY = height / 2f
                                }
                                cursorX = (cursorX + dx * 1.3f).coerceIn(0f, width.toFloat())
                                cursorY = (cursorY + dy * 1.3f).coerceIn(0f, height.toFloat())
                                SdlBridge.sendMouseMove(cursorX, cursorY, false)
                                invalidate()
                            }
                            TouchpadMode.DIRECT_ABSOLUTE, null -> {
                                SdlBridge.sendMouseMove(x, y, false)
                            }
                        }
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val btn = activeButtonByPointer.remove(pointerId)
                if (btn != null) {
                    onButtonUp(btn)
                    invalidate()
                } else if (pointerId == touchpadPointerId) {
                    uiHandler.removeCallbacks(longPressRunnable)
                    val x = event.getX(idx)
                    val y = event.getY(idx)
                    when (touchpadDownMode) {
                        TouchpadMode.RELATIVE -> {
                            if (longPressMining) {
                                SdlBridge.sendMouseButton(MotionEvent.BUTTON_PRIMARY, false, 0f, 0f, true)
                            } else if (!touchpadMoved) {
                                // Short tap in-game = right click (use / place block)
                                SdlBridge.sendMouseButton(MotionEvent.BUTTON_SECONDARY, true, 0f, 0f, true)
                                scheduleDelayedRelease(40L) {
                                    SdlBridge.sendMouseButton(MotionEvent.BUTTON_SECONDARY, false, 0f, 0f, true)
                                }
                            }
                        }
                        TouchpadMode.VIRTUAL_CURSOR -> {
                            if (!touchpadMoved) {
                                // Short tap in virtual-cursor mode = left click at virtual cursor
                                val cx = if (cursorX >= 0f) cursorX else width / 2f
                                val cy = if (cursorY >= 0f) cursorY else height / 2f
                                SdlBridge.sendMouseButton(MotionEvent.BUTTON_PRIMARY, true, cx, cy, false)
                                scheduleDelayedRelease(40L) {
                                    SdlBridge.sendMouseButton(MotionEvent.BUTTON_PRIMARY, false, cx, cy, false)
                                }
                            }
                        }
                        TouchpadMode.DIRECT_ABSOLUTE, null -> {
                            SdlBridge.sendMouseButton(MotionEvent.BUTTON_PRIMARY, false, x, y, false)
                        }
                    }
                    longPressMining = false
                    touchpadDownMode = null
                    touchpadPointerId = MotionEvent.INVALID_POINTER_ID
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                releaseAllInputs()
            }
        }
        return true
    }

    private val pendingReleaseRunnables = mutableListOf<Runnable>()

    private fun scheduleDelayedRelease(delayMs: Long, action: () -> Unit) {
        lateinit var runnable: Runnable
        runnable = Runnable {
            pendingReleaseRunnables.remove(runnable)
            action()
        }
        pendingReleaseRunnables += runnable
        uiHandler.postDelayed(runnable, delayMs)
    }

    fun releaseAllInputs() {
        uiHandler.removeCallbacks(longPressRunnable)
        val pending = pendingReleaseRunnables.toList()
        pendingReleaseRunnables.clear()
        for (r in pending) {
            uiHandler.removeCallbacks(r)
            r.run()
        }
        uiHandler.removeCallbacksAndMessages(null)
        releaseAllButtons()
        if (touchpadPointerId != MotionEvent.INVALID_POINTER_ID) {
            if (longPressMining) {
                SdlBridge.sendMouseButton(MotionEvent.BUTTON_PRIMARY, false, 0f, 0f, true)
            } else if (touchpadDownMode == TouchpadMode.DIRECT_ABSOLUTE) {
                SdlBridge.sendMouseButton(MotionEvent.BUTTON_PRIMARY, false, lastTouchX, lastTouchY, false)
            }
            longPressMining = false
            touchpadDownMode = null
            touchpadPointerId = MotionEvent.INVALID_POINTER_ID
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        releaseAllInputs()
        super.onDetachedFromWindow()
    }

    private fun handleEditTouch(event: MotionEvent): Boolean {
        val sw = width.toFloat().coerceAtLeast(1f)
        val sh = height.toFloat().coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = findButtonAt(event.x, event.y)
                if (hit != null && hit.pressEvent.openMenu) {
                    onOpenMenu()
                    return true
                }
                editingButton = hit
                editDownX = event.x
                editDownY = event.y
                editDragged = false
                if (hit != null) {
                    val r = rects[hit.id] ?: return true
                    editDragOffsetX = event.x - r.left
                    editDragOffsetY = event.y - r.top
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val btn = editingButton ?: return true
                if (!editDragged && hypot(event.x - editDownX, event.y - editDownY) > touchSlop) {
                    editDragged = true
                }
                if (!editDragged) return true
                val r = rects[btn.id] ?: return true
                val bw = r.width()
                val bh = r.height()
                val newLeft = (event.x - editDragOffsetX).coerceIn(0f, (sw - bw).coerceAtLeast(1f))
                val newTop = (event.y - editDragOffsetY).coerceIn(0f, (sh - bh).coerceAtLeast(1f))
                btn.xPos = if (sw > bw) ((newLeft / (sw - bw)) * 1000f).roundToInt().coerceIn(0, 1000) else 0
                btn.yPos = if (sh > bh) ((newTop / (sh - bh)) * 1000f).roundToInt().coerceIn(0, 1000) else 0
                onEditDragChanged?.invoke(btn)
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val btn = editingButton
                editingButton = null
                onEditDragChanged?.invoke(null)
                if (btn != null && !editDragged) {
                    selectedEditButtonId = btn.id
                    onEditButtonTap?.invoke(btn)
                } else if (btn == null && !editDragged) {
                    selectedEditButtonId = null
                    onEditEmptyTap?.invoke()
                }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                editingButton = null
                onEditDragChanged?.invoke(null)
                invalidate()
            }
        }
        return true
    }

    private fun findButtonAt(x: Float, y: Float): FclButton? {
        val list = visibleButtons()
        for (i in list.indices.reversed()) {
            val btn = list[i]
            val r = rects[btn.id] ?: continue
            if (r.contains(x, y)) return btn
        }
        return null
    }

    private fun onButtonDown(btn: FclButton) {
        val ev = btn.pressEvent
        if (ev.openMenu) {
            onOpenMenu()
            return
        }
        if (ev.input) {
            SdlBridge.showSoftKeyboard()
            return
        }
        if (ev.switchMouseMode) {
            forceTouchMouseMode = !forceTouchMouseMode
            return
        }
        if (btn.text == "GUI" && ev.outputKeycodes.isEmpty()) {
            toggleNormalGroupVisibility()
            return
        }
        if (ev.bindViewGroups.isNotEmpty()) {
            toggleBoundGroups(ev.bindViewGroups)
        }

        if (ev.autoKeep) {
            val nowKept = if (toggledKeepButtons.contains(btn.id)) {
                toggledKeepButtons.remove(btn.id)
                false
            } else {
                toggledKeepButtons.add(btn.id)
                true
            }
            dispatchCodes(ev.outputKeycodes, nowKept)
        } else {
            dispatchCodes(ev.outputKeycodes, true)
        }
    }

    private fun onButtonUp(btn: FclButton) {
        val ev = btn.pressEvent
        if (!ev.autoKeep && ev.outputKeycodes.isNotEmpty()) {
            dispatchCodes(ev.outputKeycodes, false)
        }
        if (btn.clickEvent.outputKeycodes.isNotEmpty()) {
            dispatchCodes(btn.clickEvent.outputKeycodes, true)
            scheduleDelayedRelease(40L) {
                dispatchCodes(btn.clickEvent.outputKeycodes, false)
            }
        }
        if (btn.clickEvent.bindViewGroups.isNotEmpty()) {
            toggleBoundGroups(btn.clickEvent.bindViewGroups)
        }
    }

    private fun dispatchCodes(codes: List<Int>, pressed: Boolean) {
        for (code in codes) {
            if (EvdevToAndroidKeycode.isMouseCode(code)) {
                val mouseBtn = EvdevToAndroidKeycode.toAndroidMouseButton(code)
                val rel = SdlBridge.isRelativeMouseMode()
                val mx = if (!rel && forceTouchMouseMode && cursorX >= 0f) cursorX else 0f
                val my = if (!rel && forceTouchMouseMode && cursorY >= 0f) cursorY else 0f
                SdlBridge.sendMouseButton(mouseBtn, pressed, mx, my, rel)
            } else {
                val androidKey = EvdevToAndroidKeycode.toAndroidKeycode(code)
                SdlBridge.sendKey(androidKey, pressed)
            }
        }
    }

    private fun toggleNormalGroupVisibility() {
        layout.groups.filter { it.name != "_SPECIAL" }.forEach { it.visible = !it.visible }
        invalidate()
    }

    private fun toggleBoundGroups(ids: List<String>) {
        layout.groups.filter { it.id in ids }.forEach { it.visible = !it.visible }
        invalidate()
    }

    private fun releaseAllButtons() {
        for (btn in activeButtonByPointer.values) {
            if (!btn.pressEvent.autoKeep) {
                dispatchCodes(btn.pressEvent.outputKeycodes, false)
            }
        }
        activeButtonByPointer.clear()
        for (id in toggledKeepButtons.toList()) {
            val btn = layout.groups.flatMap { it.buttons }.find { it.id == id }
            if (btn != null) dispatchCodes(btn.pressEvent.outputKeycodes, false)
        }
        toggledKeepButtons.clear()
    }
}
