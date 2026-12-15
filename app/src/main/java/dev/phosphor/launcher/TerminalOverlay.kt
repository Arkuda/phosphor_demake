package dev.phosphor.launcher

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.content.Context
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Full-screen terminal-style overlays shown INSIDE the activity's own window
 * (added to its decorView). No new Window is ever created: on devices where
 * the firmware fails to create dialog windows (crash loading the window
 * interpolator), dialogs crash the launcher while overlays cannot.
 */
object TerminalOverlay {

    private data class Entry(
        val activity: Activity,
        val view: View,
        val onBack: () -> Unit,
        /** Internal navigation (settings menu); returning true keeps the entry open. */
        val onBackKey: (() -> Boolean)? = null
    )

    private val stack = ArrayList<Entry>()

    private fun closeEntry(entry: Entry) {
        stack.remove(entry)
        (entry.view.parent as? ViewGroup)?.removeView(entry.view)
        entry.onBack()
    }

    /** Back-button dispatch: lets the topmost overlay navigate or closes it. Returns false if none was open. */
    fun dismissTop(): Boolean {
        if (stack.isEmpty()) return false
        val top = stack[stack.size - 1]
        if (top.onBackKey?.invoke() == true) return true
        closeEntry(top)
        return true
    }

    fun dismissAll(activity: Activity) {
        for (entry in stack.toList().reversed()) {
            if (entry.activity === activity) closeEntry(entry)
        }
    }

    // onBackKey precedes onBack so existing trailing-lambda call sites keep binding to onBack.
    internal fun push(activity: Activity, view: View, onBackKey: (() -> Boolean)? = null, onBack: () -> Unit) {
        stack.add(Entry(activity, view, onBack, onBackKey))
        (activity.window.decorView as ViewGroup).addView(view, ViewGroup.LayoutParams(-1, -1))
    }

    internal fun close(view: View) {
        for (entry in stack.toList()) if (entry.view === view) closeEntry(entry)
    }

    /** Views built under a theme with literal text attributes: on OneUI/Android 17 bare
     *  TextViews crash resolving the app theme's default textAppearance (ComplexColor type=0x3). */
    internal fun safe(activity: Activity): Context =
        ContextThemeWrapper(activity, R.style.DialogSafeText)

    /**
     * Scrim that pads away the part of the window the IME hides. Devices whose
     * window does not resize for the IME (overlay IME) keep the full-height
     * decor; centering a panel inside it would put buttons under the keyboard,
     * so the hidden strip becomes bottom padding and gravity centers above it.
     */
    private class ImeScrim(context: Context) : FrameLayout(context) {
        private val visibleFrame = android.graphics.Rect()
        private val location = IntArray(2)

        init {
            // Insets change when the IME shows or hides; remeasure then even if
            // the window itself was not resized.
            setOnApplyWindowInsetsListener { view, insets ->
                view.requestLayout()
                insets
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            var bottomPad = 0
            if (isAttachedToWindow) {
                getWindowVisibleDisplayFrame(visibleFrame)
                getLocationOnScreen(location)
                if (!visibleFrame.isEmpty) {
                    bottomPad = maxOf(0, location[1] + MeasureSpec.getSize(heightMeasureSpec) - visibleFrame.bottom)
                }
            }
            setPadding(paddingLeft, paddingTop, paddingRight, bottomPad)
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    /** Thin separator line drawn between list rows. */
    internal fun divider(activity: Activity, ink: Ink): View =
        View(safe(activity)).apply { setBackgroundColor(ink.dim) }

    // ------------------------------------------------------------------ builders

    internal fun panel(activity: Activity, ink: Ink): LinearLayout =
        LinearLayout(safe(activity)).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ink.bg)
            isClickable = true
        }

    internal fun header(activity: Activity, ink: Ink, title: String, onBack: () -> Unit): View {
        val pad = NativeDialogs.dp(activity, 16)
        val back = TextView(safe(activity)).apply {
            text = "←"
            typeface = Typeface.MONOSPACE
            setTextColor(ink.accent)
            textSize = 18f
            setPadding(pad, pad, NativeDialogs.dp(activity, 8), pad / 2)
            contentDescription = L10n.text(R.string.common_back)
            isClickable = true
            background = NativeDialogs.rowBackground(ink)
            setOnClickListener { onBack() }
        }
        val tv = TextView(safe(activity)).apply {
            text = title
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ink.accent)
            textSize = 18f
            setPadding(0, pad, pad, pad / 2)
        }
        val line = View(safe(activity)).apply { setBackgroundColor(ink.dim) }
        return LinearLayout(safe(activity)).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(safe(activity)).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(back, LinearLayout.LayoutParams(-2, -2))
                addView(tv, LinearLayout.LayoutParams(0, -2, 1f))
            }, LinearLayout.LayoutParams(-1, -2))
            addView(line, LinearLayout.LayoutParams(-1, 2))
        }
    }

    private fun button(activity: Activity, ink: Ink, label: String, onClick: () -> Unit): TextView =
        TextView(safe(activity)).apply {
            text = label
            typeface = Typeface.MONOSPACE
            setTextColor(ink.fg)
            textSize = 16f
            gravity = Gravity.CENTER
            val dx = NativeDialogs.dp(activity, 20)
            val dy = NativeDialogs.dp(activity, 12)
            setPadding(dx, dy, dx, dy)
            background = NativeDialogs.buttonFrame(ink, activity)
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun buttonRow(activity: Activity): LinearLayout =
        LinearLayout(safe(activity)).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            val pad = NativeDialogs.dp(activity, 8)
            setPadding(pad, pad, pad, NativeDialogs.dp(activity, 16))
        }

    internal fun scrollable(activity: Activity, content: View): ScrollView =
        ScrollView(safe(activity)).apply { addView(content, FrameLayout.LayoutParams(-1, -2)) }

    /** Scrollable list of options; tapping one closes the overlay and reports its index. */
    fun list(activity: Activity, ink: Ink, title: String, options: List<String>, onChoose: (Int) -> Unit) {
        val pad = NativeDialogs.dp(activity, 16)
        val root = panel(activity, ink)
        root.addView(header(activity, ink, title) { close(root) })
        val col = LinearLayout(safe(activity)).apply { orientation = LinearLayout.VERTICAL }
        options.forEachIndexed { i, opt ->
            if (i > 0) col.addView(divider(activity, ink),
                LinearLayout.LayoutParams(-1, NativeDialogs.dp(activity, 1)))
            val tv = TextView(safe(activity)).apply {
                text = opt
                textSize = 16f
                setTextColor(ink.fg)
                typeface = Typeface.MONOSPACE
                setPadding(pad, pad / 2, pad, pad / 2)
                background = NativeDialogs.rowBackground(ink)
                isClickable = true
                setOnTouchListener { v, e -> v.isPressed = e.action == MotionEvent.ACTION_DOWN; false }
            }
            tv.setOnClickListener {
                close(root)
                onChoose(i)
            }
            col.addView(tv, LinearLayout.LayoutParams(-1, -2))
        }
        root.addView(scrollable(activity, col), LinearLayout.LayoutParams(-1, 0, 1f))
        push(activity, root) {}
    }

    /** Title + body text + up to two buttons. */
    fun message(activity: Activity, ink: Ink, title: String, body: String,
                positiveLabel: String?, onPositive: (() -> Unit)?,
                negativeLabel: String? = null, onNegative: (() -> Unit)? = null) {
        val root = panel(activity, ink)
        root.addView(header(activity, ink, title) { close(root) })
        val bodyView = TextView(safe(activity)).apply {
            text = body
            typeface = Typeface.MONOSPACE
            setTextColor(ink.fg)
            textSize = 15f
            val pad = NativeDialogs.dp(activity, 16)
            setPadding(pad, pad, pad, pad)
        }
        root.addView(scrollable(activity, bodyView), LinearLayout.LayoutParams(-1, 0, 1f))
        val buttons = buttonRow(activity)
        if (negativeLabel != null) buttons.addView(button(activity, ink, negativeLabel) {
            close(root); onNegative?.invoke()
        })
        if (positiveLabel != null) buttons.addView(button(activity, ink, positiveLabel) {
            close(root); onPositive?.invoke()
        })
        root.addView(buttons)
        push(activity, root) {}
    }

    /** Monospace text field with cancel/save buttons and the keyboard shown. */
    fun input(activity: Activity, ink: Ink, title: String, initial: String, singleLine: Boolean,
              hint: String, minimumLines: Int, onDone: (String) -> Unit) {
        val root = panel(activity, ink)
        root.addView(header(activity, ink, title) { close(root) })
        val ctx = safe(activity)
        val edit = (android.view.LayoutInflater.from(ctx)
            .inflate(R.layout.edit_field, null) as EditText).apply {
            setText(initial)
            setSelection(text.length)
            this.hint = hint
            // editTextStyle is nulled in DialogSafeText (OneUI crash shield), and the
            // platform EditText style is what carries focusableInTouchMode: restore both
            // flags in code or the field can never take focus in touch mode.
            isFocusable = true
            isFocusableInTouchMode = true
            isSingleLine = singleLine
            typeface = Typeface.MONOSPACE
            setTextColor(ink.fg)
            setBackgroundColor(ink.bg)
            setPadding(NativeDialogs.dp(activity, 24), NativeDialogs.dp(activity, 18),
                NativeDialogs.dp(activity, 24), NativeDialogs.dp(activity, 18))
            minLines = minimumLines
            maxLines = if (singleLine) 1 else 12
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                (if (singleLine) 0 else InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        }
        root.addView(edit, LinearLayout.LayoutParams(-1, -2))
        val buttons = buttonRow(activity)
        buttons.addView(button(activity, ink, L10n.text(R.string.common_cancel)) { close(root) })
        buttons.addView(button(activity, ink, L10n.text(R.string.common_save)) {
            val value = edit.text.toString()
            close(root)
            onDone(value)
        })
        root.addView(buttons)
        val prevMode = activity.window.attributes.softInputMode
        activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        val imm = activity.getSystemService(InputMethodManager::class.java)
        push(activity, root) {
            activity.window.setSoftInputMode(prevMode)
            imm.hideSoftInputFromWindow(root.windowToken, 0)
        }
        edit.requestFocus()
        root.post { imm.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT) }
    }

    /** Checkbox list; [onToggle] mutates [checked], rows redraw their box from it. */
    fun multiChoice(activity: Activity, ink: Ink, title: String, items: List<String>, checked: BooleanArray,
                    onToggle: (Int) -> Unit,
                    positiveLabel: String?, onPositive: (() -> Unit)?,
                    negativeLabel: String?, onNegative: (() -> Unit)? = null,
                    body: String? = null) {
        val root = panel(activity, ink)
        root.addView(header(activity, ink, title) { close(root) })
        if (body != null) {
            val caption = TextView(safe(activity)).apply {
                text = body
                typeface = Typeface.MONOSPACE
                setTextColor(ink.dim)
                textSize = 13f
                val pad = NativeDialogs.dp(activity, 16)
                setPadding(pad, pad / 2, pad, pad / 2)
            }
            root.addView(caption)
        }
        val pad = NativeDialogs.dp(activity, 16)
        val col = LinearLayout(safe(activity)).apply { orientation = LinearLayout.VERTICAL }
        items.forEachIndexed { i, item ->
            if (i > 0) col.addView(divider(activity, ink),
                LinearLayout.LayoutParams(-1, NativeDialogs.dp(activity, 1)))
            val row = LinearLayout(safe(activity)).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(pad, pad / 3, pad, pad / 3)
                background = NativeDialogs.rowBackground(ink)
                isClickable = true
                setOnTouchListener { v, e -> v.isPressed = e.action == MotionEvent.ACTION_DOWN; false }
            }
            val cb = CheckBox(safe(activity)).apply {
                isChecked = checked[i]
                isClickable = false
                setButtonTintList(android.content.res.ColorStateList.valueOf(ink.accent))
            }
            val tv = TextView(safe(activity)).apply {
                text = item
                textSize = 16f
                setTextColor(ink.fg)
                typeface = Typeface.MONOSPACE
                setPadding(pad / 2, 0, 0, 0)
            }
            row.addView(cb, LinearLayout.LayoutParams(-2, -2))
            row.addView(tv, LinearLayout.LayoutParams(0, -2, 1f))
            row.setOnClickListener {
                onToggle(i)
                cb.isChecked = checked[i]
            }
            col.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        root.addView(scrollable(activity, col), LinearLayout.LayoutParams(-1, 0, 1f))
        val buttons = buttonRow(activity)
        if (negativeLabel != null) buttons.addView(button(activity, ink, negativeLabel) {
            close(root); onNegative?.invoke()
        })
        if (positiveLabel != null) buttons.addView(button(activity, ink, positiveLabel) {
            close(root); onPositive?.invoke()
        })
        root.addView(buttons)
        push(activity, root) {}
    }

    // ------------------------------------------------------------------ Dialog-compatible shim

    /**
     * Drop-in replacement for android.app.Dialog used by AppPicker and
     * VoiceNoteDialog: hosts [setContentView] inside the activity window.
     * Only the Dialog API subset those files use is implemented.
     */
    class Overlay(private val host: Activity) {
        private var content: View? = null
        private var onCancelListener: (() -> Unit)? = null
        private var onDismissListener: (() -> Unit)? = null
        private var shown = false
        private var attached: View? = null
        private var pendingBg: Drawable? = null
        private var pendingLayout: Pair<Int, Int>? = null
        private var pendingSoftInput = -1
        private var pendingFlags = 0
        private var prevSoftInput = -1

        val window = WindowShim(this)

        fun requestWindowFeature(feature: Int) {}
        fun setTitle(title: CharSequence?) {}
        fun setContentView(view: View) { content = view }
        fun setOnCancelListener(listener: (() -> Unit)?) { onCancelListener = listener }
        fun setOnDismissListener(listener: (() -> Unit)?) { onDismissListener = listener }

        fun show() {
            if (shown) return
            val view = content ?: return
            val scrim = ImeScrim(safe(host)).apply {
                setBackgroundColor(0xB3000000.toInt())
                isClickable = true
            }
            val lp = pendingLayout
            view.layoutParams = if (lp != null) {
                FrameLayout.LayoutParams(lp.first, lp.second, Gravity.CENTER)
            } else {
                FrameLayout.LayoutParams(-1, -2, Gravity.CENTER)
            }
            pendingBg?.let { view.background = it }
            scrim.addView(view)
            attached = scrim
            shown = true
            push(host, scrim) { backPress() }
            if (pendingSoftInput != -1) {
                prevSoftInput = host.window.attributes.softInputMode
                host.window.setSoftInputMode(pendingSoftInput)
            }
            if (pendingFlags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0) {
                host.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }

        fun dismiss() {
            if (!shown) return
            shown = false
            val view = attached ?: return
            attached = null
            close(view)
            if (prevSoftInput != -1) { host.window.setSoftInputMode(prevSoftInput); prevSoftInput = -1 }
            if (pendingFlags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0) {
                host.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            val listener = onDismissListener
            onDismissListener = null
            listener?.invoke()
        }

        private fun backPress() {
            val cancel = onCancelListener
            onCancelListener = null
            cancel?.invoke()
            dismiss()
        }

        inner class WindowShim(private val owner: Overlay) {
            fun setBackgroundDrawable(drawable: Drawable?) { owner.pendingBg = drawable }
            fun setSoftInputMode(mode: Int) { owner.pendingSoftInput = mode }
            fun addFlags(flags: Int) { owner.pendingFlags = owner.pendingFlags or flags }
            fun setLayout(width: Int, height: Int) {
                owner.pendingLayout = width to height
                owner.attached?.let { scrim ->
                    (scrim as FrameLayout).getChildAt(0)?.layoutParams =
                        FrameLayout.LayoutParams(width, height, Gravity.CENTER)
                }
            }
            val decorView: View
                get() = owner.attached?.let { (it as FrameLayout).getChildAt(0) }
                    ?: throw IllegalStateException("overlay not shown")
        }
    }
}
