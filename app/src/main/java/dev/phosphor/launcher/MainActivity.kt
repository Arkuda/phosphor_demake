package dev.phosphor.launcher

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity(), LauncherHost {
    override val activity: Activity get() = this
    override lateinit var prefs: SharedPreferences
    override lateinit var device: DeviceRepository
    private lateinit var terminal: TerminalView
    internal val tapX: Float get() = terminal.tapX
    internal fun openPage(page: String) = terminal.showPage(page)
    private lateinit var search: EditText
    private lateinit var frame: FrameLayout
    private lateinit var pageTransition: PageTransition
    internal val isChangingPage: Boolean get() = ::pageTransition.isInitialized && pageTransition.isRunning
    lateinit var art: AsciiArt
        private set
    lateinit var dock: Dock
        private set
    lateinit var favorites: Favorites
        private set
    private var permissionDone: (() -> Unit)? = null
    private var pageSource:String?=null
    private var pageCache:List<String> = listOf("dashboard","weather","agenda","monitor","zen")
    private var voiceNote:VoiceNoteDialog?=null
    private var settingsMenu:SettingsMenu?=null
    internal val themeStudio by lazy { ThemeStudio(this) }
    internal val weatherArtwork by lazy { WeatherArtwork() }
    private var backCallback: OnBackInvokedCallback? = null
    private var pendingBackup: Pair<Set<BackupCodec.Section>, String>? = null
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "language") {
            L10n.refresh()
            if (::search.isInitialized) search.hint = L10n.text(R.string.menus_search_hint)
        }
        if (::terminal.isInitialized) {
            if (key == "theme" || key == null) applyInk()
            redraw()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        themeStudio.exporting?.let { outState.putString("exportingTheme", it.encode()) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getString("exportingTheme")?.let { themeStudio.exporting = ThemePacks.decode(it) }
        BakedWeatherRenderer.init(assets)
        prefs = getSharedPreferences("phosphor", MODE_PRIVATE)
        device = DeviceRepository(this) { if (::terminal.isInitialized) redraw() }
        migrateQuickVoiceNote()
        frame = FrameLayout(this)
        dock = Dock(this)
        favorites = Favorites(this)
        terminal = TerminalView(this)
        frame.addView(terminal, FrameLayout.LayoutParams(-1,-1))
        search = EditText(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 16f
            isSingleLine = true
            setPadding(12,0,12,0)
            hint = L10n.text(R.string.menus_search_hint)
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            visibility = View.GONE
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            addTextChangedListener(object: TextWatcher {
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) { terminal.query=s.toString();terminal.drawerScroll=0f;redraw() }
                override fun afterTextChanged(s:Editable?) {}
            })
            setOnEditorActionListener { _, _, _ -> terminal.launchFirst(); true }
        }
        frame.addView(search, FrameLayout.LayoutParams(-1,52).apply { topMargin=46 })
        frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            terminal.layoutDrawerSearch(search)
        }
        art = AsciiArt(this, frame)
        pageTransition = PageTransition(this, frame)
        val root = FrameLayout(this).apply {
            addView(frame, FrameLayout.LayoutParams(-1, -1))
            addView(pageTransition, FrameLayout.LayoutParams(-1, -1))
        }
        setContentView(root)
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        applyInk()
        if (Build.VERSION.SDK_INT >= 33) {
            val callback = OnBackInvokedCallback { handleBack() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            backCallback = callback
        }
    }
    private fun applyInk() {
        val ink=Inks.get(prefs.getString("theme","phosphor"))
        window.statusBarColor=ink.bg;window.navigationBarColor=ink.bg
        window.decorView.setBackgroundColor(ink.bg)
        if(Build.VERSION.SDK_INT>=29){window.isNavigationBarContrastEnforced=false;window.isStatusBarContrastEnforced=false}
        if(Build.VERSION.SDK_INT>=30)window.decorView.windowInsetsController?.setSystemBarsAppearance(
            if(ink.print)android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0,
            android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        window.decorView.systemUiVisibility=if(ink.print) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
        if(::search.isInitialized){search.setTextColor(ink.fg);search.setHintTextColor(ink.dim)}
    }
    override fun onResume() { super.onResume();device.start();art.resume();terminal.running=true;redraw() }
    override fun onWindowFocusChanged(hasFocus:Boolean){super.onWindowFocusChanged(hasFocus);if(hasFocus&&::prefs.isInitialized)applyInk()}
    override fun onPause() { voiceNote?.dismiss();finishPageTransition(true);terminal.running=false;art.pause();device.stop();super.onPause() }
    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) {
            backCallback?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
            backCallback = null
        }
        voiceNote?.dismiss()
        finishPageTransition()
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        art.close()
        terminal.close()
        TerminalOverlay.dismissAll(this)
        super.onDestroy()
    }
    override fun onNewIntent(intent:Intent) { super.onNewIntent(intent);closeSettingsMenu();drawer(false);terminal.home() }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() = handleBack()
    private fun handleBack() {
        if (TerminalOverlay.dismissTop(this)) return
        if (terminal.editor.active) terminal.editor.requestClose()
        else if (terminal.drawer) drawer(false)
        else terminal.home()
    }
    override fun redraw() { if(::terminal.isInitialized)terminal.postInvalidateOnAnimation() }
    fun openAgenda() { terminal.showPage("agenda") }
    override fun toast(message:String) { Toast.makeText(this,message,Toast.LENGTH_SHORT).show() }
    override fun open(intent:Intent) {
        try { startActivity(intent) } catch(e: android.content.ActivityNotFoundException) { toast(L10n.text(R.string.menus_no_handler)) } catch(e: SecurityException) { toast(L10n.text(R.string.menus_permission_required)) }
    }
    override fun input(title:String,initial:String,onDone:(String)->Unit) = inputDialog(title,initial,false,"",1,onDone)
    override fun inputNotes(initial:String,onDone:(String)->Unit) = inputDialog(L10n.text(R.string.tools_notes_title),initial,false,"",6,onDone)
    internal fun inputLine(title:String,initial:String,hint:String,onDone:(String)->Unit) = inputDialog(title,initial,true,hint,1,onDone)
    private fun inputDialog(title:String,initial:String,singleLine:Boolean,hint:String,minimumLines:Int,onDone:(String)->Unit) {
        val ink=Inks.get(prefs.getString("theme","phosphor"))
        TerminalOverlay.input(this,ink,title,initial,singleLine,hint,minimumLines){onDone(it);redraw()}
    }
    override fun choose(title:String,options:List<String>,onChoose:(Int)->Unit) {
        val ink=Inks.get(prefs.getString("theme","phosphor"))
        TerminalOverlay.list(this,ink,title,options){onChoose(it);redraw()}
    }
        fun pickApp(title: String, selected: AppEntry?, allowEmpty: Boolean, onChoose: (AppEntry?) -> Unit) {
        AppPicker(this).single(title, selected, allowEmpty, onChoose)
    }
    fun pickApps(title: String, selected: List<String>, onSave: (List<String>) -> Unit) {
        AppPicker(this).multiple(title, selected, onSave)
    }
    internal fun animatePageChange(direction: Int, swap: () -> Unit) {
        if (prefs.getBoolean("worldBackdrop", false)) {
            swap()
            return
        }
        pageTransition.start(PageAnimation.fromKey(prefs.getString("pageAnimation", null)), direction,
            Inks.get(prefs.getString("theme", "phosphor")), device.saver, swap)
    }
    internal fun finishPageTransition(applyPending: Boolean = false) {
        if (::pageTransition.isInitialized) pageTransition.finish(applyPending)
    }
    fun drawer(show:Boolean) {
        finishPageTransition()
        terminal.drawer=show;terminal.drawerScroll=0f
        search.visibility=if(show)View.VISIBLE else View.GONE
        val keyboard=getSystemService(InputMethodManager::class.java)
        if(show){search.setText("");search.requestFocus();keyboard.showSoftInput(search,InputMethodManager.SHOW_IMPLICIT)} else { keyboard.hideSoftInputFromWindow(search.windowToken,0);search.clearFocus();search.setText("");terminal.requestFocus() }
        redraw()
    }
    fun permission(name:String,done:()->Unit) {
        if(checkSelfPermission(name)==PackageManager.PERMISSION_GRANTED){done();return}
        permissionDone=done;requestPermissions(arrayOf(name),10)
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray) { super.onRequestPermissionsResult(requestCode,permissions,grantResults);if(requestCode==10){val cb=permissionDone;permissionDone=null;if(grantResults.firstOrNull()==PackageManager.PERMISSION_GRANTED)cb?.invoke() else toast(L10n.text(R.string.menus_permission_optional))};redraw() }
    fun quick(name:String) {
        when {
            name=="calc" -> terminal.showPage("calc")
            name=="console" -> openConsole()
            name=="briefing" || name=="living" -> openPage(name)
            name=="search" -> drawer(true)
            name=="notifications" -> expandNotifications()
            name=="voicenote" -> permission(Manifest.permission.RECORD_AUDIO){showVoiceNote()}
            name=="torch" && checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED -> permission(Manifest.permission.CAMERA){device.quickAction(name)}
            name=="bluetooth" && Build.VERSION.SDK_INT>=31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED -> permission(Manifest.permission.BLUETOOTH_CONNECT){device.quickAction(name)}
            else -> device.quickAction(name)
        }
        redraw()
    }
    private fun showVoiceNote() {
        voiceNote?.dismiss()
        voiceNote=VoiceNoteDialog(this).apply{show{text->terminal.voiceNoteToNotes(text)}}
    }

    private fun expandNotifications() {
        try {
            val bar=getSystemService("statusbar")
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(bar)
        } catch(e:ReflectiveOperationException) { toast(L10n.text(R.string.menus_notification_swipe)) }
    }
    fun pages():List<String> {
        val raw=prefs.getString("pages","")?:""
        if(raw!=pageSource) {
            pageSource=raw
            pageCache=try { val a=JSONArray(raw);List(a.length().coerceIn(1,10)){a.getString(it)} }
            catch(e:Exception){listOf("dashboard","weather","agenda","monitor","zen")}
        }
        return pageCache
    }
    private fun savePages(p:List<String>) { prefs.edit().putString("pages",JSONArray(p).toString()).apply();terminal.finishPreview();terminal.pageIndex=terminal.pageIndex.coerceIn(0,p.lastIndex);redraw() }
    fun editPage() {
        val p=pages().toMutableList();val current=terminal.pageIndex.coerceIn(0,p.lastIndex)
        val opts=mutableListOf(L10n.text(R.string.menus_change_page,L10n.pageName(p[current])),L10n.text(R.string.menus_add_page,p.size),L10n.text(R.string.menus_remove_page),L10n.text(R.string.menus_reorder_pages))
        // The block constructor belongs to the dashboard page; other pages keep the plain page menu.
        val onDashboard=terminal.currentPage()== "dashboard"
        if(onDashboard)opts.add(L10n.text(R.string.menus_edit_blocks))
        choose(L10n.text(R.string.menus_pages_title,current+1,p.size),opts) { n->
            when(n){
                0->choosePage {p[current]=it;savePages(p)}
                1->if(p.size<10)choosePage {p.add(current+1,it);savePages(p);terminal.pageIndex=current+1} else toast(L10n.text(R.string.menus_max_pages))
                2->if(p.size>1){p.removeAt(current);savePages(p)} else toast(L10n.text(R.string.menus_min_pages))
                3->choose(L10n.text(R.string.menus_move_before,L10n.pageName(p[current])),p.map(L10n::pageName)) {target->val item=p.removeAt(current);p.add(target,item);savePages(p);terminal.pageIndex=target}
                4->enterBlockEditor()
            }
        }
    }
    internal fun choosePage(done: (String) -> Unit) {
        val kinds = BackupCodec.pageKinds.toList()
        choose(L10n.text(R.string.menus_page_type), kinds.map(L10n::pageName)) { done(kinds[it]) }
    }
    fun appMenu(app:AppEntry) {
        choose(app.label,listOf(L10n.text(if(dock.isPinned(app))R.string.menus_unpin else R.string.menus_pin),L10n.text(if(favorites.isFavorite(app))R.string.menus_unfavorite else R.string.menus_favorite),L10n.text(R.string.menus_app_info),L10n.text(R.string.menus_uninstall))){ n->when(n){
            0->dock.togglePin(app)
            1->favorites.toggle(app)
            2->open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${app.component.packageName}")))
            3->open(Intent(Intent.ACTION_DELETE,Uri.parse("package:${app.component.packageName}")))
        }}
    }
    fun settings() = openSection("root")
    internal fun openSection(key: String) {
        closeSettingsMenu()
        settingsMenu = SettingsMenu(this, key).also { it.show() }
    }
    internal fun openConsole() {
        closeSettingsMenu()
        if (terminal.drawer) drawer(false)
        terminal.openConsole()
    }
    fun enterBlockEditor() {
        closeSettingsMenu()
        if(!::terminal.isInitialized)return
        if(!pages().contains("dashboard")) { terminal.editor.openPreview(); return }
        terminal.editor.open()
    }
    /** Preview a library item without activating it; the editor save copies. */
    fun enterBlockEditor(item: DashboardLibrary.Item) {
        closeSettingsMenu()
        if(!::terminal.isInitialized)return
        if(!pages().contains("dashboard")) { terminal.editor.openPreview(item); return }
        terminal.editor.open(item)
    }
    fun startLayoutImport() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 44)
    }
    private fun handleLayoutImport(resultCode: Int, data: Intent?) {
        val uri=data?.data
        if (resultCode != RESULT_OK || uri == null) {
            toast(L10n.text(R.string.menus_backup_cancelled)); return
        }
        val handler=Handler(Looper.getMainLooper())
        Thread {
            when (val read = BackupImport.readCapped(this, uri)) {
                is BackupImport.Read.TooLarge ->
                    handler.post { toast(L10n.text(R.string.menus_backup_too_large)) }
                is BackupImport.Read.Failed ->
                    handler.post { toast(L10n.text(R.string.menus_backup_read_failed)) }
                is BackupImport.Read.Ok -> {
                    when (val valid = BackupCodec.validate(read.text)) {
                        is BackupCodec.Validation.Err ->
                            handler.post { toast(L10n.text(R.string.menus_backup_invalid, valid.reason)) }
                        is BackupCodec.Validation.Ok -> {
                            val raw = BackupImport.plan(valid).values[DashboardLibrary.KEY] as? String
                            val incoming = raw?.let { DashboardLibrary.parse(it) }
                            handler.post {
                                if (incoming == null) {
                                    toast(L10n.text(R.string.menus_backup_invalid, "layouts"))
                                } else {
                                    // Copies with fresh ids; nothing is activated.
                                    val merged = DashboardLibrary.importCopies(
                                        DashboardLibrary.load(prefs), incoming)
                                    DashboardLibrary.save(prefs, merged)
                                    toast(L10n.text(R.string.menus_layout_imported, incoming.items.size))
                                    settingsMenu?.refresh()
                                }
                            }
                        }
                    }
                }
            }
        }.start()
    }
    private var pendingLayoutExport: DashboardLibrary.Item? = null
    fun startLayoutExport(item: DashboardLibrary.Item) {
        pendingLayoutExport = item
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/octet-stream")
            .putExtra(Intent.EXTRA_TITLE, BackupStore.suggestedName()), 45)
    }
    private fun handleLayoutExport(resultCode: Int, data: Intent?) {
        val uri=data?.data
        val item=pendingLayoutExport
        pendingLayoutExport=null
        if (resultCode != RESULT_OK || uri == null || item == null) {
            toast(L10n.text(R.string.menus_backup_cancelled)); return
        }
        // A single-layout document carries only this item, never the rest of the library.
        val name0 = DashboardLibrary.displayName(item)
        val single = DashboardLibrary.Library(
            DashboardLibrary.SUPPORTED_VERSION, null,
            listOf(item.copy(builtIn = false, name = name0,
                layout = item.layout.copy(name = name0))))
        val name = BackupStore.suggestedName()
        BackupStore.writeAsync(this, uri, BackupCodec.build(
            snapshot = mapOf(DashboardLibrary.KEY to single.toJson()),
            sections = setOf(BackupCodec.Section.LAYOUTS),
            appVersion = BackupStore.appVersion(this),
            createdAt = java.time.Instant.now()
                .truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString(),
        )) { ok, error ->
            toast(if (ok) L10n.text(R.string.menus_backup_saved, name)
                  else if (error == "too-large") L10n.text(R.string.menus_backup_too_large)
                  else L10n.text(R.string.menus_backup_failed, error ?: ""))
        }
    }
    fun editorAddPage() {
        val p=pages().toMutableList()
        if(p.contains("dashboard")){terminal.editor.onPageAdded();return}
        if(p.size<10){p.add("dashboard");savePages(p);terminal.editor.onPageAdded()}
        else choose(L10n.text(R.string.term_editor_missing_replace),p.map(L10n::pageName)){i->
            val q=p.toMutableList();q[i]="dashboard";savePages(q);terminal.editor.onPageAdded()
        }
    }
    internal fun closeSettingsMenu() { settingsMenu?.dismiss();settingsMenu=null }
    internal fun onSettingsClosed() {
        settingsMenu = null
        setWeatherPreviewVisible(false)
    }
    internal fun setWeatherPreviewVisible(visible: Boolean) {
        // The live page and the preview use the same scene caches at different sizes.
        frame.visibility = if (visible) View.INVISIBLE else View.VISIBLE
    }
    internal fun quickActionCount():Int = if(::terminal.isInitialized)terminal.quickNames().size else 0
    fun openFavorites() { terminal.showPage("favorites") }
    fun startBackupExport(sections: Set<BackupCodec.Section>) {
        if (sections.isEmpty()) { toast(L10n.text(R.string.menus_backup_empty)); return }
        if (!prefs.contains("dock_apps") && device.apps.isEmpty()) {
            // Let the repository migrate string-set pins first; without the app list
            // the dock defaults would export before the migration could run.
            dock.entries()
            if (device.apps.isEmpty()) { toast(L10n.text(R.string.menus_apps_loading)); return }
        }
        if (sections.any { it.personal }) {
            val ink=Inks.get(prefs.getString("theme","phosphor"))
            TerminalOverlay.message(this, ink, L10n.text(R.string.menus_backup_warning_title),
                L10n.text(R.string.menus_backup_warning_body),
                L10n.text(R.string.menus_continue), { launchBackupCreate(sections) },
                L10n.text(R.string.common_cancel), null)
        } else launchBackupCreate(sections)
    }
    private fun launchBackupCreate(sections: Set<BackupCodec.Section>) {
        val name=BackupStore.suggestedName()
        pendingBackup=sections to name
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/octet-stream")
            .putExtra(Intent.EXTRA_TITLE, name), 42)
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == ThemeStudio.IMPORT || requestCode == ThemeStudio.EXPORT) {
            themeStudio.result(requestCode, resultCode, data?.data)
            return
        }
        if (requestCode == 43) { handleImportResult(resultCode, data); return }
        if (requestCode == 44) { handleLayoutImport(resultCode, data); return }
        if (requestCode == 45) { handleLayoutExport(resultCode, data); return }
        if (requestCode != 42) return
        val pending=pendingBackup
        pendingBackup=null
        val uri=data?.data
        if (resultCode != RESULT_OK || uri == null || pending == null) {
            toast(L10n.text(R.string.menus_backup_cancelled)); return
        }
        val (sections, name)=pending
        BackupStore.writeAsync(this, uri, BackupStore.build(this, prefs, sections)) { ok, error ->
            toast(if (ok) L10n.text(R.string.menus_backup_saved, name)
                  else if (error == "too-large") L10n.text(R.string.menus_backup_too_large)
                  else L10n.text(R.string.menus_backup_failed, error ?: ""))
        }
    }

    fun startBackupImport() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*"), 43)
    }

    private fun handleImportResult(resultCode: Int, data: Intent?) {
        val uri=data?.data
        if (resultCode != RESULT_OK || uri == null) {
            toast(L10n.text(R.string.menus_backup_cancelled)); return
        }
        val handler=Handler(Looper.getMainLooper())
        Thread {
            when (val read = BackupImport.readCapped(this, uri)) {
                is BackupImport.Read.TooLarge ->
                    handler.post { toast(L10n.text(R.string.menus_backup_too_large)) }
                is BackupImport.Read.Failed ->
                    handler.post { toast(L10n.text(R.string.menus_backup_read_failed)) }
                is BackupImport.Read.Ok -> {
                    when (val valid = BackupCodec.validate(read.text)) {
                        is BackupCodec.Validation.Err -> {
                            val reason = valid.reason
                            handler.post { toast(L10n.text(R.string.menus_backup_invalid, reason)) }
                        }
                        is BackupCodec.Validation.Ok -> {
                            val plan = BackupImport.plan(valid)
                            val missing = missingApps(plan)
                            handler.post { showImportPreview(plan, missing) }
                        }
                    }
                }
            }
        }.start()
    }

    /** Components that are not installed here; kept verbatim, never replaced by name. */
    private fun missingApps(plan: BackupImport.Plan): List<String> {
        val missing = LinkedHashSet<String>()
        fun check(component: String) {
            val pkg = component.substringBefore('/')
            if (runCatching { packageManager.getPackageInfo(pkg, 0) }.isFailure) missing += component
        }
        fun scan(raw: String?) {
            val arr = raw ?: return
            runCatching {
                val a = JSONArray(arr)
                for (i in 0 until a.length()) {
                    val component = if (a.isNull(i)) null else a.optString(i)
                    if (component.isNullOrEmpty()) continue
                    check(component)
                }
            }
        }
        scan(plan.values["dock_apps"] as? String)
        scan(plan.values["favorite_apps"] as? String)
        for (component in swipeApps(plan)) check(component)
        return missing.toList()
    }

    private fun swipeApps(plan: BackupImport.Plan): List<String> {
        val actions = JSONObject(plan.values["dock_swipes"] as? String ?: return emptyList())
        return actions.keys().asSequence().map { actions.getString(it) }
            .filter { it.startsWith("app:") }.map { it.substringAfter(':') }.toList()
    }

    private fun sectionName(section: BackupCodec.Section): String = when (section) {
        BackupCodec.Section.APPEARANCE -> L10n.text(R.string.menus_appearance)
        BackupCodec.Section.LAUNCHER -> L10n.text(R.string.menus_backup_launcher)
        BackupCodec.Section.TOOLS -> L10n.text(R.string.menus_backup_tools)
        BackupCodec.Section.WEATHER -> L10n.text(R.string.menus_weather_location)
        BackupCodec.Section.NOTES -> L10n.text(R.string.menus_backup_notes)
        BackupCodec.Section.TASKS -> L10n.text(R.string.menus_backup_tasks)
        BackupCodec.Section.LAYOUTS -> L10n.text(R.string.menus_layouts)
    }

    private fun showImportPreview(plan: BackupImport.Plan, missing: List<String>) {
        val ink=Inks.get(prefs.getString("theme","phosphor"))
        val present = plan.sections
        if (present.isEmpty()) {
            toast(L10n.text(R.string.menus_backup_invalid, "sections")); return
        }
        val items = present.map { sectionName(it) }
        val checked = BooleanArray(items.size) { true }
        val tasks = runCatching { JSONArray(plan.values["tools_todo"] as? String ?: "[]").length() }.getOrDefault(0)
        val apps = runCatching {
            val dock = JSONArray(plan.values["dock_apps"] as? String ?: "[]")
            var count = 0
            for (i in 0 until dock.length()) if (!dock.isNull(i)) count++
            count + JSONArray(plan.values["favorite_apps"] as? String ?: "[]").length() + swipeApps(plan).size
        }.getOrDefault(0)
        val body = buildString {
            appendLine(L10n.text(R.string.menus_backup_info_file, plan.createdAt, plan.appVersion))
            appendLine(L10n.text(R.string.menus_backup_info_counts, tasks, apps))
            if (BackupCodec.Section.LAYOUTS in present) {
                val layouts = runCatching {
                    DashboardLibrary.parse(plan.values[DashboardLibrary.KEY] as? String ?: "")?.items?.size ?: 0
                }.getOrDefault(0)
                appendLine(L10n.text(R.string.menus_backup_info_layouts, layouts))
            }
            if (missing.isNotEmpty()) appendLine(L10n.text(R.string.menus_backup_missing, missing.joinToString(", ")))
            if (present.any { it.personal }) appendLine(L10n.text(R.string.menus_backup_warn_personal))
            if (BackupCodec.Section.WEATHER in present) appendLine(L10n.text(R.string.menus_backup_warn_weather))
            append(L10n.text(R.string.menus_backup_warn_replace))
        }
        TerminalOverlay.multiChoice(this, ink, L10n.text(R.string.menus_backup_preview_title),
            items, checked, { i -> checked[i] = !checked[i] },
            L10n.text(R.string.menus_backup_restore_confirm), {
                applyImport(plan, present.filterIndexed { i, _ -> checked[i] }.toSet())
            },
            L10n.text(R.string.common_cancel), null, body)
    }

    private fun applyImport(plan: BackupImport.Plan, sections: Set<BackupCodec.Section>) {
        BackupImport.apply(this, prefs, plan, sections) { result ->
            when (result) {
                BackupImport.Apply.Ok -> {
                    val city = (plan.values["weather_city"] as? String).orEmpty().trim()
                    if (BackupCodec.Section.WEATHER in sections &&
                        city != prefs.getString("weather_cache_city", "").orEmpty().trim()) {
                        // Drop the dependent cache so the old city cannot leak into
                        // the dashboard until the new fetch lands.
                        prefs.edit().remove("weather_cache").remove("weather_cache_city")
                            .remove("weather_cache_time").apply()
                    }
                    toast(L10n.text(R.string.menus_backup_restored))
                    recreate()
                }
                BackupImport.Apply.Busy -> toast(L10n.text(R.string.menus_backup_busy))
                BackupImport.Apply.SnapshotFailed ->
                    toast(L10n.text(R.string.menus_backup_snapshot_failed))
                is BackupImport.Apply.CommitFailed -> {
                    toast(if (result.verified) L10n.text(R.string.menus_backup_commit_failed)
                          else L10n.text(R.string.menus_backup_commit_unverified))
                    recreate()
                }
            }
        }
    }

    fun rollbackBackup() {
        val ink=Inks.get(prefs.getString("theme","phosphor"))
        TerminalOverlay.message(this, ink, L10n.text(R.string.menus_backup_rollback),
            L10n.text(R.string.menus_backup_rollback_confirm),
            L10n.text(R.string.menus_continue), {
                BackupImport.rollback(this, prefs) { ok ->
                    toast(if (ok) L10n.text(R.string.menus_backup_rolled_back)
                          else L10n.text(R.string.menus_backup_failed, ""))
                    if (ok) recreate()
                }
            },
            L10n.text(R.string.common_cancel), null)
    }

    fun deleteBackupSnapshot() {
        val ink=Inks.get(prefs.getString("theme","phosphor"))
        TerminalOverlay.message(this, ink, L10n.text(R.string.menus_backup_delete_snapshot),
            L10n.text(R.string.menus_backup_delete_snapshot_confirm),
            L10n.text(R.string.menus_continue), {
                BackupImport.deleteSnapshot(this)
                toast(L10n.text(R.string.menus_backup_snapshot_deleted))
            },
            L10n.text(R.string.common_cancel), null)
    }
    internal fun setDefaultLauncher() {
        if(Build.VERSION.SDK_INT>=29){val role=getSystemService(RoleManager::class.java);if(role.isRoleHeld(RoleManager.ROLE_HOME))toast(L10n.text(R.string.menus_already_default)) else if(role.isRoleAvailable(RoleManager.ROLE_HOME))startActivityForResult(role.createRequestRoleIntent(RoleManager.ROLE_HOME),41) else open(Intent(Settings.ACTION_HOME_SETTINGS))} else open(Intent(Settings.ACTION_HOME_SETTINGS))
    }
    fun artSettings() {
        choose(L10n.text(R.string.menus_offline_art),listOf(
            L10n.text(R.string.menus_browse_art,art.pieces.size),L10n.text(R.string.menus_open_art),
            L10n.text(R.string.menus_zen_scene,if(prefs.getBoolean("ascii_zen",false))"ascii.rest" else L10n.text(R.string.menus_weather_landscape)),
            L10n.text(R.string.menus_colors_value,L10n.text(if(prefs.getBoolean("ascii_mono",false))R.string.menus_launcher_ink else R.string.menus_original_palette)),
            L10n.text(R.string.menus_art_animation,L10n.text(if(prefs.getBoolean("ascii_paused",false))R.string.menus_paused else R.string.menus_playing)),
            L10n.text(R.string.menus_retry_renderer),L10n.text(R.string.menus_art_license)
        )) { n->when(n) {
            0->chooseArt(true)
            1->terminal.showPage("art")
            2->{prefs.edit().putBoolean("ascii_zen",!prefs.getBoolean("ascii_zen",false)).apply();terminal.showPage("zen")}
            3->prefs.edit().putBoolean("ascii_mono",!prefs.getBoolean("ascii_mono",false)).apply()
            4->prefs.edit().putBoolean("ascii_paused",!prefs.getBoolean("ascii_paused",false)).apply()
            5->{art.retry();terminal.showPage("art")}
            6->{
                val license=assets.open("ascii/LICENSE").bufferedReader().use{it.readText()}
                val ink=Inks.get(prefs.getString("theme","phosphor"))
                TerminalOverlay.message(this,ink,"ascii.rest © @bas3line © MIT",license,L10n.text(R.string.common_close),null)
            }
        }}
    }
    fun chooseArt(showPreview:Boolean=false) {
        val pieces=art.pieces
        val categories=pieces.groupBy{it.category}.toSortedMap()
        fun select(matches:List<ArtPiece>) {
            if(matches.isEmpty()){toast(L10n.text(R.string.menus_no_art));return}
            choose(L10n.text(R.string.menus_choose_art),matches.map{if(it.id==art.selected.id)"● ${it.displayName}" else it.displayName}){n->
                prefs.edit().putString("ascii_piece",matches[n].id).apply()
                if(showPreview)terminal.showPage("art")
            }
        }
        val names=categories.keys.toList()
        choose(L10n.text(R.string.menus_art_count,pieces.size),listOf(L10n.text(R.string.menus_search_name),L10n.text(R.string.menus_all_art,pieces.size))+names.map{"${ArtLocale.category(it)} · ${categories.getValue(it).size}"}){n->
            when(n) {
                0->input(L10n.text(R.string.menus_find_art),""){query->val q=query.trim();select(pieces.filter{it.name.contains(q,true)||it.id.contains(q,true)||it.note.contains(q,true)||it.category.contains(q,true)||it.displayName.contains(q,true)||it.displayNote.contains(q,true)||it.displayCategory.contains(q,true)})}
                1->select(pieces)
                else->select(categories.getValue(names[n-2]))
            }
        }
    }
    fun weatherSettings() = openSection("weather")
    internal fun permissions() {
        choose(L10n.text(R.string.menus_optional_access),listOf(L10n.text(R.string.menus_notifications_media),L10n.text(R.string.menus_calendar_events),L10n.text(R.string.menus_weather_permission),L10n.text(R.string.menus_camera_torch),L10n.text(R.string.menus_bluetooth_state),L10n.text(R.string.menus_timer_notifications),L10n.text(R.string.menus_precise_alarm),L10n.actionName("do not disturb"))){n->when(n){
            0->open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            1->permission(Manifest.permission.READ_CALENDAR){device.refreshCalendar()}
            2->permission(Manifest.permission.ACCESS_COARSE_LOCATION){device.refreshWeather("")}
            3->permission(Manifest.permission.CAMERA){}
            4->if(Build.VERSION.SDK_INT>=31)permission(Manifest.permission.BLUETOOTH_CONNECT){}
            5->if(Build.VERSION.SDK_INT>=33)permission(Manifest.permission.POST_NOTIFICATIONS){}
            6->if(Build.VERSION.SDK_INT>=31)open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName")))
            7->open(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }}
    }
    internal fun editQuick() {
        val actions=BackupCodec.quickActions.toList()
        val chosen=terminal.quickNames().toMutableList()
        val checked=actions.map{it in chosen}.toBooleanArray()
        val ink=Inks.get(prefs.getString("theme","phosphor"))
        val toggle: (Int) -> Unit = { i ->
            if (checked[i]) {
                if (chosen.size >= 10) toast(L10n.text(R.string.menus_max_actions))
                else { checked[i] = false; chosen.remove(actions[i]) }
            } else {
                checked[i] = true; chosen.add(actions[i])
            }
        }
        TerminalOverlay.multiChoice(this, ink, L10n.text(R.string.menus_quick_limit), actions.map(L10n::actionName), checked, toggle,
            L10n.text(R.string.common_save), { prefs.edit().putString("quick", JSONArray(chosen).toString()).apply() },
            L10n.text(R.string.common_cancel), null)
    }
    private fun migrateQuickVoiceNote() {
        if (prefs.getBoolean("quick_voicenote_1", false)) return
        prefs.edit().putBoolean("quick_voicenote_1", true).apply()
        val raw = prefs.getString("quick", "") ?: return
        val saved = try { JSONArray(raw) } catch (e: Exception) { return }
        val names = mutableListOf<String>()
        for (i in 0 until minOf(saved.length(), 10)) {
            val name = saved.optString(i)
            if (name.isNotEmpty() && name !in names) names.add(name)
        }
        if ("voicenote" !in names && names.size < 10) {
            names.add("voicenote")
            prefs.edit().putString("quick", JSONArray(names).toString()).apply()
        }
    }
}
