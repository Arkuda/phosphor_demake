package dev.phosphor.launcher

import android.graphics.RectF
import android.os.SystemClock
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class CatCare { FEED, PLAY, PET, SLEEP, WAKE }

/** A wall-clock snapshot. No timer or background work is needed while the cat is offscreen. */
internal data class CatState(
    val at: Long,
    val food: Double = 76.0,
    val joy: Double = 72.0,
    val energy: Double = 84.0,
    val wakeAt: Long = 0L,
) {
    val asleep get() = wakeAt > at

    fun advance(now: Long): CatState {
        if (now == at) return this
        if (now < at) return copy(at = now, wakeAt = if (asleep) now + (wakeAt - at) else 0L)
        val hours = (now - at) / 3_600_000.0
        val rest = if (asleep) (min(now, wakeAt) - at) / 3_600_000.0 else 0.0
        // Cap energy *before* charging for awake time after an unattended nap.
        val rested = min(100.0, energy + rest * 50)
        return CatState(now, (food - hours * 5).coerceAtLeast(0.0), (joy - hours * 4).coerceAtLeast(0.0),
            (rested - (hours - rest) * 5).coerceAtLeast(0.0), if (now < wakeAt) wakeAt else 0L)
    }

    fun care(action: CatCare): CatState = when (action) {
        CatCare.FEED -> copy(food = min(100.0, food + 38), wakeAt = 0L)
        CatCare.PLAY -> copy(joy = min(100.0, joy + 34), food = (food - 4).coerceAtLeast(0.0),
            energy = (energy - 8).coerceAtLeast(0.0), wakeAt = 0L)
        CatCare.PET -> copy(joy = min(100.0, joy + 16))
        CatCare.SLEEP -> copy(wakeAt = at + 7_200_000L)
        CatCare.WAKE -> copy(wakeAt = 0L)
    }

    fun encode(): String = JSONObject().put("at", at).put("food", food).put("joy", joy)
        .put("energy", energy).put("wakeAt", wakeAt).toString()

    companion object {
        fun decode(json: String): CatState {
            val o = JSONObject(json)
            return CatState(o.getLong("at"), o.getDouble("food"), o.getDouble("joy"),
                o.getDouble("energy"), o.getLong("wakeAt"))
        }
    }
}

internal class PocketCat(private val host: MainActivity) {
    private val prefs get() = host.prefs
    private lateinit var state: CatState
    private var reaction: CatCare? = null
    private var reactionStart = 0L
    private val nameText = Readout()
    private val moodText = Readout()
    private val foodText = Readout()
    private val joyText = Readout()
    private val energyText = Readout()
    private val rename = {
        host.inputLine(L10n.text(R.string.cat_name_prompt), prefs.getString("cat_name", null).orEmpty(),
            L10n.text(R.string.cat_default_name)) { input ->
            val name = input.trim()
            val end = name.offsetByCodePoints(0, min(16, name.codePointCount(0, name.length)))
            prefs.edit().putString("cat_name", name.substring(0, end).ifEmpty { null }).apply()
        }
    }
    private val toggleHome = {
        prefs.edit().putBoolean("cat_companion", !prefs.getBoolean("cat_companion", false)).apply()
        host.redraw()
    }
    private val feed = { care(CatCare.FEED) }
    private val play = { care(CatCare.PLAY) }
    private val pet = { care(CatCare.PET) }
    private val sleep = { care(CatCare.SLEEP) }
    private val wake = { care(CatCare.WAKE) }

    private fun save() = prefs.edit().putString("cat_state", state.encode()).apply()

    private fun refresh(now: Long) {
        if (!::state.isInitialized) {
            val raw = prefs.getString("cat_state", null)
            state = if (raw != null) CatState.decode(raw) else CatState(now)
            if (raw == null) save()
        }
        val backwards = now < state.at
        if (backwards || now - state.at >= 60_000L || state.asleep && now >= state.wakeAt) {
            state = state.advance(now)
            if (backwards) save()
        }
    }

    private fun care(action: CatCare) {
        state = state.advance(System.currentTimeMillis()).care(action)
        save()
        reaction = action
        reactionStart = SystemClock.elapsedRealtime()
        host.redraw()
    }

    private fun mood(): Int = when (reaction) {
        CatCare.FEED -> R.string.cat_fed
        CatCare.PLAY -> R.string.cat_played
        CatCare.PET -> R.string.cat_petted
        CatCare.SLEEP -> R.string.cat_napping
        CatCare.WAKE -> R.string.cat_awake
        null -> when {
            state.asleep -> R.string.cat_asleep
            state.food < 30 -> R.string.cat_hungry
            state.energy < 25 -> R.string.cat_tired
            state.joy < 35 -> R.string.cat_bored
            state.food >= 65 && state.joy >= 65 && state.energy >= 60 -> R.string.cat_happy
            else -> R.string.cat_calm
        }
    }

    fun draw(u: TerminalUi, x: Float, y: Float, w: Float, h: Float) {
        refresh(System.currentTimeMillis())
        val age = (SystemClock.elapsedRealtime() - reactionStart) / 1000f
        if (age >= 3f) reaction = null
        val gap = min(12f, h * .012f)
        val header = min(64f, h * .095f)
        val row = min(68f, h * .105f)
        val stats = min(86f, h * .116f)
        val status = min(48f, h * .075f)
        val actionY = y + h - 3 * row - 2 * gap
        val statsY = actionY - gap - stats
        val captionY = statsY - gap - status
        val roomY = y + header + gap
        val name = prefs.getString("cat_name", null) ?: L10n.text(R.string.cat_default_name)
        val nameSize = min(30f * u.fontScale, header * .58f)
        val nameW = w * .6f
        u.text(name, x, y + (header - nameSize) / 2, nameSize / u.fontScale, u.ink.bright, nameW - gap)
        nameText.place(u, name, x, y, nameW - gap, header)
        button(u, R.string.cat_rename, x + nameW, y, w - nameW, header, rename)

        room(u, x, roomY, w, captionY - roomY, age)
        val caption = L10n.text(mood())
        centered(u, caption, x, captionY, w, status, if (reaction == null) u.ink.fg else u.ink.bright)
        moodText.place(u, caption, x, captionY, w, status)
        val stride = (w + gap) / 3
        foodText.meter(u, R.string.cat_food, state.food, x, statsY, stride - gap, stats)
        joyText.meter(u, R.string.cat_joy, state.joy, x + stride, statsY, stride - gap, stats)
        energyText.meter(u, R.string.cat_energy, state.energy, x + 2 * stride, statsY, stride - gap, stats)

        val half = (w - gap) / 2
        val right = x + half + gap
        val next = actionY + row + gap
        button(u, R.string.cat_feed, x, actionY, half, row, feed)
        button(u, R.string.cat_play, right, actionY, half, row, play)
        button(u, R.string.cat_pet, x, next, half, row, pet)
        if (state.asleep) button(u, R.string.cat_wake, right, next, half, row, wake)
        else button(u, R.string.cat_sleep, right, next, half, row, sleep)
        val enabled = prefs.getBoolean("cat_companion", false)
        button(u, if (enabled) R.string.cat_home_on else R.string.cat_home_off, x, next + row + gap, w, row, toggleHome)
        if (enabled) u.rect(x, next + row + gap, 4f, row, u.ink.accent)
    }

    private fun centered(u: TerminalUi, text: String, x: Float, y: Float, w: Float, h: Float, color: Int) {
        val size = min(21f * u.fontScale, min(h * .56f, (w - 12) / (.63f * text.length)))
        val font = size / u.fontScale
        u.text(text, x + (w - u.textWidth(text, font)) / 2, y + (h - size) / 2, font, color)
    }

    private fun button(u: TerminalUi, id: Int, x: Float, y: Float, w: Float, h: Float, click: () -> Unit) {
        val label = L10n.text(id)
        u.rect(x, y, w, h, u.ink.faint)
        centered(u, label, x, y, w, h, u.ink.fg)
        u.hit(label, x, y, w, h, click = click)
    }

    // Keep the previous frame's accessibility nodes immutable; replace only changed readouts.
    private class Readout {
        private var node: TerminalText? = null
        private var title = ""
        private var value = -1
        var number = ""
            private set

        fun place(u: TerminalUi, label: String, x: Float, y: Float, w: Float, h: Float, percent: Int = -1) {
            val rect = node?.rect
            if (rect == null || title != label || value != percent ||
                rect.left != x || rect.top != y || rect.right != x + w || rect.bottom != y + h) {
                title = label
                value = percent
                number = if (percent < 0) "" else "$percent%"
                node = TerminalText(RectF(x, y, x + w, y + h), if (percent < 0) label else "$label $number")
            }
            u.accessText.add(node!!)
        }
    }

    private fun Readout.meter(u: TerminalUi, id: Int, amount: Double, x: Float, y: Float, w: Float, h: Float) {
        val color = if (amount < 30) u.ink.warn else u.ink.fg
        val label = L10n.text(id)
        val font = min(18f * u.fontScale, min(h * .36f, w / 7.6f))
        place(u, label, x, y, w, h, amount.roundToInt())
        u.text(label, x, y + h * .35f - font / 2, font / u.fontScale, u.ink.fg)
        u.text(number, x + w - u.textWidth(number, font / u.fontScale), y + h * .35f - font / 2, font / u.fontScale, color)
        val barHeight = min(13f, h * .2f)
        u.rect(x, y + h * .66f, w, barHeight, u.ink.faint)
        u.rect(x, y + h * .66f, w * amount.toFloat() / 100, barHeight, color)
        for (i in 1..9) u.rect(x + i * w / 10 - 1f, y + h * .66f, 2f, barHeight, u.ink.bg)
    }

    private fun room(u: TerminalUi, x: Float, y: Float, w: Float, h: Float, age: Float) {
        val saved = u.canvas.save()
        u.canvas.clipRect(x, y, x + w, y + h)
        val floor = y + h * .88f
        val cx = x + w * .47f
        val font = min(h * .066f, w * .057f)
        val cell = u.textWidth("M", font / u.fontScale)
        val ink = u.ink
        u.rect(x, y, w, h, ink.bg)
        nightWindow(u, x + .19f * w, y + .02f * h, .62f * w, .19f * h)
        u.line(x, y + .76f * h, x + w, y + .76f * h, ink.border)
        for (i in 0..6) {
            val dx = (i - 3) * w / 7
            u.line(cx + dx, y + .76f * h, cx + 1.5f * dx, y + h, ink.faint, 2f)
        }
        val small = min(w * .028f, h * .065f)
        for (i in plant.indices) u.text(plant[i], x + w * .03f, y + .79f * h - (plant.size - i) * small,
            small / u.fontScale, ink.dim)
        for (i in 0..4) {
            val edge = cell * (10.5f + i * .6f)
            val ry = floor + (i - 1) * font * .28f
            u.line(cx - edge, ry, cx + edge, ry, if (i == 0 || i == 4) ink.border else ink.faint, 2f)
        }

        val playing = reaction == CatCare.PLAY
        val bounce = if (playing) abs(sin(age * 6.283185f)) else 0f
        val ballX = x + w * .86f + w * .025f * sin(u.time * 2f)
        val ballY = floor - font * (.5f + bounce * 4.5f)
        u.text("(@)", ballX, ballY, font * .83f / u.fontScale, ink.accent)
        val foodX = if (reaction == CatCare.FEED) cx - 3.5f * small * .6f else x + w * .09f
        u.text(if (state.food > 30) "\\_ooo_/" else "\\_____/", foodX, floor, small / u.fontScale, ink.fg)

        val foot = floor - bounce * font * .78f
        val blink = u.time % 4.7f < .21f
        val breath = sin(u.time * 3f) * font * .07f
        if (state.asleep) {
            for (i in curled.indices) u.text(curled[i], cx - cell * 9, foot - (curled.size - i) * font + breath,
                font / u.fontScale, ink.bright)
            val drift = u.time % 2f / 2f
            u.text("z Z", cx + 3 * cell, foot - (6.6f + drift) * font, font / u.fontScale, ink.dim)
        } else {
            val eating = reaction == CatCare.FEED
            val eyes = when {
                blink || eating || state.energy < 25 -> " |   -     -   |"
                reaction == CatCare.PET -> " |   ^     ^   |"
                playing -> " |   O     O   |"
                state.food < 30 || state.joy < 35 -> " |   ;     ;   |"
                else -> " |   o     o   |"
            }
            val body = when {
                playing || reaction == CatCare.WAKE -> reaching
                u.time % 2.6f < 1.3f -> sitting
                else -> swishing
            }
            val left = cx - cell * 8.5f
            val nod = if (eating) font * (1.3f + .5f * sin(age * 12)) else breath
            val first = if (eating) 2 else 0
            for (i in first..body.lastIndex) u.text(body[i], left, foot - (4 - i) * font, font / u.fontScale, ink.fg)
            for (i in head.indices) {
                val line = when (i) {
                    3 -> eyes
                    5 -> if (eating) "  '._   o   _.'" else head[i]
                    else -> head[i]
                }
                u.text(line, left, foot - (10 - i) * font + nod, font / u.fontScale, ink.bright)
            }
            if (!eating) u.text("@", cx - cell * .5f, foot - 4 * font, font / u.fontScale, ink.accent)
        }
        if (reaction == CatCare.PET) u.text("<3", cx + 9 * cell, foot - font * (7f + age % 1f), font / u.fontScale, ink.accent)
        u.canvas.restoreToCount(saved)
        val catHeight = if (state.asleep) 6 * font else 10 * font
        u.hit(L10n.text(R.string.cat_pet), cx - 9 * cell, floor - catHeight, 18 * cell, catHeight, click = pet)
    }

    private fun nightWindow(u: TerminalUi, x: Float, y: Float, w: Float, h: Float) {
        val ink = u.ink
        u.rect(x, y, w, h, ink.faint)
        for (i in 1..16) {
            val sx = x + (i * 43 % 97) * w / 97f
            val sy = y + (i * 23 % 71) * h / 100f
            u.dot(sx, sy, 1f + .6f * sin(u.time * 2 + i), ink.dim)
        }
        val radius = min(h * .21f, w * .055f)
        u.dot(x + w * .8f, y + h * .35f, radius, ink.fg)
        u.dot(x + w * .8f + radius * .55f, y + h * .35f - radius * .3f, radius * .88f, ink.faint)
        for (i in 0..15) {
            val bh = h * (.12f + (i * 7 % 13) * .023f)
            u.rect(x + i * w / 16, y + h - bh, w / 16, bh, ink.bg)
            if (bh > 8f) u.dot(x + (i + .4f) * w / 16, y + h - bh + 5f, 1.1f, ink.accent)
        }
        for (i in 0..3) u.line(x + i * w / 3, y, x + i * w / 3, y + h, ink.border, 2f)
        u.line(x, y, x + w, y, ink.border, 2f)
        u.line(x - 6, y + h, x + w + 6, y + h, ink.border, 3f)
    }

    /** The caller leaves this narrow strip out of both dashboard layouts. No touch target. */
    fun companion(u: TerminalUi, bottom: Float) {
        refresh(System.currentTimeMillis())
        val phase = u.time % 36f
        val position = if (state.asleep) .7f else (min(phase, 36f - phase) / 14f).coerceAtMost(1f)
        val walking = !state.asleep && (phase < 14f || phase >= 22f)
        val stride = walking && u.time % .48f < .24f
        val size = 12.5f / u.fontScale
        val width = u.textWidth("~.___/\\_/\\", size)
        val x = 16f + position * (u.width - width - 32f)
        val saved = u.canvas.save()
        if (!state.asleep && phase > 18f) u.canvas.scale(-1f, 1f, x + width / 2, bottom)
        val ears = if (state.asleep) " /\\_/\\   z" else if (stride) "^.___/\\_/\\" else "~.___/\\_/\\"
        val paws = when {
            state.asleep -> "(-.- )___)"
            !walking -> "(_(_( ^.^)"
            stride -> "(_/_( o.o)"
            else -> "(_(_( o.o)"
        }
        u.text(ears, x, bottom - 25f - if (stride) 1f else 0f, size, u.ink.fg)
        u.text(paws, x, bottom - 13f, size, u.ink.bright)
        u.canvas.restoreToCount(saved)
    }

    companion object {
        const val COMPANION_HEIGHT = 28f
        private val plant = arrayOf("  _  _", " ( \\/ )", " _\\  /_", "(_ \\/ _)", "  \\||/", " [====]", "  \\__/")
        private val head = arrayOf(
            "   /\\       /\\",
            "  /  '-----'  \\",
            " |    / | \\    |",
            " |   o     o   |",
            "=|=    'v'    =|=",
            "  '._  `^'  _.'",
        )
        private val sitting = arrayOf("    /'-- --'\\     _", "   /  /   \\  \\  ,' )", "  (  |     |  )/ .'", "   '(\")---(\")'--'")
        private val swishing = arrayOf("    /'-- --'\\   _", "   /  /   \\  \\ ( )", "  (  |     |  )/ /", "   '(\")---(\")'--'")
        private val reaching = arrayOf("    /'-- --'\\   /\")", "   /  /    \\ '-' /", "  (  |      \\---'", "   '(\")----(_)")
        private val curled = arrayOf(
            "   /\\     /\\",
            "  /  '---'  \\___",
            " (  -     -  )  '-.",
            "=|=   `^'   =|=    \\",
            "  '._     _.'   _.-')",
            "    (\")(\")----'__.-'",
        )
    }
}
