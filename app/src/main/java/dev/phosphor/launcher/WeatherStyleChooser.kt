package dev.phosphor.launcher

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView

/** One live preview for the tentative selection; only Save changes the launcher. */
internal object WeatherStyleChooser {
    fun addTo(
        host: MainActivity, panel: LinearLayout, ink: Ink, selected: WeatherArtStyle,
        onSelect: (WeatherArtStyle) -> Unit, onSave: () -> Unit
    ): ScrollView {
        val context = TerminalOverlay.safe(host)
        val preview = Preview(host, ink, selected)
        val pad = NativeDialogs.dp(host, 16)
        val styles = WeatherArtStyle.entries
        val rows = RadioGroup(context).apply { orientation = LinearLayout.VERTICAL }
        var selectedId = View.NO_ID
        val byId = HashMap<Int, WeatherArtStyle>(styles.size)
        for (style in styles) {
            val row = RadioButton(context).apply {
                id = View.generateViewId()
                text = style.label
                textSize = 16f
                typeface = Typeface.MONOSPACE
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(ink.fg)
                buttonTintList = ColorStateList.valueOf(ink.accent)
                compoundDrawablePadding = pad / 2
                minimumHeight = NativeDialogs.dp(host, 48)
                setPaddingRelative(pad, pad / 3, pad, pad / 3)
                background = NativeDialogs.rowBackground(ink)
            }
            rows.addView(row, RadioGroup.LayoutParams(-1, -2))
            byId[row.id] = style
            if (style == selected) selectedId = row.id
        }
        rows.check(selectedId)
        rows.setOnCheckedChangeListener { _, id ->
            val style = byId.getValue(id)
            preview.show(style)
            onSelect(style)
        }
        val list = TerminalOverlay.scrollable(host, rows)
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(TerminalOverlay.divider(host, ink), LinearLayout.LayoutParams(-1, NativeDialogs.dp(host, 1)))
            addView(list, LinearLayout.LayoutParams(-1, 0, 2f))
        }
        panel.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        panel.addView(TerminalOverlay.buttonRow(host).apply {
            addView(TerminalOverlay.button(host, ink, L10n.text(R.string.common_save), onSave))
        })
        return list
    }

    private class Preview(private val host: MainActivity, private val ink: Ink, private var style: WeatherArtStyle) : View(host) {
        private val nextFrame = Runnable { invalidate() }
        private var sampledFrom = SystemClock.uptimeMillis()
        private var visible = false

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        fun show(value: WeatherArtStyle) {
            style = value
            sampledFrom = SystemClock.uptimeMillis()
            invalidate()
        }

        override fun onVisibilityAggregated(isVisible: Boolean) {
            super.onVisibilityAggregated(isVisible)
            visible = isVisible
            redrawOrStop()
        }

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            redrawOrStop()
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(nextFrame)
            super.onDetachedFromWindow()
        }

        private fun redrawOrStop() {
            if (visible && hasWindowFocus()) invalidate() else removeCallbacks(nextFrame)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            removeCallbacks(nextFrame)
            val scale = minOf(width / WIDTH, height / HEIGHT)
            if (scale <= 0f) return
            val now = SystemClock.uptimeMillis()
            val animate = visible && hasWindowFocus() && ValueAnimator.areAnimatorsEnabled()
            // The glyph-only styles have no time-based motion. Cycle example weather
            // so their preview shows how their symbols change with conditions.
            val glyphs = style == WeatherArtStyle.TERMINAL || style == WeatherArtStyle.POSTCARD || style == WeatherArtStyle.ORBITAL
            val elapsed = if (animate) now - sampledFrom else 0L
            val weather = when {
                style.sector != null -> host.device.weather
                glyphs -> samples[(elapsed / SAMPLE_MS % samples.size).toInt()]
                else -> samples[0]
            }
            val saved = canvas.save()
            canvas.translate((width - WIDTH * scale) / 2f, (height - HEIGHT * scale) / 2f)
            canvas.scale(scale, scale)
            canvas.clipRect(0f, 0f, WIDTH, HEIGHT)
            val ui = TerminalUi(canvas, ink, WIDTH, HEIGHT, now / 1000f)
            host.weatherArtwork.draw(ui, 0f, 0f, WIDTH, HEIGHT, weather, style, host.device.saver)
            canvas.restoreToCount(saved)
            if (animate) {
                val delay = if (glyphs) SAMPLE_MS - elapsed % SAMPLE_MS else if (host.device.saver) 250L else 83L
                postDelayed(nextFrame, delay)
            }
        }
    }

    private const val WIDTH = 540f
    private const val HEIGHT = 216f
    private const val SAMPLE_MS = 3000L
    private val samples = listOf(sample(2), sample(63), sample(73), sample(0, isDay = false))

    private fun sample(code: Int, isDay: Boolean = true) = WeatherState(
        city = "", temperature = 0.0, feels = 0.0, humidity = 0, code = code, wind = 12.0,
        windDirection = 0.0, isDay = isDay, dailyDates = emptyList(), dailyHigh = emptyList(),
        dailyLow = emptyList(), dailyCodes = emptyList(), sunrise = "", sunset = "", updated = 0L, source = "",
        hourly = emptyList(),
    )
}
