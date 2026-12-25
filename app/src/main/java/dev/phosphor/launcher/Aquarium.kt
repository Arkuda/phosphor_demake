package dev.phosphor.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import dev.phosphor.launcher.TerminalUi.Companion.withAlpha
import java.util.Random
import kotlin.math.*

/** A self-contained tank. Its clock only advances while the page is visible. */
internal class Aquarium(private val host: MainActivity) {
    private enum class Light(val label: Int, val sky: Int, val water: Int, val glint: Int, val kelp: Int, val coral: Int) {
        MOON(R.string.aquarium_moon, 0x193263, 0x0d4461, 0x90eeff, 0x44e4c4, 0xff928c),
        NEON(R.string.aquarium_neon, 0x44236e, 0x29215f, 0xf2a2ff, 0x4effd8, 0xff63c5),
        DUSK(R.string.aquarium_dusk, 0x984854, 0x44304e, 0xffcf80, 0x84e7bf, 0xff7959)
    }

    private var light = Light.MOON
    private var paused = false
    private var lastTime = -1f
    private var time = 0f
    private var left = 0f
    private var width = 0f
    private var height = 0f
    private var surface = 0f
    private var depth = 0f
    private var background: Bitmap? = null
    private val art = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val image = Paint(Paint.FILTER_BITMAP_FLAG)
    private val beam = Paint()
    private val path = Path()
    private val mesh = FloatArray((COLUMNS + 1) * (ROWS + 1) * 2)
    private val edit = host::editPage
    private val tap = { feed(((host.tapX - left) * WIDTH / width).coerceIn(0f, WIDTH)) }
    private val feedButton = { feed(WIDTH * .5f) }
    private val cycleLight = {
        light = Light.entries[(light.ordinal + 1) % Light.entries.size]
        paintBackground()
        host.redraw()
    }
    private val togglePause = {
        paused = !paused
        lastTime = -1f
        host.redraw()
    }

    fun draw(u: TerminalUi, x: Float, y: Float, w: Float, h: Float) {
        if (w <= 0f || h <= 0f) return
        val bar = min(h * .3f, max(48f, 24f * u.fontScale + 14f))
        val tank = h - bar - min(6f, h * .04f)
        left = x
        width = w
        val rows = (tank * WIDTH / w).roundToInt().coerceIn(440, 1280)
        if (height != rows.toFloat()) {
            height = rows.toFloat()
            surface = (height * .15f).coerceIn(86f, 162f)
            depth = height * .89f - surface
            background = Bitmap.createBitmap(WIDTH.toInt(), rows, Bitmap.Config.ARGB_8888)
            paintBackground()
        }
        val dt = u.time - lastTime
        lastTime = u.time
        if (!paused && dt > 0f && dt < .5f) {
            time += dt
            swim(dt)
        }
        val c = u.canvas
        val save = c.save()
        c.clipRect(x, y, x + w, y + tank)
        c.translate(x, y)
        c.scale(w / WIDTH, tank / height)
        c.drawBitmap(background!!, 0f, 0f, image)
        moonlight(c)
        plankton(c)
        shoal(c, .29f, 1f)
        shoal(c, .74f, -1f)
        jelly(c)
        kelp(c, false)
        bubbles(c)
        for (f in fish) drawFish(c, f)
        kelp(c, true)
        shell(c)
        for (p in food) if (p.active) {
            val py = surface + p.y * depth
            u.dot(p.x, py, 7f, withAlpha(0xffad43, 62))
            text(c, "*", p.x - 5f, py + 7f, 17f, 0xffdd85)
        }
        c.restoreToCount(save)
        u.hit(L10n.text(R.string.aquarium_drop), x, y, w, tank, hold = edit, click = tap)
        val by = y + h - bar
        val space = w - 8f
        u.button(L10n.text(R.string.aquarium_feed), x, by, space * .32f, bar, feedButton)
        u.button(L10n.text(light.label), x + space * .32f + 4f, by, space * .42f, bar, cycleLight)
        u.button(L10n.text(if (paused) R.string.aquarium_resume else R.string.aquarium_pause),
            x + space * .74f + 8f, by, space * .26f, bar, togglePause)
    }

    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, rgb: Int, alpha: Int = 255) {
        art.color = withAlpha(rgb, alpha)
        art.textSize = size
        c.drawText(s, x, y, art)
    }

    // Draw the dense, immobile glyphs once per viewport/light, not once per tick.
    private fun paintBackground() {
        val c = Canvas(background!!)
        val random = Random(107)
        val sky = withAlpha(light.sky, 255)
        val water = withAlpha(light.water, 255)
        val black = 0xff030918.toInt()
        art.alpha = 255
        art.shader = LinearGradient(0f, 0f, 0f, surface, black, sky, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, WIDTH, surface, art)
        art.shader = LinearGradient(0f, surface, 0f, surface + depth, water, black, Shader.TileMode.CLAMP)
        c.drawRect(0f, surface, WIDTH, height, art)
        val my = surface * .47f
        val r = surface * .285f
        art.shader = RadialGradient(MOON_X, my, r * 3.4f, withAlpha(light.glint, 180), 0, Shader.TileMode.CLAMP)
        c.drawCircle(MOON_X, my, r * 3.4f, art)
        art.shader = null
        repeat(78) {
            text(c, if (it % 13 == 0) "+" else ".", random.nextFloat() * WIDTH,
                random.nextFloat() * surface, 8f + random.nextInt(8), light.glint, 60 + random.nextInt(160))
        }
        art.color = withAlpha(light.glint, 155)
        c.drawCircle(MOON_X, my, r, art)
        for (j in -7..7) for (i in -11..11) {
            val dx = i / 11f
            val dy = j / 7f
            if (dx * dx + dy * dy > 1f) continue
            val crater = sin(dx * 7f + dy) + cos(dy * 9f - dx * 3f) + random.nextFloat()
            val mark = if (crater < -.55f) ":" else if (crater < .8f) "=" else "#"
            text(c, mark, MOON_X + (dx - .045f) * r, my + (dy + .09f) * r, r * .167f, 0xf1ffff)
        }
        // Low headlands against the horizon; a valley of sand between the reef walls.
        for (i in 0..84) {
            val x = i * 6f
            val edge = abs(x - WIDTH * .5f) / (WIDTH * .5f)
            val hill = edge * edge * (surface * .31f + 11f * sin(i * .33f)) + random.nextFloat() * 4f
            val ridge = surface - hill
            art.color = black
            c.drawRect(x, ridge, x + 6f, surface, art)
            text(c, if (i % 3 == 0) "^" else "~", x, ridge + 3f, 10f, light.glint, 86)
            val bank = depth * (.02f + edge.pow(3) * .32f) + sin(i * .37f) * 8f + random.nextInt(15)
            val floor = height * .89f + 7f * sin(i * .24f) - edge * edge * height * .047f
            var y = floor - bank
            while (y < floor) {
                val lit = (1f - (y - floor + bank) / max(1f, bank)).coerceIn(0f, 1f)
                text(c, ROCK[random.nextInt(ROCK.size)], x, y, 10f, light.glint, 16 + (lit * 64).toInt())
                y += 8f
            }
            y = floor
            while (y < height + 5f) {
                val sand = (height - y) / (height - floor)
                val ripple = sin(i * .34f + y * .21f + sin(i * .27f) * 2f)
                val ch = if (ripple > .7f) "_" else SAND[random.nextInt(SAND.size)]
                text(c, ch, x, y, 10f, light.glint, (sand * 93f).toInt() + random.nextInt(58))
                y += 8f
            }
        }
        repeat(16) { i ->
            val x = if (i % 2 == 0) random.nextFloat() * 171f else WIDTH - random.nextFloat() * 146f
            val base = height * (.87f + random.nextFloat() * .08f)
            val len = min(90f, depth * .15f) * (.44f + random.nextFloat())
            coral(c, x, base, len * .42f, (random.nextFloat() - .5f) * .7f, 3, 70 + i * 10)
        }
        beam.shader = LinearGradient(0f, surface, 0f, surface + depth * .87f,
            withAlpha(light.glint, 85), 0, Shader.TileMode.CLAMP)
    }

    private fun coral(c: Canvas, x: Float, y: Float, len: Float, angle: Float, level: Int, alpha: Int) {
        val dx = sin(angle) * len
        val dy = -cos(angle) * len
        val steps = max(1, (len / 5f).roundToInt())
        for (i in 0 until steps) {
            val k = i.toFloat() / steps
            text(c, if (level > 1) "Y" else "+", x + k * dx, y + k * dy, 7f + level, light.coral, alpha)
        }
        if (level == 0) text(c, "*", x + dx, y + dy, 11f, light.coral, alpha + 24)
        else {
            coral(c, x + dx, y + dy, len * .68f, angle - .51f, level - 1, alpha)
            coral(c, x + dx, y + dy, len * .73f, angle + .45f, level - 1, alpha)
        }
    }

    private fun moonlight(c: Canvas) {
        for (i in 0..6) {
            val phase = time * .24f + i * 3.1f
            val x = MOON_X + (i - 3) * 13f + sin(phase) * 9f
            val end = x + (i - 4.7f) * 63f + sin(phase * .73f) * 29f
            val half = 13f + 9f * sin(phase)
            path.rewind()
            path.moveTo(x, surface)
            path.lineTo(x + half * .55f, surface)
            path.lineTo(end + half * 2.5f, surface + depth * .88f)
            path.lineTo(end - half, surface + depth * .88f)
            path.close()
            beam.alpha = 100 + (47 * cos(phase)).toInt()
            c.drawPath(path, beam)
        }
        for (i in 0..10) {
            val x = 26f + (i * 131f) % 467f
            val y = 12f + (i * 39f) % (surface * .62f)
            text(c, if (i % 3 == 0) "*" else "+", x, y, 10f, 0xffffff, (123 + 100 * sin(time * 1.6f + i)).toInt())
        }
        for (i in 0..87) {
            val x = (i * 73f + 8f * sin(time * .71f + i)) % WIDTH
            val row = i % 5
            val y = surface + row * 5 + 2.5f * sin(x * .057f + time * 1.8f + row)
            val shine = 1f - min(1f, abs(x - MOON_X + 13f) / 80f)
            text(c, WAVES[i % WAVES.size], x, y, 12f, light.glint, (151 - row * 30 + shine * 124).toInt())
        }
    }

    private fun plankton(c: Canvas) {
        for (i in 0 until (depth * .22f).toInt()) {
            val x = (i * 137.62f + time * (1 + i % 5)) % WIDTH
            val y = surface + depth - (i * 58.77f + time * (2f + i % 7)) % depth
            val pulse = sin(i * 5.3f + time * .81f)
            text(c, if (i % 9 == 0) "+" else ".", x, y, 8f + i % 7, light.glint, (86 + 68 * pulse).toInt())
        }
    }

    private fun kelp(c: Canvas, near: Boolean) {
        for (i in KELP.indices) {
            if ((i % 2 == 0) != near) continue
            val n = (depth * KELP[i] / 10f).roundToInt()
            val root = if (i < 5) 12f + i * 24f else WIDTH - 10f - (i - 5) * 24f
            val base = height * (if (near) .956f else .89f)
            for (j in 0..n) {
                val f = j.toFloat() / n
                val phase = i * 3.8f + time * .79f - j * .39f
                val x = root + (4f + 12f * f) * sin(phase) + f * 13f * sin(i + time * .43f)
                val alpha = (if (near) 141 else 49) + (86 * f).toInt()
                val mark = when {
                    j == n -> " ^ "
                    j % 3 == 0 -> "<)|"
                    j % 3 == 1 -> " |(>"
                    cos(phase) > 0 -> " ("
                    else -> " )"
                }
                text(c, mark, x - 11f, base - j * 10f, 13f, light.kelp, alpha)
            }
        }
    }

    private fun bubbles(c: Canvas) {
        for (i in 0..33) {
            val rise = (i * .38197f + time * (.048f + .006f * (i % 6))) % 1f
            val x = VENTS[i % 3] + 8f * sin(i + rise * 27f) + 15f * sin(rise * 9f + time * .37f)
            val y = surface + (1f - rise) * depth
            val size = 8f + i % 5 + rise * 7f
            text(c, if (i % 4 == 0) "O" else "o", x, y, size, light.glint, 105 + i % 6 * 19)
            if (i % 4 == 0) text(c, "'", x + 1f, y - size * .14f, size * .68f, 0xecffff)
        }
    }

    private fun jelly(c: Canvas) {
        val x = WIDTH * .77f + 52f * sin(time * .19f)
        val y = surface + depth * (.48f + .11f * sin(time * .3f)) + 6f * cos(time * 2f)
        val save = c.save()
        c.translate(x, y)
        val pulse = sin(time * 2f)
        c.scale(1f + .12f * pulse, 1f - .09f * pulse)
        for (i in BELL.indices) text(c, BELL[i], -38f, 8f * i - 21f, 10.5f, light.glint, 156 - i * 16)
        for (i in 0..5) for (j in 0..5 + i % 3) {
            val wave = time * 1.6f - j * .72f + i
            val tx = -29f + 10f * i + (2 + j) * sin(wave)
            text(c, if (cos(wave) > 0) "(" else ")", tx, 14f + j * 7f, 10f, light.glint, 123 - j * 15)
        }
        c.restoreToCount(save)
    }

    private fun shoal(c: Canvas, lane: Float, sign: Float) {
        val group = (time * 16f + lane * 1100f) % (WIDTH + 216f) - 72f
        for (i in 0..8) {
            val x = group - i * 15f + 5f * sin(i + time)
            if (x < -40f || x > WIDTH + 40f) continue
            val y = surface + lane * depth + sin(time * .68f + i * .4f) * 14f + sin(i * 51f) * 26f
            text(c, if (sign > 0) "><(o>" else "<o)><", if (sign > 0) x else WIDTH - x, y,
                9f + i % 5, light.glint, 65 + i % 4 * 19)
        }
    }

    private fun shell(c: Canvas) {
        val y = height * .942f
        val x = VENTS[1] - 25f
        text(c, " .-^^^-.", x, y - 24f, 12f, light.coral)
        text(c, "(\\\\|||//)", x, y - 14f, 12f, light.coral)
        text(c, " `-._.-'", x, y + 3f, 12f, light.coral)
        art.color = withAlpha(light.glint, (62 + 33 * sin(time * 2)).toInt())
        c.drawCircle(x + 32f, y - 9f, 10f, art)
        text(c, "@", x + 26f, y - 3f, 19f, 0xffffe8)
    }

    private class Flake {
        var active = false
        var x = 0f
        var y = 0f
    }

    private class Fish(val lane: Float, var x: Float, val cruise: Float, val size: Float, val sprite: Bitmap) {
        var y = lane
        var heading = sign(cruise)
        var facing = heading
        var vx = cruise
        var vy = 0f
        var beat = lane * 5f
        var bite = 0f
    }

    // Each pattern faces right. Bright contour, scales, bands and eye are separate glyph inks.
    private val fish by lazy(LazyThreadSafetyMode.NONE) {
        arrayOf(
            Fish(.16f, 365f, -31f, .85f, sprite(0x54f5d6, 0x2698ea, arrayOf(
                "           __/^^-.",
                " |`-.  _.-'***###'--.._",
                "  >==><###########*(O )>",
                " /.-'  `-.._____..--'",
                "             \\/"
            ))),
            Fish(.39f, 117f, 18f, 1f, sprite(0xffbb60, 0xff7048, arrayOf(
                "              ___.-~",
                "           .-'**//",
                "   .--.  .'###*/'--.._",
                "  /:::/\\/***##:::#***#`.",
                " /.*./:::'**##:>>:**##(O)",
                " >==<::::***###::***##::=>",
                " \\*`-.__/`-..#**:.###.-'",
                "  `~--'      `-..--'",
                "             _/::/",
                "            `~~'"
            ))),
            Fish(.79f, 129f, 23f, .86f, sprite(0xff8eae, 0xcc62cd, arrayOf(
                "       .  ^ .",
                "     .'#***#`.",
                " |\\ /##*#*#**#\\",
                " | >**#*>>#*(O)>",
                " |/ \\:::.:::::/",
                "     `-.____.'",
                "         v  `"
            ))),
            Fish(.59f, 359f, -22f, 1.03f, sprite(0xaaeeff, 0x478fff, arrayOf(
                "            .-'",
                "          .'/|",
                "        .'##/|",
                "      .'*##**`.",
                " |`-./**|##|**#\\",
                "  >==:**|##|>>#(O>",
                " /.-'\\**|##|**#.'",
                "      `.*##**.'",
                "        \\##|`-.",
                "         \\#|  `.",
                "          `|   '"
            )))
        )
    }

    private fun sprite(body: Int, band: Int, pattern: Array<String>): Bitmap {
        val w = pattern.maxOf { it.length } * 6
        val h = pattern.size * 8
        val bitmap = Bitmap.createBitmap(w * 2, h * 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        c.scale(2f, 2f)
        art.alpha = 255
        art.shader = RadialGradient(w * .61f, h * .5f, h * .53f, withAlpha(body, 95), 0, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), art)
        art.shader = null
        art.textSize = 10f
        art.isFakeBoldText = true
        for (j in pattern.indices) {
            val s = pattern[j]
            for (i in s.indices) {
                val ch = s[i]
                if (ch == ' ') continue
                art.color = withAlpha(when (ch) {
                    '#' -> band
                    '*', ':', '=' -> body
                    else -> 0xf1fffa
                }, if (ch == ':') 190 else 255)
                c.drawText(s, i, i + 1, i * 6f, j * 8f + 7f, art)
            }
        }
        art.isFakeBoldText = false
        return bitmap
    }

    // Keep three drops in flight. One flake per fish avoids a pile-up at a single target.
    private val food by lazy(LazyThreadSafetyMode.NONE) { Array(fish.size * 3) { Flake() } }
    private var nextDrop = 0

    private fun feed(x: Float) {
        for (i in fish.indices) {
            val p = food[nextDrop + i]
            p.x = (x + (i - 1.5f) * 12f).coerceIn(9f, WIDTH - 9f)
            p.y = (17f + i * 8f) / depth
            p.active = true
        }
        nextDrop = (nextDrop + fish.size) % food.size
        host.redraw()
    }

    private fun swim(dt: Float) {
        for (i in fish.indices) {
            val f = fish[i]
            var target: Flake? = null
            var nearest = Float.MAX_VALUE
            for (j in i until food.size step fish.size) {
                val p = food[j]
                if (!p.active) continue
                p.y += dt * (19f + i * 4f) / depth
                p.x = (p.x + dt * (4f * sin(time * 2f + j) + (i - 1.5f) * 8f)).coerceIn(9f, WIDTH - 9f)
                if (p.y > 1f) { p.active = false; continue }
                val dist = abs(f.x - p.x) + abs(f.y - p.y) * depth
                if (dist < nearest) { nearest = dist; target = p }
            }
            val reach = f.sprite.width * f.size * .24f
            val wave = time * .77f + i * 2.4f
            val vx: Float
            val vy: Float
            if (target != null) {
                f.heading = when {
                    target.x < reach * 2 -> -1f
                    target.x > WIDTH - reach * 2 -> 1f
                    target.x >= f.x -> 1f
                    else -> -1f
                }
                val dx = target.x - f.x - reach * f.heading
                val dy = (target.y - f.y) * depth
                val gain = min(4.5f, (115f + i * 12) / max(1f, hypot(dx, dy)))
                vx = dx * gain
                vy = dy * gain
                if (abs(dx) < 12f && abs(dy) < 13f && f.facing * f.heading > .8f) {
                    target.active = false
                    f.bite = .7f
                }
            } else {
                if (f.x < reach + 20f) f.heading = 1f
                if (f.x > WIDTH - reach - 20f) f.heading = -1f
                vx = abs(f.cruise) * f.heading * (1f + .31f * cos(wave))
                vy = ((f.lane + .045f * sin(wave) + .022f * sin(wave * 2.2f) - f.y) * depth).coerceIn(-74f, 74f)
            }
            val ease = min(1f, dt * if (target != null) 5.5f else 2.7f)
            f.vx += (vx - f.vx) * ease
            f.vy += (vy - f.vy) * ease
            f.x = (f.x + dt * f.vx).coerceIn(reach, WIDTH - reach)
            f.y = (f.y + dt * f.vy / depth).coerceIn(.065f, .94f)
            f.facing += (f.heading - f.facing) * min(1f, dt * 4f)
            f.beat += dt * (3.4f + abs(f.vx) * .036f + i * .49f)
            f.bite = max(0f, f.bite - dt)
        }
    }

    private fun drawFish(c: Canvas, f: Fish) {
        val w = f.sprite.width * .5f
        val h = f.sprite.height * .5f
        val x = f.x
        val y = surface + f.y * depth
        val save = c.save()
        c.translate(x, y)
        val turn = if (f.facing < 0f) min(-.25f, f.facing) else max(.25f, f.facing)
        c.scale(f.size * turn, f.size)
        c.rotate((f.vy * .16f).coerceIn(-14f, 14f) + sin(f.beat * .55f) * 2.4f)
        // Flex the tail and dorsal fin while leaving the head and eye undisturbed.
        val flick = .07f * sin(f.beat)
        val flare = .08f * cos(f.beat)
        for (i in 0..COLUMNS) {
            val u = i.toFloat() / COLUMNS
            val tail = max(0f, 1f - u * 2.1f)
            val fin = 1f - abs(u - .5f) * 2f
            val px = w * (u - .5f + tail * flick)
            val span = h * (1f + fin * flare)
            val wave = if (tail > 0f) 6f * tail * sin(f.beat - u * 4f) else 0f
            for (j in 0..ROWS) {
                val index = (j * (COLUMNS + 1) + i) * 2
                mesh[index] = px
                mesh[index + 1] = (j.toFloat() / ROWS - .5f) * span + wave
            }
        }
        c.drawBitmapMesh(f.sprite, COLUMNS, ROWS, mesh, 0, null, 0, image)
        c.restoreToCount(save)
        if (f.bite > 0f) {
            val rise = (.7f - f.bite) * 44f
            text(c, "o *", x + f.facing * f.size * w * .45f - 10f, y - rise, 13f, 0xffdb79, (360 * f.bite).toInt())
        }
    }

    private companion object {
        const val WIDTH = 508f
        const val MOON_X = 319f
        const val COLUMNS = 8
        const val ROWS = 3
        val ROCK = arrayOf(".", ":", ";", "=", "+", "#")
        val SAND = arrayOf(".", ",", ":", "'", "~", ".", "o")
        val WAVES = arrayOf("~--", "~~", "=-.", "_~_", "---")
        val VENTS = floatArrayOf(72f, 275f, 442f)
        val KELP = floatArrayOf(.64f, .42f, .33f, .29f, .19f, .68f, .46f, .29f, .34f, .22f)
        val BELL = arrayOf("   .----.", " .'::**::`.", "/::.*..*.::\\", "(_/\\_/\\_/\\_)")
    }
}
