package dev.phosphor.launcher

import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import kotlin.math.roundToInt

internal data class TerminalText(val rect: RectF, val label: String)

/** Exposes the same frame and clipped hit boxes used by direct touch. */
internal class TerminalAccessibility(
    private val view: View,
    private val transitioning: () -> Boolean,
) : AccessibilityNodeProvider() {
    private val manager = view.context.getSystemService(AccessibilityManager::class.java)
    private val location = IntArray(2)
    private var targets: List<TouchTarget> = emptyList()
    private var texts: List<TerminalText> = emptyList()
    private var scale = 1f
    private var page: String? = null
    private var pageIndex = -1
    private var pageCount = -1
    private var focused = View.NO_ID
    private var hovered = View.NO_ID

    init {
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun resetDescription() { page = null }

    fun update(
        targets: List<TouchTarget>, texts: List<TerminalText>, scale: Float, page: String, index: Int, count: Int,
        editing: Boolean,
    ) {
        val section = if (editing) "editor" else page
        val sectionChanged = this.page != section || pageIndex != index || pageCount != count
        // The indices describe this frame, not permanent widget identities. Do
        // not leave focus on another app after a scrolled row changes identity.
        if (focused != View.NO_ID && (sectionChanged || changed(focused, targets, texts))) clearFocus()
        if (hovered != View.NO_ID && (sectionChanged || changed(hovered, targets, texts))) changeHover(View.NO_ID)
        val subtreeChanged = manager?.isEnabled == true && !sectionChanged && (
            this.scale != scale || buttonsChanged(this.targets, targets) || this.texts != texts
        )
        this.targets = targets
        this.texts = texts
        this.scale = scale
        if (sectionChanged) {
            this.page = section
            pageIndex = index
            pageCount = count
            view.contentDescription = if (editing) L10n.text(R.string.term_editor_title)
                else L10n.text(R.string.term_page_accessibility, L10n.pageName(page), index + 1, count)
        } else if (subtreeChanged) {
            view.sendAccessibilityEventUnchecked(AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED).apply {
                contentChangeTypes = AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE
            })
        }
    }

    private fun buttonsChanged(previous: List<TouchTarget>, next: List<TouchTarget>): Boolean {
        if (previous.size != next.size) return true
        for (i in previous.indices) {
            val a = previous[i]
            val b = next[i]
            if (a.label != b.label || a.rect != b.rect || (a.hold != null) != (b.hold != null)
                || a.swipeUp?.label != b.swipeUp?.label) return true
        }
        return false
    }

    private fun label(id: Int, buttons: List<TouchTarget>, text: List<TerminalText>) =
        if (id >= TEXT_ID_BASE) text.getOrNull(id - TEXT_ID_BASE)?.label else buttons.getOrNull(id - 1)?.label

    private fun changed(id: Int, next: List<TouchTarget>, nextText: List<TerminalText>) =
        label(id, targets, texts) != label(id, next, nextText)

    override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
        val visible = Rect()
        if (id == View.NO_ID) {
            return AccessibilityNodeInfo.obtain(view).apply {
                view.onInitializeAccessibilityNodeInfo(this)
                if (!transitioning() && view.getLocalVisibleRect(visible)) {
                    val bounds = Rect()
                    for (i in targets.indices) {
                        setBounds(bounds, targets[i].rect)
                        if (Rect.intersects(bounds, visible)) addChild(view, i + 1)
                    }
                    for (i in texts.indices) {
                        setBounds(bounds, texts[i].rect)
                        if (Rect.intersects(bounds, visible)) addChild(view, TEXT_ID_BASE + i)
                    }
                }
            }
        }
        if (transitioning() || !view.getLocalVisibleRect(visible)) return null
        val target = if (id < TEXT_ID_BASE) targets.getOrNull(id - 1) else null
        val readOnly = if (id >= TEXT_ID_BASE) texts.getOrNull(id - TEXT_ID_BASE) else null
        val rect = target?.rect ?: readOnly?.rect ?: return null
        val label = target?.label ?: readOnly?.label
        val bounds = Rect()
        setBounds(bounds, rect)
        if (!bounds.intersect(visible)) return null
        return AccessibilityNodeInfo.obtain().apply {
            setSource(view, id)
            setParent(view)
            packageName = view.context.packageName
            className = if (target != null) BUTTON_CLASS else TEXT_CLASS
            text = label
            if (target != null) contentDescription = label
            isClickable = target != null
            isLongClickable = target?.hold != null
            isFocusable = true
            isAccessibilityFocused = focused == id
            isVisibleToUser = true
            isEnabled = true
            if (isClickable) addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
            if (isLongClickable) addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK)
            target?.swipeUp?.let { addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.dock_swipe, it.label)) }
            addAction(if (isAccessibilityFocused) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS
                else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
            setBoundsInParent(bounds)
            view.getLocationOnScreen(location)
            bounds.offset(location[0], location[1])
            setBoundsInScreen(bounds)
        }
    }

    private fun setBounds(bounds: Rect, r: RectF) {
        bounds.set((r.left * scale).roundToInt(), (r.top * scale).roundToInt(), (r.right * scale).roundToInt(), (r.bottom * scale).roundToInt())
    }

    override fun findFocus(focus: Int): AccessibilityNodeInfo? =
        if (focus == AccessibilityNodeInfo.FOCUS_ACCESSIBILITY && focused != View.NO_ID) createAccessibilityNodeInfo(focused) else null

    override fun performAction(id: Int, action: Int, args: Bundle?): Boolean {
        if (id == View.NO_ID) return view.performAccessibilityAction(action, args)
        if (transitioning()) return false
        if (label(id, targets, texts) == null) return false
        val target = if (id < TEXT_ID_BASE) targets.getOrNull(id - 1) else null
        return when (action) {
            AccessibilityNodeInfo.ACTION_CLICK -> {
                val click = target?.click ?: return false
                click()
                send(id, AccessibilityEvent.TYPE_VIEW_CLICKED)
                true
            }
            R.id.dock_swipe -> {
                val swipe = target?.swipeUp ?: return false
                swipe.run()
                send(id, AccessibilityEvent.TYPE_VIEW_CLICKED)
                true
            }
            AccessibilityNodeInfo.ACTION_LONG_CLICK -> {
                val hold = target?.hold ?: return false
                hold()
                send(id, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED)
                true
            }
            AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                if (focused == id || manager?.isEnabled != true) return false
                clearFocus()
                focused = id
                send(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                view.invalidate()
                true
            }
            AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                if (focused != id) return false
                clearFocus()
                view.invalidate()
                true
            }
            else -> false
        }
    }

    fun dispatchHover(event: MotionEvent): Boolean {
        if (manager?.isTouchExplorationEnabled != true) return false
        val next = when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                if (transitioning()) View.NO_ID else {
                    val x = event.x / scale
                    val y = event.y / scale
                    val textIndex = texts.indexOfLast { it.rect.contains(x, y) }
                    if (textIndex >= 0) TEXT_ID_BASE + textIndex else {
                        val index = targets.indexOfLast { it.rect.contains(x, y) }
                        if (index < 0) View.NO_ID else index + 1
                    }
                }
            }
            MotionEvent.ACTION_HOVER_EXIT -> View.NO_ID
            else -> return false
        }
        val handled = next != View.NO_ID || hovered != View.NO_ID
        changeHover(next)
        return handled
    }

    private fun clearFocus() {
        val previous = focused
        focused = View.NO_ID
        send(previous, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
    }

    private fun changeHover(next: Int) {
        if (next == hovered) return
        val previous = hovered
        hovered = next
        send(next, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
        send(previous, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
    }

    private fun send(id: Int, type: Int) {
        if (manager?.isEnabled != true) return
        val label = label(id, targets, texts) ?: return
        val parent = view.parent ?: return
        val event = AccessibilityEvent.obtain(type).apply {
            setSource(view, id)
            packageName = view.context.packageName
            className = if (id >= TEXT_ID_BASE) TEXT_CLASS else BUTTON_CLASS
            contentDescription = label
            isEnabled = true
        }
        parent.requestSendAccessibilityEvent(view, event)
    }

    private companion object {
        const val BUTTON_CLASS = "android.widget.Button"
        const val TEXT_CLASS = "android.widget.TextView"
        const val TEXT_ID_BASE = 1 shl 24
    }
}
