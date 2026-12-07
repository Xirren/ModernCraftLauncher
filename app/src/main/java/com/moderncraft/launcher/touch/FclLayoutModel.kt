package com.moderncraft.launcher.touch

import android.content.Context
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class FclButtonStyle(
    val name: String,
    val textColor: Int = -1,
    val textSize: Float = 12f,
    val strokeColor: Int = 0xFF444444.toInt(),
    val strokeWidth: Int = 0,
    val cornerRadius: Int = 0,
    val fillColor: Int = 0x4D000000,
    val textColorPressed: Int = 0xFF000000.toInt(),
    val strokeColorPressed: Int = 0xFF000000.toInt(),
    val strokeWidthPressed: Int = 10,
    val cornerRadiusPressed: Int = 0,
    val fillColorPressed: Int = 0x4DCCCCCC
)

data class FclButtonEventAction(
    val autoKeep: Boolean = false,
    val openMenu: Boolean = false,
    val switchMouseMode: Boolean = false,
    val input: Boolean = false,
    val outputKeycodes: List<Int> = emptyList(),
    val bindViewGroups: List<String> = emptyList()
)

data class FclButton(
    val id: String,
    val groupId: String,
    var text: String,
    val styleName: String,
    var visibilityType: String,
    var xPos: Int,
    var yPos: Int,
    val sizeType: String,
    val absWidth: Int,
    val absHeight: Int,
    val widthRef: String,
    var widthSize: Int,
    val heightRef: String,
    var heightSize: Int,
    var pressEvent: FclButtonEventAction,
    var clickEvent: FclButtonEventAction
)

data class FclViewGroup(
    val id: String,
    val name: String,
    var visible: Boolean,
    val buttons: MutableList<FclButton>
)

data class FclControllerLayout(
    val name: String,
    val sourceFile: File?,
    val rawJson: JSONObject,
    val styles: Map<String, FclButtonStyle>,
    val groups: MutableList<FclViewGroup>
) {
    fun addNewButton(
        text: String = "新按钮",
        keycode: Int = 57
    ): FclButton {
        val viewGroups = rawJson.optJSONArray("viewGroups")
            ?: JSONArray().also { rawJson.put("viewGroups", it) }
        val targetGroup = groups.firstOrNull { it.name != "_SPECIAL" }
            ?: groups.firstOrNull()
            ?: FclViewGroup(
                id = java.util.UUID.randomUUID().toString(),
                name = "Default",
                visible = true,
                buttons = mutableListOf()
            ).also { created ->
                groups += created
                viewGroups.put(
                    JSONObject().apply {
                        put("id", created.id)
                        put("name", created.name)
                        put("visibility", "VISIBLE")
                        put("viewData", JSONObject().put("buttonList", JSONArray()))
                    }
                )
            }
        val id = java.util.UUID.randomUUID().toString()
        val styleName = styles.keys.firstOrNull { !it.contains("menu", ignoreCase = true) }
            ?: styles.keys.firstOrNull()
            ?: "Default"
        val btn = FclButton(
            id = id,
            groupId = targetGroup.id,
            text = text,
            styleName = styleName,
            visibilityType = "ALWAYS",
            xPos = 500,
            yPos = 500,
            sizeType = "PERCENTAGE",
            absWidth = 50,
            absHeight = 50,
            widthRef = "SCREEN_HEIGHT",
            widthSize = 140,
            heightRef = "SCREEN_HEIGHT",
            heightSize = 110,
            pressEvent = FclButtonEventAction(outputKeycodes = listOf(keycode)),
            clickEvent = FclButtonEventAction()
        )
        targetGroup.buttons += btn

        for (i in 0 until viewGroups.length()) {
            val gObj = viewGroups.getJSONObject(i)
            if (gObj.optString("id") == targetGroup.id) {
                val viewData = gObj.optJSONObject("viewData") ?: JSONObject().also { gObj.put("viewData", it) }
                val btnList = viewData.optJSONArray("buttonList") ?: JSONArray().also { viewData.put("buttonList", it) }
                btnList.put(buildButtonJson(btn))
                break
            }
        }
        return btn
    }

    fun removeButton(buttonId: String): Boolean {
        var removed = false
        for (g in groups) {
            if (g.buttons.removeAll { it.id == buttonId }) removed = true
        }
        val viewGroups = rawJson.optJSONArray("viewGroups") ?: JSONArray()
        for (i in 0 until viewGroups.length()) {
            val btnList = viewGroups.getJSONObject(i)
                .optJSONObject("viewData")?.optJSONArray("buttonList") ?: continue
            val kept = JSONArray()
            for (j in 0 until btnList.length()) {
                val bObj = btnList.getJSONObject(j)
                if (bObj.optString("id") != buttonId) kept.put(bObj)
            }
            viewGroups.getJSONObject(i).optJSONObject("viewData")?.put("buttonList", kept)
        }
        return removed
    }

    fun savePositions(): Boolean = saveAll()

    fun saveAll(): Boolean {
        val target = sourceFile ?: return false
        return runCatching {
            val btnMap = groups.flatMap { it.buttons }.associateBy { it.id }
            val viewGroups = rawJson.optJSONArray("viewGroups") ?: JSONArray()
            for (i in 0 until viewGroups.length()) {
                val gObj = viewGroups.getJSONObject(i)
                val btnList = gObj.optJSONObject("viewData")?.optJSONArray("buttonList") ?: continue
                for (j in 0 until btnList.length()) {
                    val bObj = btnList.getJSONObject(j)
                    val btn = btnMap[bObj.optString("id")] ?: continue
                    bObj.put("text", btn.text)
                    bObj.optJSONObject("baseInfo")?.apply {
                        put("visibilityType", btn.visibilityType)
                        put("xPosition", btn.xPos.coerceIn(0, 1000))
                        put("yPosition", btn.yPos.coerceIn(0, 1000))
                        optJSONObject("percentageWidth")?.put("size", btn.widthSize.coerceIn(40, 500))
                        optJSONObject("percentageHeight")?.put("size", btn.heightSize.coerceIn(40, 500))
                    }
                    bObj.optJSONObject("event")?.apply {
                        val pressObj = optJSONObject("pressEvent") ?: JSONObject().also { put("pressEvent", it) }
                        pressObj.put("autoKeep", btn.pressEvent.autoKeep)
                        pressObj.put("outputKeycodes", JSONArray(btn.pressEvent.outputKeycodes))
                        val clickObj = optJSONObject("clickEvent") ?: JSONObject().also { put("clickEvent", it) }
                        clickObj.put("outputKeycodes", JSONArray(btn.clickEvent.outputKeycodes))
                    }
                }
            }
            target.parentFile?.mkdirs()
            target.writeText(rawJson.toString(2))
            true
        }.getOrDefault(false)
    }

    private fun buildButtonJson(btn: FclButton): JSONObject {
        fun emptyEvent(autoKeep: Boolean = false, keycodes: List<Int> = emptyList()) = JSONObject().apply {
            put("autoKeep", autoKeep)
            put("autoClick", false)
            put("openMenu", false)
            put("switchTouchMode", false)
            put("switchMouseMode", false)
            put("input", false)
            put("quickInput", false)
            put("outputText", "")
            put("outputKeycodes", JSONArray(keycodes))
            put("bindViewGroup", JSONArray())
        }
        return JSONObject().apply {
            put("id", btn.id)
            put("text", btn.text)
            put("style", btn.styleName)
            put("baseInfo", JSONObject().apply {
                put("visibilityType", btn.visibilityType)
                put("xPosition", btn.xPos)
                put("yPosition", btn.yPos)
                put("sizeType", btn.sizeType)
                put("absoluteWidth", btn.absWidth)
                put("absoluteHeight", btn.absHeight)
                put("percentageWidth", JSONObject().apply {
                    put("reference", btn.widthRef)
                    put("size", btn.widthSize)
                })
                put("percentageHeight", JSONObject().apply {
                    put("reference", btn.heightRef)
                    put("size", btn.heightSize)
                })
            })
            put("event", JSONObject().apply {
                put("pointerFollow", false)
                put("Movable", false)
                put("swipable", false)
                put("pressEvent", emptyEvent(btn.pressEvent.autoKeep, btn.pressEvent.outputKeycodes))
                put("longPressEvent", emptyEvent())
                put("clickEvent", emptyEvent(false, btn.clickEvent.outputKeycodes))
                put("doubleClickEvent", emptyEvent())
            })
        }
    }
}

object FclLayoutLoader {
    private val EXTERNAL_CONTROL_DIR = File("/sdcard/MCL/control")

    fun loadDefault(context: Context): FclControllerLayout {
        val targetFile = runCatching {
            EXTERNAL_CONTROL_DIR.mkdirs()
            if (EXTERNAL_CONTROL_DIR.isDirectory && EXTERNAL_CONTROL_DIR.canWrite()) {
                File(EXTERNAL_CONTROL_DIR, "default.json")
            } else {
                File(context.filesDir, "controller_layout.json")
            }
        }.getOrElse { File(context.filesDir, "controller_layout.json") }

        if (targetFile.isFile) {
            runCatching {
                return parse(targetFile.readText(), targetFile)
            }
        }

        val bundledText = context.assets.open("controllers/default.json").bufferedReader().use { it.readText() }
        runCatching {
            targetFile.parentFile?.mkdirs()
            targetFile.writeText(bundledText)
        }
        return parse(bundledText, targetFile)
    }

    fun resetDefault(context: Context): FclControllerLayout {
        val targetFile = runCatching {
            EXTERNAL_CONTROL_DIR.mkdirs()
            if (EXTERNAL_CONTROL_DIR.isDirectory && EXTERNAL_CONTROL_DIR.canWrite()) {
                File(EXTERNAL_CONTROL_DIR, "default.json")
            } else {
                File(context.filesDir, "controller_layout.json")
            }
        }.getOrElse { File(context.filesDir, "controller_layout.json") }
        val bundledText = context.assets.open("controllers/default.json").bufferedReader().use { it.readText() }
        runCatching {
            targetFile.parentFile?.mkdirs()
            targetFile.writeText(bundledText)
        }
        return parse(bundledText, targetFile)
    }

    private fun parse(text: String, sourceFile: File?): FclControllerLayout {
        val root = JSONObject(text)
        val styles = mutableMapOf<String, FclButtonStyle>()
        val styleArr = root.optJSONArray("buttonStyles") ?: JSONArray()
        for (i in 0 until styleArr.length()) {
            val s = styleArr.getJSONObject(i)
            val name = s.optString("name", "Default")
            styles[name] = FclButtonStyle(
                name = name,
                textColor = s.optInt("textColor", -1),
                textSize = s.optDouble("textSize", 12.0).toFloat(),
                strokeColor = s.optInt("strokeColor", 0xFF444444.toInt()),
                strokeWidth = s.optInt("strokeWidth", 0),
                cornerRadius = s.optInt("cornerRadius", 0),
                fillColor = s.optInt("fillColor", 0x4D000000),
                textColorPressed = s.optInt("textColorPressed", 0xFF000000.toInt()),
                strokeColorPressed = s.optInt("strokeColorPressed", 0xFF000000.toInt()),
                strokeWidthPressed = s.optInt("strokeWidthPressed", 10),
                cornerRadiusPressed = s.optInt("cornerRadiusPressed", 0),
                fillColorPressed = s.optInt("fillColorPressed", 0x4DCCCCCC)
            )
        }

        val groups = mutableListOf<FclViewGroup>()
        val vgArr = root.optJSONArray("viewGroups") ?: JSONArray()
        for (i in 0 until vgArr.length()) {
            val g = vgArr.getJSONObject(i)
            val groupId = g.optString("id")
            val groupName = g.optString("name")
            val visible = g.optString("visibility", "VISIBLE") == "VISIBLE"
            val btnArr = g.optJSONObject("viewData")?.optJSONArray("buttonList") ?: JSONArray()
            val buttons = mutableListOf<FclButton>()
            for (j in 0 until btnArr.length()) {
                val b = btnArr.getJSONObject(j)
                val base = b.optJSONObject("baseInfo") ?: JSONObject()
                val pw = base.optJSONObject("percentageWidth") ?: JSONObject()
                val ph = base.optJSONObject("percentageHeight") ?: JSONObject()
                val ev = b.optJSONObject("event") ?: JSONObject()
                buttons += FclButton(
                    id = b.optString("id"),
                    groupId = groupId,
                    text = b.optString("text"),
                    styleName = b.optString("style", "Default"),
                    visibilityType = base.optString("visibilityType", "ALWAYS"),
                    xPos = base.optInt("xPosition", 0),
                    yPos = base.optInt("yPosition", 0),
                    sizeType = base.optString("sizeType", "PERCENTAGE"),
                    absWidth = base.optInt("absoluteWidth", 50),
                    absHeight = base.optInt("absoluteHeight", 50),
                    widthRef = pw.optString("reference", "SCREEN_HEIGHT"),
                    widthSize = pw.optInt("size", 100),
                    heightRef = ph.optString("reference", "SCREEN_HEIGHT"),
                    heightSize = ph.optInt("size", 100),
                    pressEvent = parseEventAction(ev.optJSONObject("pressEvent")),
                    clickEvent = parseEventAction(ev.optJSONObject("clickEvent"))
                )
            }
            groups += FclViewGroup(groupId, groupName, visible, buttons)
        }

        return FclControllerLayout(
            name = root.optString("name", "Controller"),
            sourceFile = sourceFile,
            rawJson = root,
            styles = styles,
            groups = groups
        )
    }

    private fun parseEventAction(obj: JSONObject?): FclButtonEventAction {
        if (obj == null) return FclButtonEventAction()
        val keycodes = mutableListOf<Int>()
        val kcArr = obj.optJSONArray("outputKeycodes")
        if (kcArr != null) {
            for (i in 0 until kcArr.length()) {
                keycodes += kcArr.getInt(i)
            }
        }
        val bindGroups = mutableListOf<String>()
        val bgArr = obj.optJSONArray("bindViewGroup")
        if (bgArr != null) {
            for (i in 0 until bgArr.length()) {
                bindGroups += bgArr.getString(i)
            }
        }
        return FclButtonEventAction(
            autoKeep = obj.optBoolean("autoKeep", false),
            openMenu = obj.optBoolean("openMenu", false),
            switchMouseMode = obj.optBoolean("switchMouseMode", false),
            input = obj.optBoolean("input", false),
            outputKeycodes = keycodes,
            bindViewGroups = bindGroups
        )
    }
}
