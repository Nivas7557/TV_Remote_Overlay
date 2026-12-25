package shree.tvremote

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

data class RemoteLayoutData(
    val sectionOrder: List<String>,
    val hiddenSections: Set<String>,
    val topOrder: List<String>,
    val navOrder: List<String>,
    val mediaOrder: List<String>,
    val hiddenButtons: Set<String>
) {
    fun isSectionVisible(id: String): Boolean = id !in hiddenSections
    fun isButtonVisible(id: String): Boolean = id !in hiddenButtons

    fun visibleTopButtons(): List<String> = topOrder.filter { it !in hiddenButtons }
    fun visibleNavButtons(): List<String> = navOrder.filter { it !in hiddenButtons }
    fun visibleMediaButtons(): List<String> = mediaOrder.filter { it !in hiddenButtons }

    fun summaryText(): String {
        val secCount = sectionOrder.count { it !in hiddenSections }
        val allButtons = topOrder + navOrder + mediaOrder
        val btnCount = allButtons.count { it !in hiddenButtons }
        return "$secCount/${sectionOrder.size} sections • $btnCount/${allButtons.size} buttons visible"
    }
}

object RemoteLayoutConfig {

    // Sections
    const val SEC_TOP_ACTIONS = "top_actions"
    const val SEC_SHORTCUTS = "shortcuts"
    const val SEC_DPAD = "dpad"
    const val SEC_NAV_ROW = "nav_row"
    const val SEC_MEDIA_ROW = "media_row"

    // Buttons
    const val BTN_POWER = "power"
    const val BTN_SETTINGS = "settings"
    const val BTN_INPUT = "input"

    const val BTN_BACK = "back"
    const val BTN_HOME = "home"
    const val BTN_MENU = "menu"

    const val BTN_VOL = "vol"
    const val BTN_MUTE = "mute"
    const val BTN_PLAY = "play"
    const val BTN_CH = "ch"

    val DEFAULT_SECTIONS = listOf(SEC_TOP_ACTIONS, SEC_DPAD, SEC_SHORTCUTS, SEC_NAV_ROW, SEC_MEDIA_ROW)
    private val LEGACY_DEFAULT_SECTIONS = listOf(SEC_TOP_ACTIONS, SEC_SHORTCUTS, SEC_DPAD, SEC_NAV_ROW, SEC_MEDIA_ROW)
    val DEFAULT_TOP = listOf(BTN_POWER, BTN_SETTINGS, BTN_INPUT)
    val DEFAULT_NAV = listOf(BTN_BACK, BTN_HOME, BTN_MENU)
    val DEFAULT_MEDIA = listOf(BTN_VOL, BTN_MUTE, BTN_PLAY, BTN_CH)

    fun defaultLayout(): RemoteLayoutData = RemoteLayoutData(
        sectionOrder = DEFAULT_SECTIONS,
        hiddenSections = emptySet(),
        topOrder = DEFAULT_TOP,
        navOrder = DEFAULT_NAV,
        mediaOrder = DEFAULT_MEDIA,
        hiddenButtons = emptySet()
    )

    fun sectionLabel(id: String): String = when (id) {
        SEC_TOP_ACTIONS -> "Top Strip (Power / Set / Input)"
        SEC_SHORTCUTS -> "Quick Launch Apps Row"
        SEC_DPAD -> "D-Pad Ring / Swipe Pad"
        SEC_NAV_ROW -> "Navigation Row (Back / Home / Menu)"
        SEC_MEDIA_ROW -> "Media & Rockers (VOL / CH)"
        else -> id
    }

    fun buttonLabel(id: String): String = when (id) {
        BTN_POWER -> "Power"
        BTN_SETTINGS -> "Settings"
        BTN_INPUT -> "Input"
        BTN_BACK -> "Back"
        BTN_HOME -> "Home"
        BTN_MENU -> "Menu"
        BTN_VOL -> "VOL Rocker"
        BTN_MUTE -> "Mute"
        BTN_PLAY -> "Play / Pause"
        BTN_CH -> "CH Rocker"
        else -> id
    }

    private fun normalizeOrder(saved: JSONArray?, defaults: List<String>): List<String> {
        val result = mutableListOf<String>()
        if (saved != null) {
            for (i in 0 until saved.length()) {
                val item = saved.optString(i)
                if (item in defaults && item !in result) result.add(item)
            }
        }
        defaults.forEach { if (it !in result) result.add(it) }
        return result
    }

    private fun readStringSet(arr: JSONArray?, allowed: Set<String>): Set<String> {
        if (arr == null) return emptySet()
        val set = LinkedHashSet<String>()
        for (i in 0 until arr.length()) {
            val item = arr.optString(i)
            if (item in allowed) set.add(item)
        }
        return set
    }

    fun toJson(data: RemoteLayoutData): String = JSONObject().apply {
        put("v", 2)
        put("sections", JSONArray(data.sectionOrder))
        put("hiddenSections", JSONArray(data.hiddenSections.toList()))
        put("top", JSONArray(data.topOrder))
        put("nav", JSONArray(data.navOrder))
        put("media", JSONArray(data.mediaOrder))
        put("hiddenButtons", JSONArray(data.hiddenButtons.toList()))
    }.toString()

    fun fromJson(raw: String?): RemoteLayoutData {
        if (raw.isNullOrBlank()) return defaultLayout()
        return try {
            val o = JSONObject(raw)
            val version = o.optInt("v", 1)
            val parsedSections = normalizeOrder(o.optJSONArray("sections"), DEFAULT_SECTIONS)
            val sections = if (version < 2 && parsedSections == LEGACY_DEFAULT_SECTIONS) {
                DEFAULT_SECTIONS
            } else {
                parsedSections
            }
            val hiddenSec = readStringSet(o.optJSONArray("hiddenSections"), DEFAULT_SECTIONS.toSet())
            val safeHiddenSec = if (hiddenSec.size >= sections.size) hiddenSec - SEC_DPAD else hiddenSec
            val allBtnSet = (DEFAULT_TOP + DEFAULT_NAV + DEFAULT_MEDIA).toSet()
            RemoteLayoutData(
                sectionOrder = sections,
                hiddenSections = safeHiddenSec,
                topOrder = normalizeOrder(o.optJSONArray("top"), DEFAULT_TOP),
                navOrder = normalizeOrder(o.optJSONArray("nav"), DEFAULT_NAV),
                mediaOrder = normalizeOrder(o.optJSONArray("media"), DEFAULT_MEDIA),
                hiddenButtons = readStringSet(o.optJSONArray("hiddenButtons"), allBtnSet)
            )
        } catch (_: Exception) {
            defaultLayout()
        }
    }

    fun showCustomizeDialog(
        activity: Activity,
        prefs: RemotePrefs,
        onSaved: () -> Unit
    ) {
        val current = prefs.layoutConfig
        val sections = current.sectionOrder.toMutableList()
        val hiddenSec = current.hiddenSections.toMutableSet()
        val topOrder = current.topOrder.toMutableList()
        val navOrder = current.navOrder.toMutableList()
        val mediaOrder = current.mediaOrder.toMutableList()
        val hiddenBtn = current.hiddenButtons.toMutableSet()

        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }

        fun makeChip(text: String, bgCol: Int, fgCol: Int, onClick: () -> Unit): TextView = TextView(activity).apply {
            this.text = text
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(fgCol)
            gravity = Gravity.CENTER
            setPadding(dp(9), dp(5), dp(9), dp(5))
            background = GradientDrawable().apply {
                setColor(bgCol)
                cornerRadius = dp(8).toFloat()
            }
            setOnClickListener { onClick() }
        }

        lateinit var rebuild: () -> Unit

        fun addHeader(title: String, subtitle: String) {
            root.addView(TextView(activity).apply {
                text = title
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(125, 211, 252))
                setPadding(0, dp(10), 0, dp(1))
            })
            root.addView(TextView(activity).apply {
                text = subtitle
                textSize = 9.5f
                setTextColor(Color.rgb(165, 185, 218))
                setPadding(0, 0, 0, dp(5))
            })
        }

        fun addReorderRow(
            label: String,
            visible: Boolean,
            canMoveUp: Boolean,
            canMoveDown: Boolean,
            upGlyph: String,
            downGlyph: String,
            onToggleVisible: () -> Unit,
            onMoveUp: () -> Unit,
            onMoveDown: () -> Unit
        ) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(7), dp(8), dp(7))
                background = GradientDrawable().apply {
                    setColor(if (visible) Color.argb(165, 32, 42, 78) else Color.argb(110, 26, 28, 42))
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), if (visible) Color.argb(120, 125, 211, 252) else Color.argb(70, 148, 163, 184))
                }
            }
            val labelTv = TextView(activity).apply {
                text = label
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (visible) Color.WHITE else Color.rgb(140, 152, 174))
            }
            val visChip = makeChip(
                text = if (visible) "Shown" else "Hidden",
                bgCol = if (visible) Color.rgb(22, 101, 52) else Color.rgb(75, 85, 99),
                fgCol = Color.WHITE
            ) { onToggleVisible() }

            val upBtn = makeChip(
                text = upGlyph,
                bgCol = if (canMoveUp) Color.rgb(44, 58, 106) else Color.argb(60, 44, 58, 106),
                fgCol = if (canMoveUp) Color.WHITE else Color.argb(90, 255, 255, 255)
            ) { if (canMoveUp) onMoveUp() }

            val downBtn = makeChip(
                text = downGlyph,
                bgCol = if (canMoveDown) Color.rgb(44, 58, 106) else Color.argb(60, 44, 58, 106),
                fgCol = if (canMoveDown) Color.WHITE else Color.argb(90, 255, 255, 255)
            ) { if (canMoveDown) onMoveDown() }

            row.addView(labelTv, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
            row.addView(upBtn, LinearLayout.LayoutParams(dp(30), dp(28)).apply { rightMargin = dp(4) })
            row.addView(downBtn, LinearLayout.LayoutParams(dp(30), dp(28)).apply { rightMargin = dp(6) })
            row.addView(visChip, LinearLayout.LayoutParams(dp(58), dp(28)))
            root.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
        }

        fun buildGroup(list: MutableList<String>, title: String, subtitle: String, isSection: Boolean) {
            addHeader(title, subtitle)
            list.forEachIndexed { idx, id ->
                val vis = if (isSection) id !in hiddenSec else id !in hiddenBtn
                addReorderRow(
                    label = if (isSection) sectionLabel(id) else buttonLabel(id),
                    visible = vis,
                    canMoveUp = idx > 0,
                    canMoveDown = idx < list.lastIndex,
                    upGlyph = if (isSection) "▲" else "◀",
                    downGlyph = if (isSection) "▼" else "▶",
                    onToggleVisible = {
                        if (isSection) {
                            if (vis) {
                                if (list.count { it !in hiddenSec } <= 1) {
                                    Toast.makeText(activity, "Keep at least 1 section visible", Toast.LENGTH_SHORT).show()
                                    return@addReorderRow
                                }
                                hiddenSec.add(id)
                            } else {
                                hiddenSec.remove(id)
                            }
                        } else {
                            if (vis) hiddenBtn.add(id) else hiddenBtn.remove(id)
                        }
                        rebuild()
                    },
                    onMoveUp = {
                        val tmp = list[idx - 1]
                        list[idx - 1] = list[idx]
                        list[idx] = tmp
                        rebuild()
                    },
                    onMoveDown = {
                        val tmp = list[idx + 1]
                        list[idx + 1] = list[idx]
                        list[idx] = tmp
                        rebuild()
                    }
                )
            }
        }

        rebuild = {
            root.removeAllViews()
            buildGroup(sections, "REMOTE SECTIONS", "Reorder top-to-bottom or hide unused sections", isSection = true)
            buildGroup(topOrder, "TOP ACTION BUTTONS", "Reorder left-to-right or hide buttons", isSection = false)
            buildGroup(navOrder, "NAVIGATION BUTTONS", "Reorder left-to-right or hide buttons", isSection = false)
            buildGroup(mediaOrder, "MEDIA & ROCKER CONTROLS", "Reorder left-to-right or hide unused rockers", isSection = false)
        }
        rebuild()

        val scroll = ScrollView(activity).apply { addView(root) }
        AlertDialog.Builder(activity)
            .setTitle("Customize Remote Layout")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                prefs.layoutConfig = RemoteLayoutData(
                    sectionOrder = sections.toList(),
                    hiddenSections = hiddenSec.toSet(),
                    topOrder = topOrder.toList(),
                    navOrder = navOrder.toList(),
                    mediaOrder = mediaOrder.toList(),
                    hiddenButtons = hiddenBtn.toSet()
                )
                onSaved()
                Toast.makeText(activity, "Remote layout updated!", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Reset Default") { _, _ ->
                prefs.layoutConfig = defaultLayout()
                onSaved()
                Toast.makeText(activity, "Reset to default layout", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
