package com.moderncraft.launcher

import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button as AndroidButton
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog as ComposeAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.moderncraft.launcher.touch.EvdevToAndroidKeycode
import com.moderncraft.launcher.touch.FclButton
import com.moderncraft.launcher.touch.FclControllerLayout
import com.moderncraft.launcher.touch.FclLayoutLoader
import com.moderncraft.launcher.touch.TouchOverlayView
import com.moderncraft.launcher.ui.theme.MclTheme
import kotlin.math.roundToInt

/**
 * Lightweight dark-themed dialog used only when editing buttons live inside GameActivity.
 */
object ButtonPropertyEditor {
    fun show(
        context: Context,
        layout: FclControllerLayout,
        btn: FclButton,
        onChanged: () -> Unit
    ) {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 16)
        }
        val textLabel = TextView(context).apply { text = "按钮文字" }
        val textInput = EditText(context).apply {
            setText(btn.text)
            isSingleLine = true
        }
        container.addView(textLabel)
        container.addView(textInput)

        val currentCodes = (btn.pressEvent.outputKeycodes + btn.clickEvent.outputKeycodes).distinct().toMutableList()
        val keyBtn = AndroidButton(context).apply {
            fun refreshLabel() {
                val summary = if (currentCodes.isEmpty()) "无（功能按钮）"
                else currentCodes.joinToString(" + ") { EvdevToAndroidKeycode.labelForCode(it) }
                text = "绑定按键: $summary"
            }
            refreshLabel()
            setOnClickListener {
                val presets = EvdevToAndroidKeycode.PRESET_KEYS
                val labels = presets.map { it.second }.toTypedArray()
                val checked = BooleanArray(presets.size) { idx -> presets[idx].first in currentCodes }
                AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("选择绑定按键")
                    .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                        val code = presets[which].first
                        if (isChecked) {
                            if (code !in currentCodes) currentCodes.add(code)
                        } else {
                            currentCodes.remove(code)
                        }
                    }
                    .setPositiveButton("确定") { _, _ -> refreshLabel() }
                    .setNeutralButton("清空") { _, _ ->
                        currentCodes.clear()
                        refreshLabel()
                    }
                    .show()
            }
        }
        container.addView(keyBtn)

        val autoKeepBox = CheckBox(context).apply {
            text = "自动保持（点击切换按下/松开）"
            isChecked = btn.pressEvent.autoKeep
        }
        container.addView(autoKeepBox)

        val wLabel = TextView(context).apply { text = "宽度: ${btn.widthSize}" }
        val wBar = SeekBar(context).apply {
            max = 320
            progress = (btn.widthSize - 40).coerceIn(0, 320)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = p + 40
                    wLabel.text = "宽度: $v"
                    btn.widthSize = v
                    onChanged()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        container.addView(wLabel)
        container.addView(wBar)

        val hLabel = TextView(context).apply { text = "高度: ${btn.heightSize}" }
        val hBar = SeekBar(context).apply {
            max = 320
            progress = (btn.heightSize - 40).coerceIn(0, 320)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = p + 40
                    hLabel.text = "高度: $v"
                    btn.heightSize = v
                    onChanged()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        container.addView(hLabel)
        container.addView(hBar)

        val scroll = ScrollView(context).apply { addView(container) }
        AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("编辑按键: ${btn.text.ifBlank { btn.id.take(6) }}")
            .setView(scroll)
            .setPositiveButton("应用") { _, _ ->
                btn.text = textInput.text.toString()
                btn.pressEvent = btn.pressEvent.copy(
                    autoKeep = autoKeepBox.isChecked,
                    outputKeycodes = currentCodes.toList()
                )
                btn.clickEvent = btn.clickEvent.copy(outputKeycodes = emptyList())
                onChanged()
            }
            .setNeutralButton("删除") { _, _ ->
                layout.removeButton(btn.id)
                onChanged()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}

/**
 * Full-screen Material You Jetpack Compose visual control layout editor
 * for /sdcard/MCL/control/default.json.
 */
class ControlEditorActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        setContent {
            // Always use dark canvas with Material You dynamic colors so semi-transparent
            // white game controls remain crystal-clear while editing.
            MclTheme(darkTheme = true) {
                ControlEditorScreen(onExit = { finish() })
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }
}

@Composable
private fun ControlEditorScreen(onExit: () -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme

    var layout by remember { mutableStateOf(FclLayoutLoader.loadDefault(context)) }
    var overlayRef by remember { mutableStateOf<TouchOverlayView?>(null) }
    var selectedBtn by remember { mutableStateOf<FclButton?>(null) }
    var draggingBtn by remember { mutableStateOf<FclButton?>(null) }
    var dragTick by remember { mutableIntStateOf(0) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var layoutGeneration by remember { mutableIntStateOf(0) }

    fun redrawCanvas() {
        overlayRef?.selectedEditButtonId = selectedBtn?.id
        overlayRef?.invalidate()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF10131A))
            .displayCutoutPadding()
    ) {
        // 1. Live 1:1 TouchOverlayView canvas
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                TouchOverlayView(ctx, layout) {
                    // Tapping the gear button selects it just like any button or clears panel
                }.apply {
                    editMode = true
                    showEditGrid = true
                    onEditButtonTap = { btn ->
                        selectedBtn = btn
                        selectedEditButtonId = btn.id
                    }
                    onEditEmptyTap = {
                        selectedBtn = null
                        selectedEditButtonId = null
                    }
                    onEditDragChanged = { btn ->
                        draggingBtn = btn
                        dragTick++
                    }
                    overlayRef = this
                }
            },
            update = { view ->
                // Rebind if layout was reset
                if (layoutGeneration >= 0) {
                    view.updateLayout(layout)
                    view.selectedEditButtonId = selectedBtn?.id
                    view.invalidate()
                }
            }
        )

        // 2. Smart auto-side Material 3 Inspector Panel (opposite side of selected button)
        selectedBtn?.let { btn ->
            val alignSide = if (btn.xPos < 500) Alignment.CenterEnd else Alignment.CenterStart
            ButtonInspectorPanel(
                modifier = Modifier
                    .align(alignSide)
                    .padding(14.dp)
                    .width(296.dp)
                    .fillMaxHeight(0.88f),
                button = btn,
                onChanged = { redrawCanvas() },
                onDelete = {
                    layout.removeButton(btn.id)
                    selectedBtn = null
                    redrawCanvas()
                },
                onClose = {
                    selectedBtn = null
                    redrawCanvas()
                }
            )
        }

        // 3. Compact Floating Bottom-Center Pill Dock (hidden while Inspector Panel is open so they never overlap)
        val activeDrag = draggingBtn
        if (selectedBtn == null || activeDrag != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp),
                shape = CircleShape,
                color = cs.surfaceContainerHigh.copy(alpha = 0.94f),
                tonalElevation = 4.dp
            ) {
                if (activeDrag != null) {
                    // Live drag readout pill (reads dragTick to recompose smoothly)
                    @Suppress("UNUSED_EXPRESSION")
                    dragTick
                    Row(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = activeDrag.text.ifBlank { "按钮" },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.primary
                        )
                        Text(
                            text = "X ${activeDrag.xPos}   Y ${activeDrag.yPos}",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        TextButton(
                            onClick = {
                                val created = layout.addNewButton("新键", 57)
                                selectedBtn = created
                                redrawCanvas()
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("新增")
                        }

                        TextButton(
                            onClick = { showResetConfirm = true },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("重置")
                        }

                        FilledTonalButton(
                            onClick = {
                                val ok = layout.saveAll()
                                Toast.makeText(
                                    context,
                                    if (ok) "已保存" else "保存失败，请检查权限",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text("保存")
                        }

                        Spacer(Modifier.width(4.dp))

                        Button(
                            onClick = {
                                layout.saveAll()
                                onExit()
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("完成")
                        }
                    }
                }
            }
        }
    }

    if (showResetConfirm) {
        ComposeAlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("重置默认布局") },
            text = { Text("将恢复内置默认按键并覆盖 /sdcard/MCL/control/default.json，确定继续吗？") },
            confirmButton = {
                TextButton(onClick = {
                    showResetConfirm = false
                    layout = FclLayoutLoader.resetDefault(context)
                    selectedBtn = null
                    layoutGeneration++
                    redrawCanvas()
                    Toast.makeText(context, "已恢复默认布局", Toast.LENGTH_SHORT).show()
                }) {
                    Text("重置")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun ButtonInspectorPanel(
    modifier: Modifier,
    button: FclButton,
    onChanged: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var labelText by remember(button.id) { mutableStateOf(button.text) }
    var autoKeep by remember(button.id) { mutableStateOf(button.pressEvent.autoKeep) }
    var visibility by remember(button.id) { mutableStateOf(button.visibilityType) }
    var widthSize by remember(button.id) { mutableIntStateOf(button.widthSize) }
    var heightSize by remember(button.id) { mutableIntStateOf(button.heightSize) }
    var posX by remember(button.id) { mutableIntStateOf(button.xPos) }
    var posY by remember(button.id) { mutableIntStateOf(button.yPos) }
    var boundCodes by remember(button.id) {
        mutableStateOf((button.pressEvent.outputKeycodes + button.clickEvent.outputKeycodes).distinct())
    }
    var showKeyPicker by remember(button.id) { mutableStateOf(false) }

    fun syncKeycodes(codes: List<Int>) {
        boundCodes = codes
        button.pressEvent = button.pressEvent.copy(outputKeycodes = codes)
        button.clickEvent = button.clickEvent.copy(outputKeycodes = emptyList())
        onChanged()
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.96f),
        tonalElevation = 6.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "编辑「${labelText.ifBlank { "按钮" }}」",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "删除按钮",
                        tint = cs.error,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "关闭",
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Button label
                OutlinedTextField(
                    value = labelText,
                    onValueChange = {
                        labelText = it
                        button.text = it
                        onChanged()
                    },
                    label = { Text("按钮文字") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                // 2. Bound keys row
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = cs.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showKeyPicker = true }
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text("绑定按键", style = MaterialTheme.typography.labelMedium, color = cs.primary)
                        val keySummary = if (boundCodes.isEmpty()) {
                            "无（功能按钮）"
                        } else {
                            boundCodes.joinToString(" + ") { EvdevToAndroidKeycode.labelForCode(it) }
                        }
                        Text(
                            text = keySummary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // 3. autoKeep switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("自动保持", style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                        Text("点一下锁定，再点松开", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    }
                    Switch(
                        checked = autoKeep,
                        onCheckedChange = {
                            autoKeep = it
                            button.pressEvent = button.pressEvent.copy(autoKeep = it)
                            onChanged()
                        }
                    )
                }

                // 4. Visibility segmented control
                val visPairs = listOf("ALWAYS" to "始终", "IN_GAME" to "游戏内", "OUT_GAME" to "菜单")
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    visPairs.forEachIndexed { idx, (code, name) ->
                        SegmentedButton(
                            selected = visibility == code,
                            onClick = {
                                visibility = code
                                button.visibilityType = code
                                onChanged()
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = idx, count = visPairs.size),
                            icon = {}
                        ) {
                            Text(name, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                // 5. Size sliders
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("宽度", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                        Text("$widthSize", style = MaterialTheme.typography.labelMedium, color = cs.primary)
                    }
                    Slider(
                        value = widthSize.toFloat(),
                        onValueChange = {
                            val v = (it / 5f).roundToInt() * 5
                            widthSize = v
                            button.widthSize = v
                            onChanged()
                        },
                        valueRange = 40f..360f
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("高度", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                        Text("$heightSize", style = MaterialTheme.typography.labelMedium, color = cs.primary)
                    }
                    Slider(
                        value = heightSize.toFloat(),
                        onValueChange = {
                            val v = (it / 5f).roundToInt() * 5
                            heightSize = v
                            button.heightSize = v
                            onChanged()
                        },
                        valueRange = 40f..360f
                    )
                }

                // 6. Position fine nudge
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    NudgeControl(
                        modifier = Modifier.weight(1f),
                        label = "X $posX",
                        onMinus = {
                            posX = (posX - 5).coerceIn(0, 1000)
                            button.xPos = posX
                            onChanged()
                        },
                        onPlus = {
                            posX = (posX + 5).coerceIn(0, 1000)
                            button.xPos = posX
                            onChanged()
                        }
                    )
                    NudgeControl(
                        modifier = Modifier.weight(1f),
                        label = "Y $posY",
                        onMinus = {
                            posY = (posY - 5).coerceIn(0, 1000)
                            button.yPos = posY
                            onChanged()
                        },
                        onPlus = {
                            posY = (posY + 5).coerceIn(0, 1000)
                            button.yPos = posY
                            onChanged()
                        }
                    )
                }
            }
        }
    }

    if (showKeyPicker) {
        var draftCodes by remember { mutableStateOf(boundCodes.toSet()) }
        ComposeAlertDialog(
            onDismissRequest = { showKeyPicker = false },
            title = { Text("选择绑定按键") },
            text = {
                LazyColumn(modifier = Modifier.height(220.dp)) {
                    items(EvdevToAndroidKeycode.PRESET_KEYS, key = { it.first }) { (code, label) ->
                        val checked = code in draftCodes
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    draftCodes = if (checked) draftCodes - code else draftCodes + code
                                }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = {
                                    draftCodes = if (it) draftCodes + code else draftCodes - code
                                }
                            )
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    syncKeycodes(draftCodes.toList())
                    showKeyPicker = false
                }) {
                    Text("确定")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { draftCodes = emptySet() }) {
                        Text("清空")
                    }
                    TextButton(onClick = { showKeyPicker = false }) {
                        Text("取消")
                    }
                }
            }
        )
    }
}

@Composable
private fun NudgeControl(
    modifier: Modifier,
    label: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = cs.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = onMinus, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(30.dp)) {
                Text("-")
            }
            Text(label, style = MaterialTheme.typography.labelSmall, color = cs.onSurface)
            TextButton(onClick = onPlus, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(30.dp)) {
                Text("+")
            }
        }
    }
}
