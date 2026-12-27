package dev.phosphor.launcher

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckedTextView
import android.widget.LinearLayout
import android.widget.ListAdapter
import android.widget.TextView

internal object NativeDialogs {
    private const val TITLE_TAG = "phosphor.dialog.title"
    private const val ROW_TAG = "phosphor.dialog.row"

    fun dp(context: Context, value: Int): Int = (value * context.resources.displayMetrics.density + .5f).toInt()

    fun title(context: Context, title: String, ink: Ink): View = android.view.ContextThemeWrapper(context, R.style.DialogSafeText).let { safe ->
        // OneUI/Android 17: a bare TextView resolving the theme default textAppearance can fail
        // (UnsupportedOperationException: Can't convert to ComplexColor), so dialog text is built
        // under a theme with explicit literal styles. Every visual property is set explicitly below.
        LinearLayout(safe).apply {
        tag = TITLE_TAG
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(ink.faint)
        addView(TextView(safe).apply {
            text = title
            textSize = 19f
            setTextColor(ink.accent)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
            val compact = context.resources.configuration.screenHeightDp < 520
            setPadding(dp(context, 20), dp(context, if (compact) 12 else 18), dp(context, 20), dp(context, if (compact) 10 else 16))
        }, LinearLayout.LayoutParams(-1, -2))
        addView(View(context).apply { setBackgroundColor(ink.accent) }, LinearLayout.LayoutParams(-1, dp(context, 2)))
        }
    }

    fun rowBackground(ink: Ink): RippleDrawable {
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_activated), ColorDrawable(ink.faint))
            addState(intArrayOf(android.R.attr.state_checked), ColorDrawable(ink.faint))
            addState(intArrayOf(android.R.attr.state_selected), ColorDrawable(ink.faint))
            addState(intArrayOf(), ColorDrawable(ink.bg))
        }
        return RippleDrawable(ColorStateList.valueOf((ink.accent and 0x00ffffff) or 0x55000000), states, null)
    }

    /** Terminal-frame button background: dim outline, lights up to the accent while pressed. */
    fun buttonFrame(ink: Ink, context: Context): StateListDrawable {
        fun frame(color: Int): GradientDrawable = GradientDrawable().apply {
            setColor(if (ink.trim == Trim.CLASSIC) Color.TRANSPARENT else ink.faint)
            setStroke(dp(context, if (ink.trim == Trim.PRINT) 2 else 1), color)
            when (ink.trim) {
                Trim.DIAL -> cornerRadius = dp(context, 16).toFloat()
                Trim.HULL -> {
                    val r = dp(context, 10).toFloat()
                    cornerRadii = floatArrayOf(r,r,0f,0f,r,r,0f,0f)
                }
                else -> Unit
            }
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), frame(ink.accent))
            addState(intArrayOf(), frame(ink.border))
        }
    }

    /** Outlined, centered terminal-style button; literal attributes keep OneUI theme chains out. */
    fun terminalButton(context: Context, ink: Ink, label: String, accent: Boolean = false): TextView =
        TextView(context).apply {
            text = label
            isAllCaps = false
            typeface = Typeface.create(Typeface.MONOSPACE, if (accent) Typeface.BOLD else Typeface.NORMAL)
            textSize = 15f
            setTextColor(ink.fg)
            gravity = Gravity.CENTER
            setPadding(dp(context, 16), dp(context, 10), dp(context, 16), dp(context, 10))
            background = buttonFrame(ink, context)
            isClickable = true
            minimumHeight = dp(context, 48)
        }

    fun body(view: View, ink: Ink) {
        if (view.tag == TITLE_TAG) return
        if (view is TextView) {
            view.setTextColor(ink.fg)
            view.typeface = Typeface.MONOSPACE
            if (view is CheckedTextView) view.checkMarkTintList = ColorStateList.valueOf(ink.accent)
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) body(view.getChildAt(i), ink)
    }

    private class StyledRows(private val source: ListAdapter, private val ink: Ink) : ListAdapter by source {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            source.getView(position, convertView, parent).apply {
                // Style before ListView measures a row; retain the style and ripple on reuse.
                if (tag != ROW_TAG) {
                    body(this, ink)
                    minimumHeight = dp(context, 56)
                    setPaddingRelative(dp(context, 20), dp(context, 14), dp(context, 20), dp(context, 14))
                    background = rowBackground(ink)
                    tag = ROW_TAG
                }
            }
    }

    fun style(dialog: AlertDialog, ink: Ink) {
        dialog.window?.setBackgroundDrawable(ColorDrawable(ink.bg))
        dialog.window?.decorView?.let { body(it, ink) }
        dialog.listView?.apply {
            divider = ColorDrawable(ink.border)
            dividerHeight = dp(context, 1)
            selector = rowBackground(ink)
            val source = adapter
            if (source != null && source !is StyledRows) adapter = StyledRows(source, ink)
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(ink.accent)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(ink.fg)
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(ink.accent)
        dialog.window?.setLayout(
            minOf(dialog.context.resources.displayMetrics.widthPixels - dp(dialog.context, 32), dp(dialog.context, 560)),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }
}