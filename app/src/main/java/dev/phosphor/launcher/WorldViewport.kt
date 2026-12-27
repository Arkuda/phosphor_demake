package dev.phosphor.launcher

import android.animation.ValueAnimator
import android.os.SystemClock
import kotlin.math.min

/** The backdrop and the panorama share one camera. A normal swipe still changes
 * pages; on the panorama it visits the intervening sectors before exiting. */
internal class WorldViewport(private val host: MainActivity) {
    private val landscape = host.weatherArtwork.world
    private var start = 0f
    private var end = 0f
    private var started = -1L
    private var local: Int? = null
    private val prefs get() = host.prefs
    private val origin get() = prefs.getInt("worldSector", 0)

    private fun camera(): Float {
        val fraction = ((SystemClock.uptimeMillis() - started) / 650f).coerceIn(0f, 1f)
        return start + (end - start) * fraction * fraction * (3 - 2 * fraction)
    }

    private fun move(target: Int, direction: Int = 0) {
        if (started == -1L) {
            start = target.toFloat()
            end = start
            started = 0L
            return
        }
        if (end.toInt().mod(4) == target) return
        val offset = (target - end.toInt()).mod(4)
        val delta = if (offset > 2 || offset == 2 && direction < 0) offset - 4 else offset
        start = camera()
        end += delta
        started = SystemClock.uptimeMillis()
        if (host.device.saver || !ValueAnimator.areAnimatorsEnabled() || prefs.getString("pageAnimation", null) == "none") start = end
    }

    fun swipe(direction: Int, wrap: Boolean): Boolean {
        val target = (local ?: origin) + direction
        if (!wrap && target !in 0..3) return false
        select(target.mod(4), direction)
        return true
    }

    private fun select(index: Int, direction: Int = 0) {
        local = index
        move(index, direction)
        host.redraw()
    }

    fun background(u: TerminalUi, index: Int) {
        local = null
        move((origin + index).mod(4))
        landscape.draw(u, 0f, 0f, u.width, u.height, camera(), host.device.weather, host.device.saver)
        u.rect(0f, 0f, u.width, u.height, TerminalUi.withAlpha(u.ink.bg, if (u.ink.print) 211 else 169))
    }

    fun page(u: TerminalUi, y: Float, h: Float, pageIndex: Int) {
        val backdrop = prefs.getBoolean("worldBackdrop", false)
        val selected = local ?: (origin + if (backdrop) pageIndex else 0).mod(4)
        local = selected
        move(selected)
        val row = min(66f, h * .17f)
        val by = y + h - row
        val sceneH = by - y - 6f
        if (sceneH > 0) {
            val clip = u.canvas.save()
            u.canvas.clipRect(0f, y, u.width, by - 6f)
            landscape.draw(u, 0f, y, u.width, sceneH, camera(), host.device.weather, host.device.saver)
            u.canvas.restoreToCount(clip)
        }
        val title = landscape.sectorName(selected)
        u.button("‹", 16f, by, 76f, row) { select((selected + 3) % 4, -1) }
        u.button("${selected+1}/4 · $title  ▾", 98f, by, 344f, row) {
            val sectors = (0..3).map { if (it == selected) "● ${landscape.sectorName(it)}" else landscape.sectorName(it) }
            val options = listOf(L10n.text(R.string.living_origin, title),
                L10n.text(R.string.living_backdrop) + " · " + L10n.onOff(backdrop),
                L10n.text(R.string.menus_lock_screen) + " · " + L10n.onOff(prefs.getBoolean("lockWorld", false)))
            host.choose(L10n.pageName("living"), sectors + options) { item ->
                when (item) {
                    4 -> {
                        prefs.edit().putInt("worldSector", selected).apply()
                        host.toast(options.first())
                    }
                    5 -> prefs.edit().putBoolean("worldBackdrop", !backdrop).apply()
                    6 -> prefs.edit().putBoolean("lockWorld", !prefs.getBoolean("lockWorld", false)).apply()
                    else -> select(item)
                }
            }
        }
        u.button("›", 448f, by, 76f, row) { select((selected + 1) % 4, 1) }
    }
}
