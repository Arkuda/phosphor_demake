package dev.phosphor.launcher

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Typeface
import android.net.Uri
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalTime
import java.time.format.DateTimeFormatter

internal class ThemeStudio(private val host: MainActivity) {
    private val prefs get() = host.prefs
    var exporting: ThemePack? = null
    private fun text(id: Int) = L10n.text(id)
    private fun dp(value: Int) = NativeDialogs.dp(host, value)
    private fun alive() = !host.isDestroyed && !host.isFinishing

    fun current() = preview(ThemePacks.capture(prefs, text(R.string.packs_current)))

    fun importFile() = selectDocument(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), IMPORT)

    private fun selectDocument(intent: Intent, request: Int) {
        try {
            host.startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), request)
        } catch (_: android.content.ActivityNotFoundException) {
            exporting = null
            host.toast(text(R.string.menus_no_handler))
        }
    }

    private fun export(pack: ThemePack) {
        exporting = pack
        val file = pack.name.replace(Regex("[^\\p{L}\\p{N}_. -]"), "_").trim('.')
        selectDocument(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream")
            .putExtra(Intent.EXTRA_TITLE, "${file.ifBlank { "phosphor" }}.phosphor-theme"), EXPORT)
    }

    fun result(request: Int, result: Int, uri: Uri?) {
        val pack = exporting
        exporting = null
        if (result != Activity.RESULT_OK || uri == null) {
            host.toast(text(R.string.menus_backup_cancelled))
            return
        }
        if (request == EXPORT) {
            if (pack == null) { host.toast(text(R.string.packs_export_failed)); return }
            BackupStore.writeAsync(host, uri, pack.encode()) { ok, _ ->
                if (alive()) host.toast(text(if (ok) R.string.packs_exported else R.string.packs_export_failed))
            }
            return
        }
        Thread {
            val read = BackupImport.readCapped(host, uri)
            val incoming = if (read is BackupImport.Read.Ok) ThemePacks.decode(read.text) else null
            host.runOnUiThread {
                if (!alive()) return@runOnUiThread
                if (incoming != null) preview(incoming, importing = true)
                else host.toast(text(if (read is BackupImport.Read.Failed) R.string.menus_backup_read_failed else R.string.packs_invalid))
            }
        }.start()
    }

    fun preview(original: ThemePack, saved: Boolean = false, importing: Boolean = false) {
        val root = TerminalOverlay.panel(host, original.ink)
        // DecorView has already consumed the navigation inset before this overlay is added.
        val decor = host.window.decorView
        fun reserveNavigationBar() {
            val insets = decor.rootWindowInsets ?: return
            @Suppress("DEPRECATION")
            val bottom = if (android.os.Build.VERSION.SDK_INT >= 30)
                insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
            else insets.stableInsetBottom
            root.setPadding(0, 0, 0, bottom)
        }
        reserveNavigationBar()
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> reserveNavigationBar() }
        var draft = original
        var scroll: ScrollView? = null
        val sample = Preview(host)
        fun close() = TerminalOverlay.close(root)
        fun store(overwrite: Boolean) {
            val library = ThemePacks.saved(prefs).toMutableList()
            if (overwrite) {
                val index = library.indexOf(original)
                if (index < 0) return
                library[index] = draft
                ThemePacks.save(prefs, library)
                close()
                return
            }
            if (library.size >= ThemePacks.LIMIT) { host.toast(text(R.string.packs_full)); return }
            host.inputLine(text(R.string.packs_name), ThemePacks.uniqueName(draft.name, library), "") { answer ->
                val name = answer.trim()
                if (!ThemePacks.validName(name)) host.toast(text(R.string.packs_bad_name))
                else {
                    val entry = draft.copy(name = ThemePacks.uniqueName(name, library))
                    ThemePacks.save(prefs, library + entry)
                    host.toast(L10n.text(R.string.packs_added, entry.name))
                    close()
                }
            }
        }
        fun render() {
            val offset = scroll?.scrollY ?: 0
            val ink = draft.ink
            val ctx = TerminalOverlay.safe(host)
            root.removeAllViews()
            root.setBackgroundColor(ink.bg)
            root.addView(TerminalOverlay.header(host, ink, draft.name) { close() })
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            (sample.parent as? LinearLayout)?.removeView(sample)
            sample.update(draft)
            col.addView(sample, LinearLayout.LayoutParams(-1, dp(219)))
            fun row(label: String, color: Int = ink.fg, action: () -> Unit) {
                col.addView(TerminalOverlay.divider(host, ink), LinearLayout.LayoutParams(-1, dp(1)))
                col.addView(TextView(ctx).apply {
                    text = label
                    typeface = Typeface.MONOSPACE
                    textSize = 16f
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(48)
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                    setTextColor(color)
                    background = NativeDialogs.rowBackground(ink)
                    setOnClickListener { action() }
                })
            }
            fun change(key: String, value: Any) {
                draft = draft.copy(values = draft.values + (key to value))
                render()
            }
            fun option(key: String, title: Int, label: (String) -> String = L10n::valueName) {
                val selected = draft.values.getValue(key) as String
                row("${text(title)} · ${label(selected)}") {
                    val items = BackupCodec.field(key)!!.allowed!!.toList()
                    TerminalOverlay.list(host, ink, text(title), items.map {
                        if (it == selected) "● ${label(it)}" else label(it)
                    }) { change(key, items[it]) }
                }
            }
            fun toggle(key: String, title: Int) {
                val checked = draft.values.getValue(key) as Boolean
                row("${text(title)} · ${L10n.onOff(checked)}") { change(key, !checked) }
            }
            if (saved) row(text(R.string.packs_update), ink.accent) { store(true) }
            row(text(if (importing) R.string.packs_add else R.string.packs_save_copy), ink.bright) { store(false) }
            row(text(R.string.packs_export), ink.bright) { export(draft) }
            option("theme", R.string.menus_theme)
            option("clockFont", R.string.menus_clock_font)
            option("weather_art", R.string.menus_ascii_weather) { WeatherArtStyle.fromKey(it).label }
            toggle("worldBackdrop", R.string.living_backdrop)
            if (draft.values["worldBackdrop"] == true) {
                val moving = draft.values["pageAnimation"] != "none"
                row("${text(R.string.menus_page_animation)} · ${L10n.onOff(moving)}") {
                    change("pageAnimation", if (moving) "none" else "terminal")
                }
                val sector = draft.values["worldSector"] as Int
                row(L10n.text(R.string.living_origin, sample.world.sectorName(sector))) {
                    host.choose(text(R.string.page_living), (0..3).map(sample.world::sectorName)) { change("worldSector", it) }
                }
            } else {
                option("pageAnimation", R.string.menus_page_animation) { PageAnimation.fromKey(it).label }
                if (WinterAtmosphere.active(ink)) {
                    val levels = listOf(R.string.common_off, R.string.menus_winter_low, R.string.menus_winter_mid, R.string.menus_winter_high).map(::text)
                    for ((key, title) in WinterAtmosphere.controls(ink)) {
                        row("${text(title)} · ${levels[draft.values[key] as? Int ?: 2]}") { host.choose(text(title), levels) { change(key, it) } }
                    }
                } else option("ambience", R.string.menus_ambience)
            }
            option("lines", R.string.menus_lines)
            toggle("frames", R.string.menus_frames)
            toggle("crt", R.string.menus_crt)
            option("themeCue", R.string.packs_cue) { text(when (it) {
                "dial" -> R.string.packs_dial
                "step" -> R.string.packs_step
                "key" -> R.string.packs_key
                else -> R.string.packs_click
            }) }
            if (saved) row(text(R.string.packs_delete), ink.warn) {
                TerminalOverlay.message(host, ink, text(R.string.packs_delete), original.name,
                    text(R.string.common_remove), {
                        ThemePacks.save(prefs, ThemePacks.saved(prefs) - original)
                        close()
                    }, text(R.string.common_cancel))
            }
            scroll = TerminalOverlay.scrollable(host, col).also { list ->
                root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
                if (offset > 0) list.post { list.scrollTo(0, offset) }
            }
            root.addView(TerminalOverlay.button(host, ink, text(R.string.packs_apply)) {
                draft.applyTo(prefs)
                close()
                host.closeSettingsMenu()
                host.redraw()
            }.apply { minimumHeight = dp(48) }, LinearLayout.LayoutParams(-1, -2))
        }
        render()
        host.setWeatherPreviewVisible(true)
        TerminalOverlay.push(host, root) { host.setWeatherPreviewVisible(false) }
    }

    private class Preview(private val host: MainActivity) : View(host) {
        val world get() = host.weatherArtwork.world
        private val crt = CrtEffect()
        private val time = DateTimeFormatter.ofPattern(if (host.prefs.getBoolean("clock24", true)) "HH:mm" else "hh:mm")
        private lateinit var pack: ThemePack
        private var stamp = ""
        private var minute = -1L
        fun update(next: ThemePack) {
            pack = next
            setBackgroundColor(pack.ink.bg)
            invalidate()
        }
        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            if (hasWindowFocus) invalidate()
        }
        override fun onDraw(canvas: Canvas) {
            val s = minOf(width / 540f, height / 306f)
            if (s <= 0f) return
            val token = canvas.save()
            canvas.translate((width - 540*s)/2, (height - 306*s)/2)
            canvas.scale(s, s)
            val options = pack.values
            val u = TerminalUi(canvas, pack.ink, 540f, 306f, SystemClock.uptimeMillis()/1000f,
                frames = options["frames"] as Boolean, lines = options["lines"] as String)
            val now = System.currentTimeMillis() / 60000L
            if (minute != now) { stamp = time.format(LocalTime.now()); minute = now }
            if (options["worldBackdrop"] == true) {
                world.draw(u, 0f, 0f, 540f, 306f, (options["worldSector"] as Int).toFloat(), host.device.weather, host.device.saver)
                u.rect(0f, 0f, 540f, 306f, TerminalUi.withAlpha(u.ink.bg, 169))
            }
            else if (WinterAtmosphere.active(pack.ink)) {
                WinterAtmosphere.draw(u, host.device.saver, options["winterLight"] as? Int ?: 2,
                    options["winterFrost"] as? Int ?: 2, options["winterSnow"] as? Int ?: 2)
            } else drawAmbience(u, options["ambience"] as String)
            u.panel("phosphor", 16f, 10f, 508f, 286f, pack.name)
            u.clock(stamp, 39f, 53f, 462f, 86f, style = options["clockFont"] as String, shadow = true)
            val scene = canvas.save()
            canvas.clipRect(28f, 155f, 512f, 280f)
            host.weatherArtwork.draw(u, 28f, 155f, 484f, 125f, host.device.weather, pack.weather, host.device.saver)
            canvas.restoreToCount(scene)
            if (options["crt"] == true) crt.draw(u)
            canvas.restoreToCount(token)
            if (isShown && hasWindowFocus() && ValueAnimator.areAnimatorsEnabled()) postInvalidateDelayed(if (host.device.saver) 300 else 100)
        }
    }

    companion object {
        const val IMPORT = 46
        const val EXPORT = 47
    }
}
