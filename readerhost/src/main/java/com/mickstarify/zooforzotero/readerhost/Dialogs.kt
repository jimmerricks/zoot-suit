package com.mickstarify.zooforzotero.readerhost

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

object Dialogs {

    fun padded(context: Context, view: View): View = FrameLayout(context).apply {
        val d = context.resources.displayMetrics.density
        setPadding((24 * d).toInt(), (8 * d).toInt(), (24 * d).toInt(), 0)
        addView(view)
    }

    /** The document's table of contents, indented by depth; tap goes there. */
    fun outline(context: Context, outline: JSONArray, onPick: (JSONObject) -> Unit) {
        val rows = ArrayList<Pair<String, JSONObject>>()
        fun walk(items: JSONArray?, depth: Int) {
            for (item in Annotations.list(items)) {
                val location = item.optJSONObject("location")
                if (location != null) rows.add(" ".repeat(depth) + item.optString("title") to location)
                walk(item.optJSONArray("items"), depth + 1)
            }
        }
        walk(outline, 0)
        AlertDialog.Builder(context)
            .setTitle(R.string.readerhost_contents)
            .setItems(rows.map { it.first }.toTypedArray()) { _, i -> onPick(rows[i].second) }
            .setNegativeButton(R.string.readerhost_close, null)
            .show()
    }

    /** Annotations in document order; tap selects one in the page. */
    fun annotations(context: Context, all: List<JSONObject>, onSelect: (String) -> Unit, onCopy: () -> Unit) {
        val sorted = Annotations.sorted(all)
        val builder = AlertDialog.Builder(context)
            .setTitle(context.getString(R.string.readerhost_annotations_count, sorted.size))
            .setNegativeButton(R.string.readerhost_close, null)
        if (sorted.isEmpty()) {
            builder.setMessage(R.string.readerhost_no_annotations)
        } else {
            val labels = sorted.map { a ->
                val body = listOf(a.optString("text"), a.optString("comment"))
                    .filter { it.isNotBlank() }
                    .joinToString("\n") { it.trim().take(160) }
                if (body.isEmpty()) Annotations.heading(a) else Annotations.heading(a) + "\n" + body
            }
            builder.setItems(labels.toTypedArray()) { _, i -> onSelect(sorted[i].getString("id")) }
            builder.setNeutralButton(R.string.readerhost_copy_json) { _, _ -> onCopy() }
        }
        builder.show()
    }

    /** A round swatch of [hex], ringed when [current]: the colour bars' and the picker's. */
    fun swatch(context: Context, hex: String, current: Boolean) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.parseColor(hex))
        if (current) setStroke((3 * context.resources.displayMetrics.density).toInt(), context.getColor(R.color.readerhost_dot_ring))
    }

    /** Eight round swatches; tap one to pick it. */
    fun colors(context: Context, current: String, onPick: (String) -> Unit) {
        val d = context.resources.displayMetrics.density
        val grid = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt(), 0)
        }
        lateinit var dialog: AlertDialog
        Annotations.COLORS.chunked(4).forEach { rowColors ->
            val row = LinearLayout(context)
            for ((name, hex) in rowColors) {
                row.addView(View(context).apply {
                    background = swatch(context, hex, hex.equals(current, true))
                    contentDescription = name
                    setOnClickListener {
                        onPick(hex)
                        dialog.dismiss()
                    }
                }, LinearLayout.LayoutParams((40 * d).toInt(), (40 * d).toInt()).apply {
                    val m = (8 * d).toInt()
                    setMargins(m, m, m, m)
                })
            }
            grid.addView(row)
        }
        dialog = AlertDialog.Builder(context)
            .setTitle(R.string.readerhost_tool_color)
            .setView(grid)
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Colour scheme (follow the device, light, dark) and the page theme for the scheme in
     * use, for the document's type or the document alone ([scope] says which). A theme
     * applies at once; a scheme change rebuilds the screen.
     */
    fun appearance(
        context: Context,
        appearance: Appearance,
        /** What a change applies to: every document of the type, or this one */
        scope: String,
        night: Boolean,
        onTheme: (String?) -> Unit,
        onScheme: () -> Unit,
        /** EPUBs only: the layout choice, null hides it */
        onLayout: ((String) -> Unit)? = null,
    ) {
        val d = context.resources.displayMetrics.density
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * d).toInt(), (8 * d).toInt(), (24 * d).toInt(), 0)
        }
        lateinit var dialog: AlertDialog
        fun header(text: Int) = TextView(context, null, 0, R.style.ReaderHost_DialogHeader).apply { setText(text) }

        body.addView(TextView(context, null, 0, R.style.ReaderHost_DialogNote).apply { text = scope })
        body.addView(header(R.string.readerhost_color_scheme))
        val schemes = RadioGroup(context)
        for ((i, scheme) in Appearance.SCHEMES.withIndex()) {
            schemes.addView(RadioButton(context).apply {
                id = 100 + i
                setText(scheme.second)
                isChecked = scheme.first == appearance.scheme
                setOnClickListener {
                    if (appearance.scheme != scheme.first) {
                        appearance.scheme = scheme.first
                        dialog.dismiss()
                        onScheme()
                    }
                }
            })
        }
        body.addView(schemes)

        body.addView(header(if (night) R.string.readerhost_page_dark else R.string.readerhost_page_light))
        val themes = RadioGroup(context)
        val current = if (night) appearance.darkTheme else appearance.lightTheme
        for ((i, theme) in (if (night) Appearance.DARK_THEMES else Appearance.LIGHT_THEMES).withIndex()) {
            themes.addView(RadioButton(context).apply {
                id = 200 + i
                setText(theme.second)
                isChecked = theme.first == current
                setOnClickListener {
                    if (night) appearance.darkTheme = theme.first ?: "dark" else appearance.lightTheme = theme.first
                    onTheme(theme.first)
                }
            })
        }
        body.addView(themes)

        if (onLayout != null) {
            body.addView(header(R.string.readerhost_layout))
            val layouts = RadioGroup(context)
            for ((i, layout) in Appearance.LAYOUTS.withIndex()) {
                layouts.addView(RadioButton(context).apply {
                    id = 300 + i
                    setText(layout.second)
                    isChecked = layout.first == appearance.epubLayout
                    setOnClickListener {
                        if (appearance.epubLayout != layout.first) {
                            appearance.epubLayout = layout.first
                            onLayout(layout.first)
                        }
                    }
                })
            }
            body.addView(layouts)
        }

        dialog = AlertDialog.Builder(context)
            .setTitle(R.string.readerhost_appearance)
            .setView(ScrollView(context).apply { addView(body) })
            .setPositiveButton(R.string.readerhost_close, null)
            .show()
    }
}
