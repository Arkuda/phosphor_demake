package dev.phosphor.launcher

import android.graphics.Typeface
import android.os.Build
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewTreeObserver
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.TextView

/** All entered text and transcript views belong to this overlay, not the Activity's view state. */
internal class ConsolePanel(
    private val host: MainActivity,
    private val submit: (String) -> Unit,
    private val completions: (String) -> List<String>,
    private val onClose: () -> Unit
) {
    private val ink = Inks.get(host.prefs.getString("theme", "phosphor"))
    private val overlay = TerminalOverlay.Overlay(host)
    private val root = TerminalOverlay.panel(host, ink)
    private val ctx = root.context
    private val imm = host.getSystemService(InputMethodManager::class.java)
    private val transcript = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = TerminalOverlay.scrollable(host, transcript)
    private var anchor: TextView? = null
    private val choices = LinearLayout(ctx)
    private val strip = HorizontalScrollView(ctx).apply { addView(choices) }
    private val edit = LayoutInflater.from(ctx).inflate(R.layout.edit_field, null) as EditText
    private fun dp(value: Int) = NativeDialogs.dp(host, value)

    fun show(initial: String, welcome: String) {
        val title = L10n.text(R.string.page_console)
        val header = TerminalOverlay.header(host, ink, title, ::dismiss)
        root.addView(header)
        root.addView(scroll, LayoutParams(-1, 0, 1f))
        root.addView(TerminalOverlay.divider(host, ink), LayoutParams(-1, dp(1)))
        root.addView(strip, LayoutParams(-1, -2))
        if (Build.VERSION.SDK_INT >= 28) root.accessibilityPaneTitle = title
        root.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        root.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            header.visibility = if (bottom - top < dp(216)) View.GONE else View.VISIBLE
        }
        val prompt = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(ink.faint)
            setPadding(dp(12), 0, dp(4), 0)
        }
        prompt.addView(TextView(ctx).apply {
            text = ">"; typeface = Typeface.MONOSPACE; setTextColor(ink.bright)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        edit.apply {
            hint = L10n.text(R.string.console_hint)
            isFocusable = true
            isFocusableInTouchMode = true
            isSingleLine = true
            isSaveEnabled = false
            typeface = Typeface.MONOSPACE
            setTextColor(ink.bright)
            setHintTextColor(ink.fg)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            minimumHeight = dp(48)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            // Reserve one extra character so an overlong paste is rejected, never executed truncated.
            filters = arrayOf(InputFilter.LengthFilter(CommandParser.MAX_INPUT + 1))
            setOnEditorActionListener { _, action, event ->
                when {
                    event == null && (action == EditorInfo.IME_ACTION_GO || action == EditorInfo.IME_ACTION_DONE) -> { runLine(); true }
                    event != null && (event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) -> {
                        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) runLine()
                        true
                    }
                    else -> false
                }
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) = refresh()
            })
        }
        prompt.addView(edit, LayoutParams(0, -2, 1f))
        prompt.addView(NativeDialogs.terminalButton(ctx, ink, "↵", true).apply {
            contentDescription = L10n.text(R.string.console_run)
            isFocusable = true
            setOnClickListener { runLine() }
        })
        root.addView(prompt, LayoutParams(-1, -2))
        line(welcome)
        overlay.setContentView(root)
        overlay.window.setLayout(-1, -1)
        overlay.setOnDismissListener {
            imm.hideSoftInputFromWindow(host.window.decorView.windowToken, 0)
            onClose()
        }
        overlay.show()
        fill(initial)
    }

    private fun runLine() {
        val value = edit.text.toString()
        if (value.isBlank()) return
        if (value.length > CommandParser.MAX_INPUT) {
            line(L10n.text(R.string.console_too_long, CommandParser.MAX_INPUT))
            return
        }
        edit.text.clear()
        line("> ${value.trim()}", prompt = true)
        submit(value.trim())
    }

    fun fill(value: String) {
        edit.setText(value)
        edit.setSelection(edit.length())
        edit.requestFocus()
        edit.post { if (edit.isAttachedToWindow) imm.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT) }
    }

    fun refresh() {
        val options = completions(edit.text.toString())
        while (choices.childCount > options.size) choices.removeViewAt(choices.childCount - 1)
        options.forEachIndexed { index, item ->
            val chip = choices.getChildAt(index) as? TextView ?: TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 14f
                setSingleLine()
                setTextColor(ink.fg)
                maxWidth = dp(230)
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                minimumWidth = dp(48)
                minimumHeight = dp(48)
                setPadding(dp(12), 0, dp(12), 0)
                isFocusable = true
                background = NativeDialogs.rowBackground(ink)
                setOnClickListener { fill(text.toString()) }
                choices.addView(this, LayoutParams(-2, -2))
            }
            chip.text = item
        }
        strip.scrollTo(0, 0)
    }

    fun clear() {
        anchor = null
        transcript.removeAllViews()
    }
    fun dismiss() = overlay.dismiss()

    fun line(value: String, prompt: Boolean = false, action: (() -> Unit)? = null): TextView {
        val row = TextView(ctx).apply {
            text = value
            typeface = Typeface.MONOSPACE
            textSize = 15f
            setTextColor(if (prompt || action != null) ink.bright else ink.fg)
            setPadding(dp(if (prompt) 12 else 18), dp(if (prompt) 12 else 6), dp(12), dp(6))
            if (action != null) {
                minimumHeight = dp(48)
                gravity = Gravity.CENTER_VERTICAL
                background = NativeDialogs.rowBackground(ink)
                isFocusable = true
                setOnClickListener { action() }
            }
            if (!prompt) accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        if (transcript.childCount >= 80) transcript.removeViewAt(0)
        transcript.addView(row, LayoutParams(-1, -2))
        if (!prompt && anchor == null) follow(row)
        return row
    }

    /** Scroll to the start of the newest answer, not the bottom of a long help or results list. */
    fun follow(row: TextView) {
        if (row !== transcript.getChildAt(transcript.childCount - 1) || anchor != null) return
        anchor = row
        scroll.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                scroll.viewTreeObserver.removeOnGlobalLayoutListener(this)
                anchor?.let { scroll.scrollTo(0, it.top) }
                anchor = null
            }
        })
    }
}
