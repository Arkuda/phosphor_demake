package dev.phosphor.launcher

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import kotlin.math.max

/**
 * Terminal-style voice note window: live transcript streamed from [VoiceNoteEngine] with
 * copy / save / cancel actions. Pure canvas, no system widgets; the three buttons are exposed
 * to TalkBack through a virtual node provider.
 */
internal class VoiceNoteDialog(private val host: LauncherHost) {
    private val engine = VoiceNoteEngine(host.activity)
    private var dialog: TerminalOverlay.Overlay? = null

    fun show(onSave: (String) -> Unit) {
        dismiss()
        val ink = Inks.get(host.prefs.getString("theme", "phosphor"))
        val screen = TranscriptView(host.activity, engine, ink,
            onCopy = { copyText() },
            onSave = { saveText(onSave) },
            onCancel = { dismiss() },
        )
        val dialog = TerminalOverlay.Overlay(host.activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(screen)
        dialog.window?.apply {
            val metrics = host.activity.resources.displayMetrics
            setLayout((metrics.widthPixels * 0.94f).toInt(), (metrics.heightPixels * 0.72f).toInt())
            setBackgroundDrawable(ColorDrawable(ink.bg))
            addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        dialog.setOnCancelListener { dismiss() }
        dialog.setOnDismissListener { engine.stop() }
        dialog.show()
        this.dialog = dialog
        engine.start()
    }

    fun dismiss() {
        engine.stop()
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
    }

    private fun copyText() {
        val text = engine.text.trim()
        if (text.isEmpty()) { host.toast(L10n.text(R.string.voice_empty)); return }
        dismiss()
        val clipboard = host.activity.getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("voicenote", text))
        host.toast(L10n.text(R.string.voice_copied))
    }

    private fun saveText(onSave: (String) -> Unit) {
        val text = engine.text.trim()
        if (text.isEmpty()) { host.toast(L10n.text(R.string.voice_empty)); return }
        dismiss()
        onSave(text)
    }

    private class TranscriptView(
        context: android.content.Context,
        private val engine: VoiceNoteEngine,
        private val ink: Ink,
        private val onCopy: () -> Unit,
        private val onSave: () -> Unit,
        private val onCancel: () -> Unit,
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
        private val shape = Paint(Paint.ANTI_ALIAS_FLAG)
        private val buttons = ArrayList<RectF>()
        private val labels = ArrayList<String>()
        private val actions = listOf(onCopy, onSave, onCancel)
        private var pressed = -1
        private val birth = SystemClock.uptimeMillis()
        private val ticker = object : Runnable { override fun run() { invalidate(); postDelayed(this, 80) } }

        init { isFocusable = true; contentDescription = L10n.text(R.string.voice_title) }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); post(ticker) }
        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(ticker) }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val scale = width / 480f
            if (scale <= 0f) return
            canvas.save()
            canvas.scale(scale, scale)
            val w = 480f
            val h = height / scale
            val t = (SystemClock.uptimeMillis() - birth) / 1000f
            val phase = engine.phase
            canvas.drawColor(ink.bg)

            // window frame
            shape.style = Paint.Style.STROKE
            shape.color = ink.border
            shape.strokeWidth = 1.2f
            canvas.drawRoundRect(2f, 2f, w - 2, h - 2, 8f, 8f, shape)
            shape.style = Paint.Style.FILL

            // title + status
            text(canvas, "◆ voicenote", 18f, 10f, 20f, ink.accent)
            when (phase) {
                VoiceNoteEngine.Phase.LISTENING -> {
                    val on = (t * 1.5f % 1f) < 0.6f
                    val status = "● rec"
                    text(canvas, status, w - 18f - textWidth(status, 18f), 12f, 18f, if (on) ink.accent else ink.dim)
                }
                VoiceNoteEngine.Phase.DOWNLOADING -> {
                    val percent = "${(engine.progress * 100).toInt()}%"
                    text(canvas, percent, w - 18f - textWidth(percent, 18f), 12f, 18f, ink.dim)
                }
                VoiceNoteEngine.Phase.ERROR ->
                    text(canvas, "error", w - 18f - textWidth("error", 18f), 12f, 18f, ink.warn)
                VoiceNoteEngine.Phase.IDLE -> {}
            }
            line(canvas, 14f, 36f, w - 14f, 36f)

            val areaTop = 46f
            val areaBottom = h - 156f
            if (phase == VoiceNoteEngine.Phase.ERROR && engine.errorLabel != 0) {
                drawWrapped(canvas, L10n.text(engine.errorLabel), 20f, areaTop, w - 40f, areaBottom, 19f, ink.warn)
            } else {
                val transcript = engine.text.trim()
                if (transcript.isEmpty() && phase == VoiceNoteEngine.Phase.LISTENING) {
                    text(canvas, L10n.text(R.string.voice_hint), 20f, areaTop, 17f, ink.dim)
                } else if (transcript.isNotEmpty()) {
                    val lines = wrap(transcript, w - 40f)
                    val lineH = 27f
                    val offset = max(0f, lines.size * lineH - (areaBottom - areaTop))
                    val saved = canvas.save()
                    canvas.clipRect(10f, areaTop - 6f, w - 10f, areaBottom)
                    lines.forEachIndexed { i, value ->
                        val y = areaTop + i * lineH - offset
                        if (y > areaTop - lineH && y < areaBottom + lineH) {
                            text(canvas, value, 20f, y, 19f, ink.fg)
                            if (i == lines.lastIndex && phase == VoiceNoteEngine.Phase.LISTENING && (t * 1.6f % 1f) < 0.55f) {
                                text(canvas, "▌", 20f + textWidth(value, 19f), y, 19f, ink.accent)
                            }
                        }
                    }
                    canvas.restoreToCount(saved)
                }
            }

            // level meter + status row
            when (phase) {
                VoiceNoteEngine.Phase.LISTENING -> {
                    val filled = (engine.level * 30f).toInt()
                    for (i in 0 until 26) {
                        rect(canvas, 20f + i * 17f, h - 148f, 13f, 8f, if (i < filled) ink.accent else ink.faint)
                    }
                    text(canvas, "sherpa-onnx · zipformer2-ru · int8", 20f, h - 132f, 13f, ink.dim)
                }
                VoiceNoteEngine.Phase.DOWNLOADING -> {
                    text(canvas, engine.progressLabel, 20f, h - 148f, 14f, ink.dim)
                    rect(canvas, 20f, h - 126f, 380f, 10f, ink.faint)
                    rect(canvas, 20f, h - 126f, 380f * engine.progress.coerceIn(0f, 1f), 10f, ink.accent)
                }
                else -> {}
            }

            // buttons
            if (labels.isEmpty()) {
                labels.add(L10n.text(R.string.common_copy))
                labels.add(L10n.text(R.string.common_save))
                labels.add(L10n.text(R.string.common_cancel))
            }
            buttons.clear()
            val by = h - 92f
            val bw = (w - 28f - 20f) / 3f
            for (i in 0..2) {
                val bx = 14f + i * (bw + 10f)
                buttons.add(RectF(bx, by, bx + bw, by + 64f))
                val isPressed = pressed == i
                rect(canvas, bx, by, bw, 64f, if (isPressed) ink.accent else ink.faint)
                shape.style = Paint.Style.STROKE
                shape.color = ink.border
                shape.strokeWidth = 1f
                canvas.drawRoundRect(bx, by, bx + bw, by + 64f, 6f, 6f, shape)
                shape.style = Paint.Style.FILL
                val label = labels[i]
                paint.textSize = 20f
                val fm = paint.fontMetrics
                paint.color = if (isPressed) ink.bg else ink.fg
                canvas.drawText(label, bx + (bw - paint.measureText(label)) / 2f, by + 32f - (fm.ascent + fm.descent) / 2f, paint)
            }
            canvas.restore()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val scale = width / 480f
            if (scale <= 0f) return true
            val x = event.x / scale
            val y = event.y / scale
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pressed = hitButton(x, y)
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    val next = hitButton(x, y)
                    if (next != pressed) { pressed = next; invalidate() }
                }
                MotionEvent.ACTION_UP -> {
                    val target = hitButton(x, y)
                    val wasPressed = pressed
                    pressed = -1
                    invalidate()
                    if (target >= 0 && target == wasPressed) actions[target]()
                }
                MotionEvent.ACTION_CANCEL -> { pressed = -1; invalidate() }
            }
            return true
        }

        private fun hitButton(x: Float, y: Float): Int {
            buttons.forEachIndexed { i, rect -> if (rect.contains(x, y)) return i }
            return -1
        }

        private fun wrap(value: String, maxWidth: Float): List<String> {
            paint.textSize = 19f
            val lines = ArrayList<String>()
            var rest = value
            while (rest.isNotEmpty()) {
                val count = paint.breakText(rest, true, maxWidth, null)
                if (count <= 0) break
                lines.add(rest.substring(0, count))
                rest = rest.substring(count).trimStart()
            }
            return lines
        }

        private fun text(canvas: Canvas, value: String, x: Float, y: Float, size: Float, color: Int) {
            paint.textSize = size
            paint.color = color
            canvas.drawText(value, x, y + paint.textSize * 0.8f, paint)
        }

        private fun textWidth(value: String, size: Float): Float { paint.textSize = size; return paint.measureText(value) }

        private fun line(canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, color: Int = ink.border) {
            shape.color = color
            shape.style = Paint.Style.STROKE
            shape.strokeWidth = 1f
            canvas.drawLine(x1, y1, x2, y2, shape)
            shape.style = Paint.Style.FILL
        }

        private fun rect(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int) {
            shape.color = color
            shape.style = Paint.Style.FILL
            canvas.drawRect(x, y, x + w, y + h, shape)
        }

        private fun drawWrapped(canvas: Canvas, value: String, x: Float, top: Float, maxWidth: Float, bottom: Float, size: Float, color: Int) {
            paint.textSize = size
            val lineH = size * 1.45f
            val saved = canvas.save()
            canvas.clipRect(x - 10f, top - 6f, x + maxWidth + 10f, bottom)
            wrap(value, maxWidth).forEachIndexed { i, item ->
                val y = top + i * lineH
                if (y < bottom + lineH) {
                    paint.color = color
                    canvas.drawText(item, x, y + size * 0.8f, paint)
                }
            }
            canvas.restoreToCount(saved)
        }

        // ---- accessibility: three virtual buttons (ids 1..3) + transcript on the root ----
        override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = object : AccessibilityNodeProvider() {
            override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
                if (id == View.NO_ID) {
                    val node = AccessibilityNodeInfo.obtain(this@TranscriptView)
                    onInitializeAccessibilityNodeInfo(node)
                    node.text = L10n.text(R.string.voice_title) +
                        (if (engine.text.isBlank()) "" else "\n" + engine.text.trim())
                    for (i in labels.indices) node.addChild(this@TranscriptView, i + 1)
                    return node
                }
                val index = id - 1
                if (index !in labels.indices) return null
                val label = labels[index]
                val scale = width / 480f
                val loc = IntArray(2)
                getLocationOnScreen(loc)
                val bounds = buttons[index]
                return AccessibilityNodeInfo.obtain().apply {
                    setSource(this@TranscriptView, id)
                    setParent(this@TranscriptView)
                    packageName = context.packageName
                    className = "android.widget.Button"
                    text = label
                    contentDescription = label
                    isClickable = true
                    isFocusable = true
                    isVisibleToUser = true
                    isEnabled = true
                    addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
                    setBoundsInParent(Rect((bounds.left * scale).toInt(), (bounds.top * scale).toInt(), (bounds.right * scale).toInt(), (bounds.bottom * scale).toInt()))
                    setBoundsInScreen(Rect(loc[0] + (bounds.left * scale).toInt(), loc[1] + (bounds.top * scale).toInt(), loc[0] + (bounds.right * scale).toInt(), loc[1] + (bounds.bottom * scale).toInt()))
                }
            }

            override fun performAction(id: Int, action: Int, args: Bundle?): Boolean {
                val index = id - 1
                if (index !in actions.indices) return false
                return when (action) {
                    AccessibilityNodeInfo.ACTION_CLICK -> {
                        sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_CLICKED)
                        actions[index]()
                        true
                    }
                    AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                        sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                        true
                    }
                    else -> false
                }
            }
        }
    }
}