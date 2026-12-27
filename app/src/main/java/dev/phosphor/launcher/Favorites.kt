package dev.phosphor.launcher

import org.json.JSONArray

/** Independent from the five-slot dock; selection and display order share one saved list. */
class Favorites(private val host: MainActivity) {
    private var source: String? = null
    private var keys: List<String> = emptyList()
    private var resolvedKeys: List<String>? = null
    private var resolvedApps: List<AppEntry>? = null
    private var resolved: List<AppEntry> = emptyList()

    internal var grid: Boolean
        get() = host.prefs.getBoolean("favorites_grid", false)
        set(value) { host.prefs.edit().putBoolean("favorites_grid", value).apply() }

    private fun load() {
        val raw = host.prefs.getString(PREF_KEY, null)
        if (raw == source) return
        source = raw
        keys = if (raw == null) emptyList() else try {
            val array = JSONArray(raw)
            List(array.length()) { array.optString(it) }.filter { it.isNotBlank() }.distinct()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun entries(): List<AppEntry> {
        load()
        val apps = host.device.apps
        if (resolvedKeys === keys && resolvedApps === apps) return resolved
        val installed = apps.associateBy { it.component.flattenToString() }
        resolved = keys.mapNotNull { installed[it] }
        resolvedKeys = keys
        resolvedApps = apps
        return resolved
    }

    /**
     * Most-launched installed apps that live in neither favorites nor the dock.
     * Ranked by persisted launch counts; the favorites page offers them at the
     * bottom and a tap pins the tapped one.
     */
    fun suggestions(): List<AppEntry> {
        load()
        val owned = keys.toSet() + host.dock.entries().filterNotNull().mapTo(mutableSetOf()) { it.component.flattenToString() }
        return host.device.apps.asSequence()
            .filter { it.component.flattenToString() !in owned }
            .filter { host.device.launchSuggestable(it.component.flattenToString()) }
            .sortedByDescending { host.device.launchCount(it.component.flattenToString()) }
            .take(3)
            .toList()
    }

    /** Clear the launch signal so this app leaves the suggestions strip. */
    fun dismissSuggestion(app: AppEntry) {
        host.device.resetLaunchCount(app.component.flattenToString())
        host.redraw()
    }

    fun isFavorite(app: AppEntry): Boolean {
        load()
        return app.component.flattenToString() in keys
    }

    fun toggle(app: AppEntry) {
        load()
        val key = app.component.flattenToString()
        save(if (key in keys) keys.filterNot { it == key } else keys + key)
    }

    fun edit() {
        val apps = entries()
        if (apps.size < 2) {
            chooseApps()
            return
        }
        host.choose(L10n.text(R.string.menus_favorite_apps), listOf(
            L10n.text(R.string.menus_choose_favorite_apps),
            L10n.text(R.string.menus_reorder_favorites)
        )) { if (it == 0) chooseApps() else reorder(apps) }
    }

    private fun reorder(apps: List<AppEntry>) {
        val positions = apps.mapIndexed { index, app -> "${index + 1} · ${app.label}" }
        host.choose(L10n.text(R.string.menus_reorder_favorites), positions) { from ->
            val choices = positions.mapIndexed { index, label -> if (index == from) "● $label" else label }
            host.choose(L10n.text(R.string.menus_move_favorite, apps[from].label), choices) move@{ to ->
                if (from == to) return@move
                load()
                val key = apps[from].component.flattenToString()
                val source = keys.indexOf(key)
                val target = keys.indexOf(apps[to].component.flattenToString())
                if (source >= 0 && target >= 0) {
                    val next = keys.toMutableList()
                    next.removeAt(source)
                    next.add(target, key)
                    save(next)
                }
            }
        }
    }

    private fun chooseApps() {
        load()
        if (host.device.apps.isEmpty()) {
            host.toast(L10n.text(R.string.menus_apps_loading))
            return
        }
        host.pickApps(L10n.text(R.string.menus_favorite_apps), keys) { selected -> save(selected) }
    }

    private fun save(next: List<String>) {
        host.prefs.edit().putString(PREF_KEY, JSONArray(next.distinct()).toString()).apply()
        host.redraw()
    }

    private companion object {
        const val PREF_KEY = "favorite_apps"
    }
}
