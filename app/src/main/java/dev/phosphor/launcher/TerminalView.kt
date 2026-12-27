package dev.phosphor.launcher

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.TextView
import android.view.accessibility.AccessibilityNodeProvider
import org.json.JSONArray
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*

class TerminalView(    internal val host:MainActivity):View(host) {
    var running=false
        set(value){
            field=value
            if(!value) {
                gestures.cancel()
                if(console.isInitialized()) console.value.close()
            }
        }
    var pageIndex=0
    var drawer=false
    var query=""
    private val gestures=TerminalGestures(this,::swipePage,{up->if(up)host.drawer(true)else host.quick("notifications")},host::editPage)
    private val accessibility=TerminalAccessibility(this){host.isChangingPage}
    var drawerScroll:Float
        get()=gestures.apps.offset
        set(value){gestures.resetAppScroll(value)}
    private var transientPage:String?=null
    private val tools=Tools(host)
    private val console = lazy { CommandConsole(host, tools) }
    private val briefing by lazy { DayBriefing(host) }
    private val world by lazy { WorldViewport(host) }
    internal fun openConsole() = console.value.show()
    val editor=DashboardEditor(this)
    private val eyeCandy=EyeCandy()
    internal val tapX: Float get() = gestures.downX
    private val cat by lazy { PocketCat(host) }
    private val aquarium by lazy { Aquarium(host) }
    private val satellites = lazy { SatelliteTracker(host) }
    private val calendarWidget=CalendarWidget(host)
    private val crtEffect=CrtEffect()
    private val hourlyForecast=HourlyForecastPanel()
    private var layoutSource:String?=null
    private var layout:DashboardLayout?=null
    private var layoutRects:List<DashboardGrid.Px?>?=null
    private var layoutGeomKey=""
    private var layoutOverflow=false
    private val visibleFrame=Rect()
    private val screenLocation=IntArray(2)
    private val searchFontMetrics=Paint.FontMetricsInt()
    private var drawerSearchBottom=102f
    private val iconBounds=RectF()
    private val iconPaint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var weatherLabelTime=Long.MIN_VALUE
    private var weatherUpdatedLabel=""
    private var weatherCachedLabel=""
    private var displayLocale:Locale?=null
    private var dateFormatter=DateTimeFormatter.ofPattern("EEE dd MMM yyyy",Locale.ENGLISH)
    private var monthFormatter=DateTimeFormatter.ofPattern("MMMM",Locale.ENGLISH)
    private var weekdayFormatter=DateTimeFormatter.ofPattern("EEE",Locale.ENGLISH)
    private var weekdayLabels:Array<String> = emptyArray()
    private var scale=1f
    private var logicalHeight=1000f
    private val systemFont:Float get()=resources.configuration.fontScale
    private val headerHeight:Float get()=max(25f,20f*systemFont+5f)
    private val appCaptionHeight:Float get()=15f*systemFont+8f
    private val dockLayout=DockLayout()
    private val appSearch=AppSearch()
    private val birth=SystemClock.uptimeMillis()
    private var matchingQuery:String?=null
    private var matchingApps:List<AppEntry>?=null
    private var quickSource:String?=null
    private var quickCache:List<String> = emptyList()
    private var matches:List<AppEntry> = emptyList()
    init {
        isFocusable=true
        contentDescription=L10n.text(R.string.term_page_accessibility,L10n.pageName("dashboard"),1,host.pages().size)
    }

    /** Referenced by the frame's layout listener so the native search field and the
     * Canvas list share a boundary even when Android enlarges the EditText font. */
    internal fun layoutDrawerSearch(search:TextView) {
        val s=width/540f
        if(s<=0f)return
        val top=((headerHeight+appCaptionHeight)*s).roundToInt()
        val margin=(16f*s).roundToInt()
        search.paint.getFontMetricsInt(searchFontMetrics)
        val textHeight=if(search.includeFontPadding)searchFontMetrics.bottom-searchFontMetrics.top else search.lineHeight
        val height=max((54f*s).roundToInt(),textHeight+search.compoundPaddingTop+search.compoundPaddingBottom)
        drawerSearchBottom=(top+height)/s
        val lp=search.layoutParams as FrameLayout.LayoutParams
        if(lp.topMargin!=top||lp.height!=height||lp.leftMargin!=margin||lp.rightMargin!=margin){
            lp.topMargin=top;lp.height=height;lp.leftMargin=margin;lp.rightMargin=margin
            search.layoutParams=lp
            invalidate()
        }
    }

    private fun viewportHeight():Float {
        // ADJUST_RESIZE normally shortens this View. On windows where the IME
        // overlays it, the visible frame excludes exactly the occluded strip.
        if(!drawer||!isAttachedToWindow)return height/scale
        getWindowVisibleDisplayFrame(visibleFrame)
        if(visibleFrame.isEmpty)return height/scale
        getLocationOnScreen(screenLocation)
        return (visibleFrame.bottom-screenLocation[1]).coerceIn(0,height)/scale
    }
    private fun updateLocale() {
        val locale=L10n.locale
        if(displayLocale==locale)return
        displayLocale=locale
        dateFormatter=DateTimeFormatter.ofPattern("EEE dd MMM yyyy",locale)
        monthFormatter=DateTimeFormatter.ofPattern("MMMM",locale)
        weekdayFormatter=DateTimeFormatter.ofPattern("EEE",locale)
        weekdayLabels=Array(7){DayOfWeek.of(it+1).getDisplayName(java.time.format.TextStyle.SHORT,locale).take(2).lowercase(locale)}
        weatherLabelTime=Long.MIN_VALUE
        accessibility.resetDescription()
    }
    fun close(){
        gestures.cancel()
        tools.close()
        if(satellites.isInitialized()) satellites.value.close()
        if(console.isInitialized()) console.value.close()
        if(editor.active)editor.close()
    }
    fun home(){host.finishPageTransition();transientPage=null;pageIndex=0;drawerScroll=0f;invalidate()}
    fun showPage(page:String){host.closeSettingsMenu();transientPage=page;host.drawer(false);invalidate()}
    fun currentPage():String { val pages=host.pages(); return if(drawer)"apps" else transientPage?:pages[pageIndex.coerceIn(0,pages.lastIndex)] }
    fun voiceNoteToNotes(text:String){tools.insertVoiceNote(text);showPage("notes")}
    fun finishPreview(){host.finishPageTransition();gestures.cancel();transientPage=null}
    fun quickNames():List<String> {
        val raw=host.prefs.getString("quick","")?:""
        if(raw!=quickSource) {
            quickSource=raw
            quickCache=try {val a=JSONArray(raw);List(min(10,a.length())){a.getString(it)}}
            catch(e:Exception){listOf("torch","wifi","bluetooth","sound","do not disturb","location","battery saver","voicenote")}
        }
        return quickCache
    }
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        updateLocale()
        scale=width/540f;if(scale<=0)return
        val viewport=viewportHeight()
        if(logicalHeight!=viewport)gestures.cancel()
        logicalHeight=viewport
        if(logicalHeight<=0f)return
        val ink=Inks.get(host.prefs.getString("theme","phosphor"));canvas.drawColor(ink.bg)
        val saved=canvas.save();canvas.scale(scale,scale)
        val t=SystemClock.uptimeMillis()/1000f
        val font=when(host.prefs.getString("textSize","medium")){"small"->.9f;"large"->1.12f;"xl"->1.27f;else->1f}
        val u=TerminalUi(canvas,ink,540f,logicalHeight,t,font*systemFont,host.prefs.getBoolean("frames",true),host.prefs.getString("lines","full") ?: "full")
        val pages=host.pages();pageIndex=pageIndex.coerceIn(0,pages.lastIndex)
        val page=if(drawer)"apps" else transientPage?:pages[pageIndex]
        if (page != "living" && !editor.active) {
            if (host.prefs.getBoolean("worldBackdrop", false)) world.background(u,pageIndex)
            else if(WinterAtmosphere.active(ink)) WinterAtmosphere.draw(u,host.prefs,host.device.saver)
            else drawAmbience(u, host.prefs.getString("ambience","rain"))
        }
        gestures.beginFrame(scale,!editor.active&&(page=="apps"||page=="favorites"))
        host.art.beginFrame()
        if(editor.active)editor.draw(u) else drawPage(u,page)
        glass(u)
        if(!editor.active)ripple(u)
        val boot=(SystemClock.uptimeMillis()-birth)/650f
        if(boot<1f){u.rect(0f,0f,540f,logicalHeight*(1-boot)/2,ink.bg);u.rect(0f,logicalHeight*(1+boot)/2,540f,logicalHeight*(1-boot)/2,ink.bg);u.line(10f,logicalHeight/2,530f,logicalHeight/2,TerminalUi.withAlpha(ink.bright,((1-boot)*255).toInt()),2f)}
        gestures.targets=u.targets
        canvas.restoreToCount(saved)
        host.art.endFrame()
        accessibility.update(u.targets,u.accessText,scale,page,pageIndex,pages.size,editor.active)
        if(running && isAttachedToWindow)postInvalidateDelayed(if(host.device.saver)250L else 66L)
    }
    private fun drawPage(u:TerminalUi,page:String) {
        val dock=host.dock.entries()
        layoutDock(dock.size,u.fontScale)
        val bottom=dockLayout.top-8f
        header(u,page)
        val firstPageTarget=u.targets.size
        val firstPageText=u.accessText.size
        val clip=u.canvas.save()
        u.canvas.clipRect(0f,0f,540f,bottom)
        if(drawer){
            val y=drawerSearchBottom+6f
            drawApps(u,y,bottom-y)
        } else {
            val y=headerHeight+if(page=="apps"||page=="favorites")max(18f,appCaptionHeight)else 18f
            val h=bottom-y
            if(h>0f)when(page){
                "dashboard"->{
                    refreshLayout()
                    val companion = h >= 140f && host.prefs.getBoolean("cat_companion", false)
                    val available = if (companion) h - PocketCat.COMPANION_HEIGHT else h
                    if(layout!=null)customDashboard(u,y,available)else dashboard(u,y,available)
                    if(companion)cat.companion(u,bottom)
                }
                "cat"->cat.draw(u,16f,y,508f,h)
                "aquarium"->aquarium.draw(u,16f,y,508f,h)
                "satellites"->satellites.value.draw(u,16f,y,508f,h)
                "living"->world.page(u,y,h,pageIndex)
                "briefing"->briefing.draw(u,16f,y,508f,h)
                "console"->console.value.draw(u,16f,y,508f,h)
                "weather"->drawWeatherPage(u,y,h)
                "inbox"->{clock(u,y,h*.19f);var top=y+h*.21f;val m=host.device.media;if(m!=null){media(u,16f,top,508f,135f);top+=149};log(u,16f,top,508f,y+h-top)}
                "monitor"->{clock(u,y,h*.2f);system(u,16f,y+h*.23f,508f,h*.23f);net(u,16f,y+h*.48f,508f,h*.5f)}
                "zen"->zen(u,y,h)
                "art"->art(u,y,h)
                "agenda"->calendarWidget.draw(u,16f,y,508f,h)
                "media"->media(u,16f,y,508f,h)
                "apps"->{
                    val searchHeight=max(48f,20f*u.fontScale+12f)
                    u.text(L10n.text(R.string.term_search_apps_hint),27f,y,20f,u.ink.dim,478f)
                    u.hit(L10n.text(R.string.term_search_apps),16f,y,508f,min(h,searchHeight)){host.drawer(true)}
                    drawApps(u,y+searchHeight+4f,h-searchHeight-7f)
                }
                "favorites"->drawFavorites(u,y,h)
                "today"->{clock(u,y,h*.19f);calendar(u,16f,y+h*.22f,508f,h*.34f);calendarWidget.draw(u,16f,y+h*.59f,508f,h*.4f)}
                "donut","fire","life","pipes"->eyeCandy.draw(page,u,16f,y,508f,h)
                else->tools.draw(page,u,16f,y,508f,h)
            }
        }
        u.canvas.restoreToCount(clip)
        // Page widgets may extend over their layout box. Neither direct touch
        // nor exploration should reach the portion covered by the dock.
        for(i in u.targets.lastIndex downTo firstPageTarget){
            if(!u.targets[i].rect.intersect(0f,0f,540f,bottom))u.targets.removeAt(i)
        }
        for(i in u.accessText.lastIndex downTo firstPageText){
            if(!u.accessText[i].rect.intersect(0f,0f,540f,bottom))u.accessText.removeAt(i)
        }
        footer(u,dock)
    }

    private fun header(u:TerminalUi,page:String) {
        val d=host.device
        val font=systemFont/u.fontScale // Chrome follows Android's font size, not the dashboard size preference.
        val titleSize=20f*font
        val detailSize=18f*font
        u.rect(0f,0f,540f,headerHeight,TerminalUi.withAlpha(u.ink.faint,180))
        val battery=if(d.batteryLevel>=0)"${d.batteryLevel}%" else "—"
        val largeChrome=systemFont>1.3f
        val settingsEdge=if(largeChrome) max(347f,521f-u.textWidth(battery,detailSize)) else 347f
        if(largeChrome){
            val name="◆ phosphor"
            val pageX=24f+u.textWidth(name,titleSize)
            u.text(name,10f,2f,titleSize,u.ink.fg,settingsEdge-18f)
            u.text(L10n.pageName(page),pageX,2f,detailSize,u.ink.dim,settingsEdge-pageX-8f)
            u.text(battery,settingsEdge+3f,2f,detailSize,u.ink.fg,532f-settingsEdge)
        }else{
            u.text("◆ phosphor",10f,2f,titleSize,u.ink.fg,125f)
            val caption = if (page == "console") ">_" else "~/${L10n.pageName(page)}"
            u.text(caption,139f,2f,titleSize,u.ink.dim,if(page=="dashboard")205f else 140f)
            if(page!="dashboard")u.text(LocalTime.now().format(HEADER_TIME),286f,2f,detailSize,u.ink.fg,66f)
            u.text(d.networkName,359f,2f,detailSize,u.ink.dim,62f)
            u.bar(428f,headerHeight/2-3f,42f,6f,d.batteryLevel/100f,u.ink.fg)
            u.text(battery,480f,2f,detailSize,u.ink.fg,57f)
        }
        u.hit(L10n.text(R.string.term_settings),0f,0f,if(largeChrome)settingsEdge else 280f,headerHeight+7f){host.settings()}
        u.hit(L10n.text(R.string.term_system_settings),settingsEdge,0f,540f-settingsEdge,headerHeight+7f){host.open(Intent(Settings.ACTION_SETTINGS))}
    }
    private fun clock(u:TerminalUi,y:Float,h:Float) {
        val now=LocalDateTime.now();val is24=host.prefs.getBoolean("clock24",true)
        val value=now.format(DateTimeFormatter.ofPattern(if(is24)"HH:mm" else "hh:mm"))
        val clockH=min(120f,h*.61f);u.clock(value,52f,y+6f,405f,clockH,blinkColon=true,shadow=true,style=host.prefs.getString("clockFont","block") ?: "block")
        u.text(now.format(DateTimeFormatter.ofPattern("ss")),472f,y+clockH-21,20f,u.ink.accent)
        if(!is24)u.text(L10n.text(if(now.hour<12)R.string.term_am else R.string.term_pm),474f,y+20f,16f,u.ink.dim)
        val date=now.format(dateFormatter).lowercase(L10n.locale)
        val chromeFont=systemFont/u.fontScale
        val dateY=min(y+clockH+22f,y+h-12f-20f*systemFont)
        if(dateY>=y+clockH+6f){
            if(systemFont>1.3f){
                val size=19f*chromeFont
                u.text(date,max(16f,(540f-u.textWidth(date,size))/2),dateY,size,u.ink.fg,508f)
            }else{
                val week=now.get(java.time.temporal.WeekFields.ISO.weekOfWeekBasedYear())
                u.text(date,88f,dateY,20f*chromeFont,u.ink.fg,181f)
                u.text(L10n.text(R.string.term_week_day,week,now.dayOfYear),277f,dateY,18f*chromeFont,u.ink.dim,247f)
            }
        }
        val rail=y+h-8;u.line(11f,rail,529f,rail,u.ink.border,1.3f);u.line(11f,rail,11f+518*now.second/60f,rail,u.ink.accent,1.6f);u.dot(11f+518*now.second/60f,rail,2f,u.ink.bright)
        if(now.second<2){for(i in 0..11){val px=60f+(i*37.3f)%390;val py=y+clockH+((u.time%2)*25+i*3)%40;u.dot(px,py,.9f,TerminalUi.withAlpha(u.ink.border,90))}}
        u.hit(L10n.text(R.string.term_clock_alarms),16f,y,508f,h){host.open(Intent(AlarmClock.ACTION_SHOW_ALARMS))}
    }
    private fun artScene(u:TerminalUi,x:Float,y:Float,w:Float,h:Float) {
        val error=host.art.error
        if(error==null) {
            host.art.place((x*scale).roundToInt(),(y*scale).roundToInt(),(w*scale).roundToInt(),(h*scale).roundToInt())
        } else {
            u.text(L10n.text(R.string.term_art_unavailable),x+12,y+max(8f,h*.35f),20f,u.ink.fg,w-24)
            u.text(error,x+12,y+max(38f,h*.35f+30f),15f,u.ink.dim,w-24)
            u.text(L10n.text(R.string.term_tap_retry),x+12,y+max(65f,h*.35f+58f),17f,u.ink.accent,w-24)
            u.hit(L10n.text(R.string.term_retry_art),x,y,w,h){host.art.retry()}
        }
    }
    private fun art(u:TerminalUi,y:Float,h:Float) {
        val piece=host.art.selected
        val paused=host.prefs.getBoolean("ascii_paused",false)
        val mono=host.prefs.getBoolean("ascii_mono",false)
        u.panel("ascii.rest",16f,y,508f,h,piece.displayCategory)
        u.text(piece.displayName,30f,y+27f,24f,u.ink.bright,478f)
        u.text(piece.displayNote,30f,y+66f,16f,u.ink.dim,478f)
        val top=y+100f;val imageHeight=max(24f,h-240f)
        artScene(u,28f,top,484f,imageHeight)
        if(host.art.error==null)u.hit(L10n.text(R.string.term_choose_art),28f,top,484f,imageHeight){host.chooseArt()}
        u.text(L10n.text(R.string.term_choose_art_button),30f,y+h-122f,20f,u.ink.accent,478f)
        u.hit(L10n.text(R.string.term_choose_art),25f,y+h-130f,490f,44f){host.chooseArt()}
        u.text(L10n.text(if(paused)R.string.term_play_button else R.string.term_pause_button),30f,y+h-74f,20f,u.ink.fg,214f)
        u.hit(L10n.text(if(paused)R.string.term_play_art else R.string.term_pause_art),25f,y+h-82f,222f,44f){host.prefs.edit().putBoolean("ascii_paused",!paused).apply()}
        u.text(L10n.text(if(mono)R.string.term_ink_button else R.string.term_original_button),260f,y+h-74f,18f,u.ink.fg,247f)
        u.hit(L10n.text(R.string.term_art_colors,L10n.text(if(mono)R.string.term_ink_colors else R.string.term_original_colors)),255f,y+h-82f,260f,44f){host.prefs.edit().putBoolean("ascii_mono",!mono).apply()}
        u.text(L10n.text(R.string.term_art_credits),30f,y+h-27f,15f,u.ink.dim,478f)
        u.hit(L10n.text(R.string.term_art_settings),20f,y,500f,27f){host.artSettings()}
    }
    private fun zen(u:TerminalUi,y:Float,h:Float) {
        clock(u,y+h*.12f,h*.24f)
        if(host.prefs.getBoolean("ascii_zen",false)) {
            artScene(u,16f,y+h*.43f,508f,h*.42f)
            if(host.art.error==null)u.hit(L10n.text(R.string.term_choose_art),16f,y+h*.43f,508f,h*.42f){host.chooseArt()}
            u.text(host.art.selected.displayName,26f,y+h*.89f,20f,u.ink.fg,488f)
            u.text(L10n.text(R.string.term_art_settings_button),26f,y+h*.95f,17f,u.ink.accent,488f)
            u.hit(L10n.text(R.string.term_art_settings),16f,y+h*.88f,508f,h*.11f){host.artSettings()}
        } else {
            host.weatherArtwork.draw(u,16f,y+h*.45f,508f,h*.42f,host.device.weather,WeatherArtStyle.fromKey(host.prefs.getString("weather_art",null)),host.device.saver)
            val weather=host.device.weather
            u.text(if(weather!=null)"${temp(weather.temperature)}° · ${SkyRenderer.description(weather.code)} · ${weather.city}" else L10n.text(R.string.term_weather_not_configured),26f,y+h*.91f,18f,u.ink.dim,488f)
            u.hit(L10n.text(R.string.term_configure_weather),16f,y+h*.43f,508f,h*.51f){host.weatherSettings()}
            u.text(L10n.text(R.string.term_use_art_button),26f,y+h*.96f,17f,u.ink.accent,488f)
            u.hit(L10n.text(R.string.term_use_art_zen),16f,y+h*.95f,508f,h*.04f){host.prefs.edit().putBoolean("ascii_zen",true).apply();host.chooseArt()}
        }
    }
    private fun dashboard(u:TerminalUi,y:Float,h:Float) {
        val gap=14f
        val usable=h-4*gap
        val quickHeight=max(usable*.22f,67f*u.fontScale+12f)
        val agendaHeight=max(usable*.10f,40f*u.fontScale+18f)
        val overviewHeight=usable-quickHeight-agendaHeight
        if(overviewHeight<240f){
            quick(u,275f,y,248f,h)
            val weatherHeight=h*.65f
            weather(u,16f,y,248f,weatherHeight,false)
            calendarWidget.draw(u,16f,y+weatherHeight+gap,248f,h-weatherHeight-gap,compact=true)
            return
        }

        val clockHeight=overviewHeight*.30f
        clock(u,y,clockHeight)
        val statusY=y+clockHeight+gap
        val statusHeight=overviewHeight*.25f
        system(u,16f,statusY,248f,statusHeight)
        net(u,275f,statusY,248f,statusHeight)
        val weatherY=statusY+statusHeight+gap
        val weatherHeight=overviewHeight-clockHeight-statusHeight
        weather(u,16f,weatherY,508f,weatherHeight,false)
        val rowY=weatherY+weatherHeight+gap
        quick(u,16f,rowY,248f,quickHeight)
        calendar(u,275f,rowY,248f,quickHeight)
        val agendaY=rowY+quickHeight+gap
        calendarWidget.draw(u,16f,agendaY,508f,agendaHeight,compact=true)
    }
    private fun system(u:TerminalUi,x:Float,y:Float,w:Float,h:Float) {
        val d=host.device;u.panel(L10n.text(R.string.term_sys),x,y,w,h)
        val top=y+max(25f,22f*u.fontScale)
        val gap=min(26f*u.fontScale,(y+h-top-6f)/5)
        if(gap<=3f)return
        val font=min(18f,(gap-3f)/u.fontScale)
        val labelW=w*.22f
        val barW=w*.48f
        val valueX=x+w*.74f
        val rows=listOf(Triple(L10n.text(R.string.term_bat),d.batteryLevel/100f,if(d.batteryLevel>=0)"${d.batteryLevel}%" else "—"),Triple(L10n.text(R.string.term_mem),if(d.memoryTotal>0)d.memoryUsed.toFloat()/d.memoryTotal else 0f,if(d.memoryTotal>0)"${d.memoryUsed*100/d.memoryTotal}%" else "—"),Triple(L10n.text(R.string.term_disk),if(d.storageTotal>0)d.storageUsed.toFloat()/d.storageTotal else 0f,if(d.storageTotal>0)"${d.storageUsed*100/d.storageTotal}%" else "—"))
        rows.forEachIndexed { i,r->
            val row=top+i*gap
            u.text(r.first,x+7,row,font,u.ink.dim,labelW-10f)
            val barH=min(7f,gap*.3f)
            u.bar(x+labelW,row+(font*u.fontScale-barH)/2,barW,barH,r.second)
            u.text(r.third,valueX,row,font,u.ink.fg,x+w-4f-valueX)
        }
        val ty=top+3*gap
        val temperature=if(d.batteryTemp.isFinite())String.format(L10n.locale,"%.1f°C",d.batteryTemp) else "—"
        val voltage=if(d.batteryVoltage.isFinite())String.format(L10n.locale,"%.2fV",d.batteryVoltage) else "—"
        u.text(L10n.text(R.string.term_temperature,temperature),x+7,ty,font,u.ink.dim,w*.63f-12f)
        u.text(voltage,x+w*.63f,ty,font,u.ink.dim,w*.37f-6f)
        val up=SystemClock.elapsedRealtime()/1000
        u.text(L10n.text(R.string.term_uptime,up/3600,up/60%60,up%60),x+7,ty+gap,font,u.ink.dim,w-14)
        u.hit(L10n.text(R.string.term_system_gauges),x,y,w,h){host.open(Intent(Settings.ACTION_SETTINGS))}
    }
    private fun speed(n:Long):String=when{n<0->"—";n>=1024*1024->L10n.text(R.string.term_speed_mb,n/1048576.0);n>=1024->L10n.text(R.string.term_speed_kb,n/1024);else->L10n.text(R.string.term_speed_bytes,n)}
    private fun net(u:TerminalUi,x:Float,y:Float,w:Float,h:Float) {
        val d=host.device;u.panel(L10n.text(R.string.term_net),x,y,w,h,d.networkName)
        val top=y+max(25f,22f*u.fontScale)
        val size=min(18f,(y+h-top-8f)/(2.5f*u.fontScale)).coerceAtLeast(0f)
        val line=size*u.fontScale+3f
        u.text("↓ ${speed(d.rxSpeed)}",x+6,top,size,u.ink.fg,w*.52f);u.text("↑${speed(d.txSpeed)}",x+w*.60f,top,size,u.ink.fg,w*.39f)
        val history=d.networkHistory;val peak=history.maxOfOrNull{max(it.first,it.second)}?:0L
        val gy=top+line+8f;val gh=max(0f,y+h-line-7f-gy);val steps=max(1,history.size-1)
        u.line(x+9,gy+gh,x+w-9,gy+gh,u.ink.faint)
        history.forEachIndexed{i,p->val px=x+9+(w-18)*i/steps;val ry=(p.first.toFloat()/max(1L,peak))*gh;val ty=(p.second.toFloat()/max(1L,peak))*gh
            for(k in 0..(ry/4).toInt())u.dot(px,gy+gh-k*4,1f,u.ink.accent)
            if(ty>1)u.dot(px+1.5f,gy+gh-ty,1f,u.ink.fg)
        }
        u.text(L10n.text(R.string.term_net_peak,speed(peak)),x+6,y+h-line-4f,size,u.ink.dim,w-12)
        u.hit(L10n.text(R.string.term_internet_panel),x,y,w,h){host.quick("internet")}
    }
    private fun drawWeatherPage(u:TerminalUi,y:Float,h:Float) {
        val gap=14f
        val imperial=host.prefs.getString("units","c")=="f"
        val clock24=host.prefs.getBoolean("clock24",true)
        if(logicalHeight<460f){
            val weatherWidth=300f
            weather(u,16f,y,weatherWidth,h,true)
            hourlyForecast.draw(u,16f+weatherWidth+gap,y,508f-weatherWidth-gap,h,host.device.weather,
                imperial,clock24,vertical=true)
            return
        }
        val hourlyHeight=min(88f*u.fontScale,h*.48f)
        val clockRoom=if(u.fontScale>1.27f)520f else 360f
        val sceneTop=if(h-hourlyHeight>=clockRoom){
            val clockHeight=min(h*.17f,160f)
            clock(u,y,clockHeight)
            y+clockHeight+gap
        }else y
        val hourlyTop=y+h-hourlyHeight
        weather(u,16f,sceneTop,508f,max(1f,hourlyTop-sceneTop-gap),true)
        hourlyForecast.draw(u,16f,hourlyTop,508f,hourlyHeight,host.device.weather,imperial,clock24)
    }

    private fun temp(n:Double):Int=(if(host.prefs.getString("units","c")=="f")n*1.8+32 else n).roundToInt()
    private fun weather(u:TerminalUi,x:Float,y:Float,w:Float,h:Float,large:Boolean) {
        val weather=host.device.weather
        val style=WeatherArtStyle.fromKey(host.prefs.getString("weather_art",null))
        val title=L10n.text(R.string.term_wx)
        val city=weather?.city?:host.prefs.getString("weather_city","")?.takeIf{it.isNotBlank()}?:L10n.text(R.string.term_location_off)
        u.panel(title,x,y,w,h)
        val cityStart=max(86f,38f+u.textWidth(title))
        u.text(city,x+cityStart,y,18f,u.ink.dim,max(0f,w-cityStart-58f))
        if(u.fontScale>1.27f||h<145f||w<380f){
            drawWeatherSummary(u,x,y,w,h,weather,style)
            return
        }
        val reef=style==WeatherArtStyle.REEF
        val darkScene=reef || style==WeatherArtStyle.WINTER_FOREST || style==WeatherArtStyle.WINTER_STATION
        val full=style.sector!=null || style==WeatherArtStyle.FOREST_LAKE || style==WeatherArtStyle.FOREST_LAKE_TRUE_ASCII || darkScene || style==WeatherArtStyle.BAKED
        val artworkScrim=if(darkScene)0 else 0x040a12
        val artworkInk=full && (!darkScene || u.ink.print)
        val fg=if(artworkInk)0xffe6efff.toInt() else u.ink.fg
        val bright=if(artworkInk)0xfff6fbff.toInt() else u.ink.bright
        val dim=if(artworkInk)0xffbad0e6.toInt() else u.ink.dim
        val accent=if(artworkInk)0xff9ed4ff.toInt() else u.ink.accent
        if(full){
            val artHeight=max(1f,h-32)
            if(reef) ClownfishReefRenderer.draw(u,x+8,y+24,w-16,artHeight,weather,100f,if(weather==null)53f else 32f)
            else host.weatherArtwork.draw(u,x+8,y+24,w-16,artHeight,weather,style,host.device.saver)
            u.rect(x+8,y+24,w-16,100f,if(style.sector!=null) 0x99040a12.toInt() else 0x70000000 or artworkScrim)
        }
        if(weather==null){
            if(!full)host.weatherArtwork.draw(u,x+8,y+76,w-16,max(1f,h-130),null,style,host.device.saver)
            if(full)u.rect(x+8,y+h-61,w-16,53f,0x80000000.toInt() or artworkScrim) else u.rect(x+9,y+26,w-18,46f,u.ink.bg)
            u.text(L10n.text(if(host.prefs.getString("weather_city","").isNullOrBlank())R.string.term_weather_not_configured else R.string.term_forecast_unavailable),x+16,y+29,20f,fg,w-32)
            u.text(host.device.weatherStatus,x+16,y+h-48,16f,dim,w-32)
            u.text(L10n.text(R.string.term_choose_city_button),x+16,y+h-27,17f,accent,w-32)
            u.hit(L10n.text(R.string.term_configure_weather),x,y,w,h){host.weatherSettings()}
            weatherRefresh(u,x+w-54,y-12)
            return
        }
        val infoH=if(large)120f else 100f
        if(full)u.rect(x+8,y+h-40,w-16,32f,0x80000000.toInt() or artworkScrim)
        if(style==WeatherArtStyle.LANDSCAPE)SkyRenderer.draw(u,x+8,y+28,w-16,h-73,weather)
        if(!full)u.rect(x+9,y+24,min(185f,w*.42f),infoH,u.ink.bg)
        u.text(SkyRenderer.description(weather.code),x+17,y+26,18f,bright,205f)
        val temperature=temp(weather.temperature)
        val tempWidth=if(temperature<=-10)125f else 85f
        u.clock(temperature.toString(),x+17,y+49,tempWidth,57f,bright)
        u.text("°${host.prefs.getString("units","c")?.uppercase(Locale.ROOT)}",x+24+tempWidth,y+55,20f,accent)
        u.text(L10n.text(R.string.term_weather_feels,temp(weather.feels),weather.humidity),if(full)x+235 else x+17,if(full)y+76 else y+113,18f,fg,if(full)w-250 else 220f)
        val imperial=host.prefs.getString("units","c")=="f"
        val wind=(weather.wind*(if(imperial).621371 else 1.0)).roundToInt()
        u.text(L10n.text(if(imperial)R.string.term_weather_wind_miles else R.string.term_weather_wind_km,wind),if(full)x+235 else x+17,if(full)y+100 else y+135,18f,dim)
        if(style!=WeatherArtStyle.LANDSCAPE&&!full)host.weatherArtwork.draw(u,x+225,y+66,w-241,max(1f,h-116),weather,style,host.device.saver)
        for(i in 0..2){
            val date=weather.dailyDates.getOrNull(i)
            val day=try{LocalDate.parse(date).format(weekdayFormatter).lowercase(L10n.locale)}catch(e:Exception){"—"}
            u.text("$day ↑${weather.dailyHigh.getOrNull(i)?.let{temp(it)}?:"—"} ↓${weather.dailyLow.getOrNull(i)?.let{temp(it)}?:"—"}",x+8+i*(w-16)/3,y+h-27,17f,fg,(w-16)/3)
        }
        val cached=System.currentTimeMillis()-weather.updated>3600000
        u.text(weather.source,x+w-260,y+28,14f,dim,250f)
        u.text(weatherStatus(weather,cached),x+w-260,y+47,13f,if(cached&&!host.device.weatherRefreshing){if(full)0xffffc46b.toInt() else u.ink.warn}else dim,250f)
        u.hit(L10n.text(R.string.term_weather_settings),x,y,w,h){host.weatherSettings()}
        weatherRefresh(u,x+w-54,y-12)
    }
    private fun weatherStatus(weather:WeatherState,cached:Boolean):String {
        if(weatherLabelTime!=weather.updated) {
            weatherLabelTime=weather.updated
            val stamp=WEATHER_TIME.format(Instant.ofEpochMilli(weather.updated).atZone(ZoneId.systemDefault()))
            weatherUpdatedLabel=L10n.text(R.string.term_weather_updated,stamp)
            weatherCachedLabel=L10n.text(R.string.term_weather_cached,stamp)
        }
        return when {
            host.device.weatherRefreshing->L10n.text(R.string.term_weather_refreshing)
            host.device.weatherHasError->host.device.weatherStatus
            cached->weatherCachedLabel
            else->weatherUpdatedLabel
        }
    }
    private fun drawWeatherSummary(u:TerminalUi,x:Float,y:Float,w:Float,h:Float,weather:WeatherState?,style:WeatherArtStyle) {
        val header=max(24f,22f*u.fontScale)
        val top=y+header+4
        val room=h-header-8
        val left=x+12f
        val right=x+w-12f
        val space=right-left
        if(room>0f&&space>0f){
            if (style.sector != null) {
                host.weatherArtwork.draw(u,left,top,space,room,weather,style,host.device.saver)
                u.rect(left,top,space,room,TerminalUi.withAlpha(u.ink.bg,if(u.ink.print) 194 else 160))
            }
            val line=min(15f*u.fontScale+4f,room/(if(weather==null)4f else 5.5f))
            val font=(line-3f).coerceAtLeast(1f)/u.fontScale
            if(weather==null){
                val message=L10n.text(if(host.prefs.getString("weather_city","").isNullOrBlank())
                    R.string.term_weather_not_configured else R.string.term_forecast_unavailable)
                val sceneHeight=room-3*line
                u.text(message,left,top,font,u.ink.fg,space)
                if(style.sector==null && sceneHeight>=18f)host.weatherArtwork.draw(u,left,top+line,space,sceneHeight,null,style,host.device.saver)
                u.text(host.device.weatherStatus,left,top+room-2*line,font,u.ink.dim,space)
                u.text(L10n.text(R.string.term_choose_city_button),left,top+room-line,font,u.ink.accent,space)
            }else{
                val middle=left+space*.46f
                val col=right-middle
                val imperial=host.prefs.getString("units","c")=="f"
                val description=SkyRenderer.description(weather.code)
                val degrees="${temp(weather.temperature)}°${if(imperial)"F" else "C"}"
                u.text(description,left,top,font,u.ink.fg,middle-left-8)
                u.text(degrees,left,top+line,1.3f*font,u.ink.bright,middle-left-8)
                val cached=System.currentTimeMillis()-weather.updated>3600000
                u.text(weather.source,middle,top,font,u.ink.dim,col)
                val status=weatherStatus(weather,cached)
                u.text(status,middle,top+line,font,u.ink.dim,col)
                val details=L10n.text(R.string.term_weather_feels,temp(weather.feels),weather.humidity)
                val wind=(weather.wind*(if(imperial).621371 else 1.0)).roundToInt()
                val windLabel=L10n.text(if(imperial)R.string.term_weather_wind_miles else R.string.term_weather_wind_km,wind)
                val showDetails=room>=6*line+50
                if(showDetails){
                    u.text(details,left,top+2.35f*line,font,u.ink.dim,space*.66f)
                    u.text(windLabel,right-space*.31f,top+2.35f*line,font,u.ink.dim,space*.31f)
                }
                val end=top+room
                val sceneTop=top+(if(showDetails)3.5f else 2.5f)*line
                val sceneBottom=end-2f*line
                if(style.sector==null && sceneBottom-sceneTop>=18f)host.weatherArtwork.draw(u,left,sceneTop,space,sceneBottom-sceneTop,weather,style,host.device.saver)
                for(i in 0..2){
                    val label=runCatching { LocalDate.parse(weather.dailyDates[i]).format(weekdayFormatter).lowercase(L10n.locale) }.getOrDefault("—")
                    val high=weather.dailyHigh.getOrNull(i)?.let{temp(it)}?:"—"
                    val low=weather.dailyLow.getOrNull(i)?.let{temp(it)}?:"—"
                    val start=left+i*space/3
                    val cellWidth=space/3-6
                    val range="↑$high ↓$low"
                    val rangeFont=font*min(1f,max(0f,cellWidth-3f)/u.textWidth(range,font))
                    u.text(label,start,end-2*line,font,u.ink.dim,cellWidth)
                    u.text(range,start,end-line,rangeFont,u.ink.fg,cellWidth)
                    if(u.recordHits)u.accessText.add(TerminalText(RectF(start,end-2*line,start+space/3,end),"$label ↑$high ↓$low"))
                }
                if(u.recordHits)u.accessText.add(TerminalText(RectF(left,top,right,top+2*line),
                    "${weather.city} · $description · $degrees · $details · $windLabel · ${weather.source} · $status"))
            }
        }
        u.hit(L10n.text(if(weather==null)R.string.term_configure_weather else R.string.term_weather_settings),x,y,w,h){host.weatherSettings()}
        weatherRefresh(u,x+w-54,y-12)
    }
    private fun weatherRefresh(u:TerminalUi,x:Float,y:Float) {
        val loading=host.device.weatherRefreshing
        val save=u.canvas.save()
        if(loading)u.canvas.rotate(u.time*180f%360f,x+24,y+24)
        val size=30f/u.fontScale
        u.text("↻",x+(48-u.textWidth("↻",size))/2,y+9,size,if(loading)u.ink.dim else u.ink.accent)
        u.canvas.restoreToCount(save)
        u.hit(L10n.text(if(loading)R.string.term_refreshing_weather else R.string.term_refresh_weather),x,y,48f,48f){
            if(!host.device.weatherRefreshing) {
                if(!host.prefs.getBoolean("weather_enabled",true))host.weatherSettings() else host.device.refreshWeather()
            }
        }
    }
    private fun quick(u:TerminalUi,x:Float,y:Float,w:Float,h:Float,blockId:String="main") {
        val actions=quickNames();val d=host.device;u.panel(L10n.text(R.string.term_quick),x,y,w,h,L10n.text(R.string.common_edit))
        val top=y+max(30f,23f*u.fontScale+6f);val bottom=y+h-6f
        val contentH=bottom-top
        val rowH=min(44f*u.fontScale,max(32f,contentH))
        val zone=gestures.quickArea(blockId)
        val maxScroll=max(0f,actions.size*rowH-contentH)
        if(u.recordHits)zone.place(x+2f,top,x+w-4f,bottom,maxScroll)
        val scroll=zone.offset.coerceIn(0f,maxScroll)
        val saved=u.canvas.save()
        u.canvas.clipRect(x+2f,top,x+w-4f,bottom)
        actions.forEachIndexed{i,name->
            val state=when(name){"torch"->if(d.torch)"on" else "off";"wifi"->if(d.wifi)"on" else "off";"bluetooth"->if(d.bluetooth)"on" else "off";"sound"->when(d.sound){"sound"->"ring";"vibrate"->"vibr";"silent"->"mute";else->"—"};"do not disturb"->if(d.dnd)"on" else "off";"location"->if(d.location)"on" else "off";"battery saver"->if(d.saver)"on" else "off";else->"↗"}
            val yy=top+i*rowH-scroll
            val hitTop=max(top,yy);val hitBottom=min(bottom,yy+rowH)
            if(hitBottom<=hitTop)return@forEachIndexed
            val on=state!="off" && state!="mute" && state!="—"
            val label=L10n.actionName(name);val stateLabel=L10n.valueName(state)
            val textSize=min(20f,(rowH-4f)/u.fontScale)
            val stateSize=min(18f,textSize)
            val ty=yy+(rowH-textSize*u.fontScale)/2f
            if(i%2==0)u.rect(x+4f,yy+1f,w-8f,rowH-3f,TerminalUi.withAlpha(u.ink.border,26))
            u.dot(x+14f,yy+rowH/2f,3f,if(on)u.ink.accent else u.ink.border)
            val sw=min(u.textWidth(stateLabel,stateSize),w*.42f)
            val right=x+w-(if(maxScroll>0f)22f else 14f)
            u.text(label,x+30f,ty,textSize,if(on)u.ink.fg else u.ink.dim,right-sw-8f-(x+30f))
            u.text(stateLabel,right-sw,ty,stateSize,if(on)u.ink.accent else u.ink.dim,sw)
            u.hit(L10n.text(R.string.term_action_state,label,stateLabel),x+2f,hitTop,w-6f,hitBottom-hitTop){host.quick(name)}
        }
        u.canvas.restoreToCount(saved)
        if(maxScroll>0f&&contentH>0f&&actions.isNotEmpty()){
            val thumbH=min(contentH,max(24f,contentH*contentH/(actions.size*rowH)))
            u.rect(x+w-9f,top+(contentH-thumbH)*(scroll/maxScroll),3f,thumbH,u.ink.border)
        }
        u.hit(L10n.text(R.string.term_edit_quick),x+w-72,y-3,72f,28f){host.editQuick()}
    }
    private fun refreshLayout() {
        val raw=host.prefs.getString(DashboardLibrary.KEY,"")?: ""
        if(raw==layoutSource)return
        layoutSource=raw
        layout=DashboardLibrary.activeLayout(DashboardLibrary.load(host.prefs))
        layoutRects=null
    }
    private fun customDashboard(u:TerminalUi,y:Float,h:Float) {
        val lay=layout?:return dashboard(u,y,h)
        val key="${lay.name}|${lay.blocks.hashCode()}|${u.fontScale}|${logicalHeight}"
        if(layoutRects==null||layoutGeomKey!=key){
            val placed=DashboardGrid.place(lay.blocks.map{it.cell()},lay.blocks.map{minSizeFor(it,u,h)})
            layoutRects=DashboardGrid.pixels(placed,y,h,16f,10f,540f)
            layoutGeomKey=key
            // 24 rows on a short area (landscape tablet) leaves unreadable
            // slivers; fall back to the adaptive stock screen like overflow.
            val cellH=(h-10f*(DashboardGrid.ROWS-1))/DashboardGrid.ROWS
            layoutOverflow=placed.any{it==null}||cellH<6f
        }
        if(layoutOverflow){
            // Not enough room on this screen: keep the source untouched and show
            // the adaptive stock layout with an explanation instead.
            dashboard(u,y,h)
            u.text(L10n.text(R.string.term_layout_overflow),16f,y+h-26f,16f,u.ink.warn,508f)
            return
        }
        lay.blocks.forEachIndexed{i,b->
            val p=layoutRects!![i]?:return@forEachIndexed
            val saved=u.canvas.save()
            u.canvas.clipRect(p.x,p.y,p.x+p.w,p.y+p.h)
            drawBlock(u,p.x,p.y,p.w,p.h,b)
            u.canvas.restoreToCount(saved)
        }
    }
    private fun minSizeFor(b:DashboardBlock,u:TerminalUi,h:Float):Pair<Int,Int> =
        DashboardGrid.minSizeFor(b.kind,u.fontScale)
    internal fun drawBlock(u:TerminalUi,x:Float,y:Float,w:Float,h:Float,b:DashboardBlock) {
        when(b.kind){
            DashboardBlock.Kind.CLOCK->clockBlock(u,x,y,w,h,b)
            DashboardBlock.Kind.WEATHER->weather(u,x,y,w,h,large=h>260f)
            DashboardBlock.Kind.SYSTEM->system(u,x,y,w,h)
            DashboardBlock.Kind.NET->net(u,x,y,w,h)
            DashboardBlock.Kind.QUICK->quick(u,x,y,w,h,b.id)
            DashboardBlock.Kind.MONTH->calendarWidget.draw(u,x,y,w,h,compact=h<300f)
            DashboardBlock.Kind.EVENTS->eventsBlock(u,x,y,w,h)
            DashboardBlock.Kind.MEDIA->media(u,x,y,w,h)
            DashboardBlock.Kind.TASKS->tools.draw("todo",u,x,y,w,h)
            DashboardBlock.Kind.VOICE->voiceBlock(u,x,y,w,h)
        }
    }
    private fun clockBlock(u:TerminalUi,x:Float,y:Float,w:Float,h:Float,b:DashboardBlock) {
        val zone=runCatching{ZoneId.of(b.options.optString("zone",""))}.getOrNull()?:ZoneId.systemDefault()
        val now=ZonedDateTime.now(zone)
        val is24=b.options.optString("fmt","24")!="12"
        u.panel(L10n.text(R.string.term_block_clock),x,y,w,h,zone.id)
        val header=max(24f,23f*u.fontScale)
        val dateHeight=18f*systemFont
        val showDate=h-header>=dateHeight+50f
        val clockH=min(h-header-8f-(if(showDate)dateHeight+4f else 0f),w*.7f)
        val time=now.format(DateTimeFormatter.ofPattern(if(is24)"HH:mm" else "hh:mm"))
        val suffix=if(is24) now.format(DateTimeFormatter.ofPattern("ss"))
            else L10n.text(if(now.hour<12)R.string.term_am else R.string.term_pm)
        val suffixW=u.textWidth(suffix,16f)+10f
        val showSuffix=w>=suffixW+110f&&clockH>=16f*u.fontScale
        u.clock(time,x+8,y+header,w-16-(if(showSuffix)suffixW else 0f),clockH,blinkColon=true,shadow=true,style=host.prefs.getString("clockFont","block")?: "block")
        if(showSuffix)u.text(suffix,x+w-suffixW,y+header+clockH-16f*u.fontScale,16f,u.ink.accent)
        if(showDate)u.text(now.format(dateFormatter).lowercase(L10n.locale),x+10,y+header+clockH+4f,dateHeight/u.fontScale,u.ink.fg,w-20)
        u.hit(L10n.text(R.string.term_clock_alarms),x,y,w,h){host.open(Intent(AlarmClock.ACTION_SHOW_ALARMS))}
    }
    private fun eventsBlock(u:TerminalUi,x:Float,y:Float,w:Float,h:Float) {
        u.panel(L10n.text(R.string.term_block_events),x,y,w,h,L10n.pageName("agenda"))
        val zone=ZoneId.systemDefault();val now=System.currentTimeMillis()
        val upcoming=host.device.events.filter{it.end>=now}.sortedBy{it.start}.take(max(1,(h/44f).toInt()))
        if(upcoming.isEmpty())u.text(L10n.text(R.string.term_no_events),x+10,y+34,17f,u.ink.dim,w-20)
        upcoming.forEachIndexed{i,ev->
            val yy=y+30+i*40
            val time=if(ev.allDay)L10n.text(R.string.term_all_day) else Instant.ofEpochMilli(ev.start).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm"))
            u.text(time,x+10,yy,17f,u.ink.accent,66f)
            u.text(ev.title,x+82,yy,17f,u.ink.fg,w-94)
        }
        u.hit(L10n.text(R.string.term_open_calendar),x,y,w,h){host.open(Intent(Intent.ACTION_VIEW,Uri.parse("content://com.android.calendar/time/${System.currentTimeMillis()}")))}
    }
    private fun voiceBlock(u:TerminalUi,x:Float,y:Float,w:Float,h:Float) {
        u.panel(L10n.text(R.string.term_block_voice),x,y,w,h)
        u.text("●",x+w/2-4f,y+h*.32f,26f,u.ink.accent)
        u.text(L10n.actionName("voicenote"),x+8,y+h-32,16f,u.ink.fg,w-16)
        u.hit(L10n.text(R.string.term_block_voice),x,y,w,h){host.quick("voicenote")}
    }
    private fun calendar(u:TerminalUi,x:Float,y:Float,w:Float,h:Float) {
        val now=LocalDate.now();val month=now.withDayOfMonth(1);val first=month.dayOfWeek.value-1
        u.panel(now.format(monthFormatter).lowercase(L10n.locale),x,y,w,h,now.year.toString())
        val inset=12f
        val cw=(w-inset*2)/7f
        val weeks=(first+month.lengthOfMonth()+6)/7
        val top=y+max(32f,20f*u.fontScale+12f)
        val available=max(0f,y+h-10f-top)
        val rowH=min(30f*u.fontScale,available/(weeks+1))
        val textSize=min(17f,rowH*.72f/u.fontScale)
        val glyphH=textSize*u.fontScale
        val gridY=top+(available-rowH*(weeks+1))/2f
        for(i in 0..6){
            val label=weekdayLabels[i]
            val center=x+inset+(i+.5f)*cw
            u.text(label,center-u.textWidth(label,textSize)/2f,gridY+(rowH-glyphH)/2f,textSize,u.ink.dim,cw)
        }
        val zone=ZoneId.systemDefault()
        for(day in 1..month.lengthOfMonth()){
            val idx=first+day-1
            val center=x+inset+(idx%7+.5f)*cw
            val py=gridY+(1+idx/7)*rowH+(rowH-glyphH)/2f
            val label=day.toString()
            val labelW=u.textWidth(label,textSize)
            val selected=day==now.dayOfMonth
            if(selected){
                val markW=min(cw-4f,max(u.textWidth("00",textSize)+6f,glyphH+6f))
                u.rect(center-markW/2f,py-2f,markW,glyphH+4f,u.ink.accent)
            }
            val busy=host.device.events.any{Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate()==month.withDayOfMonth(day)}
            u.text(label,center-labelW/2f,py,textSize,if(selected)u.ink.bg else if(idx%7>=5)u.ink.dim else u.ink.fg,cw)
            if(busy)u.dot(center+labelW/2f+3f,py+glyphH*.8f,1.5f,if(selected)u.ink.bg else u.ink.accent)
        }
        u.hit(L10n.text(R.string.term_open_calendar),x,y,w,h){host.open(Intent(Intent.ACTION_VIEW,Uri.parse("content://com.android.calendar/time/${System.currentTimeMillis()}")))}
    }
    private fun log(u:TerminalUi,x:Float,y:Float,w:Float,h:Float) {
        val notices=host.device.notifications
        u.panel(L10n.text(R.string.term_notifications,notices.size),x,y,w,h,L10n.pageName("agenda"))
        u.hit(L10n.text(R.string.term_open_agenda),x+w-113,y-2,113f,28f){val p=host.pages();val i=p.indexOf("agenda");if(i>=0)pageIndex=i else host.open(Intent(Intent.ACTION_VIEW,Uri.parse("content://com.android.calendar/time/${System.currentTimeMillis()}")));invalidate()}
        val lines=max(0,((h-33)/24).toInt())
        if(notices.isEmpty()){
            val enabled=Settings.Secure.getString(context.contentResolver,"enabled_notification_listeners")?.contains(context.packageName)==true
            if(!enabled){u.text(L10n.text(R.string.term_notifications_off),x+9,y+29,18f,u.ink.dim,w-18);if(h>74)u.text(L10n.text(R.string.term_enable_notifications_button),x+9,y+54,17f,u.ink.accent,w-18);u.hit(L10n.text(R.string.term_enable_notifications),x,y+23,w,h-23){host.open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}}
            else {u.text(L10n.text(R.string.term_no_notifications),x+9,y+29,18f,u.ink.dim,w-18);if(h>90)scope(u,x+10,y+65,w-20,h-75)}
        }else for(i in 0 until min(lines,notices.size)){
            val n=notices[i];val yy=y+28+i*24;val hour=Instant.ofEpochMilli(n.time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
            val message=if(n.title.isNotEmpty())"${n.title}: ${n.text}" else n.text
            val typed=((System.currentTimeMillis()-n.time).coerceAtLeast(0)/22).coerceAtMost(message.length.toLong()).toInt()
            u.text(hour,x+7,yy,17f,u.ink.dim);u.text(n.app.lowercase(),x+73,yy,17f,u.ink.accent,113f);u.text(message.take(typed),x+197,yy,17f,u.ink.fg,w-204)
            u.hit("${n.app}: ${n.title} ${n.text}",x+3,yy-2,w-6,24f,hold={host.choose(n.app,listOf(L10n.text(R.string.term_open),L10n.text(R.string.term_dismiss))){if(it==0)openNotice(n) else host.device.dismissNotice(n.key)}}){openNotice(n)}
        }
    }
    private fun openNotice(n:Notice){if(!NotificationBridge.open(n.key))host.toast(L10n.text(R.string.term_notice_no_action))}
    private fun scope(u:TerminalUi,x:Float,y:Float,w:Float,h:Float){var previous=y+h/2;for(i in 0..(w/3).toInt()){val xx=x+i*3;val v=y+h/2+sin(i*.12f+u.time)*h*.18f*sin(i*.03f-u.time*.4f);if(i>0)u.line(xx-3,previous,xx,v,u.ink.border);previous=v}}
    private fun media(u:TerminalUi,x:Float,y:Float,w:Float,h:Float) {
        val media=host.device.media;u.panel(L10n.pageName("media"),x,y,w,h,L10n.text(if(media?.playing==true)R.string.term_playing else R.string.term_paused))
        if(media==null){u.text(L10n.text(R.string.term_nothing_playing),x+17,y+43,22f,u.ink.dim,w-34);u.text(L10n.text(R.string.term_enable_media),x+17,y+79,17f,u.ink.dim,w-34);u.hit(L10n.text(R.string.term_media_access),x,y,w,h){host.open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))};return}
        val large=h>300;val center=y+if(large)h*.4f else 31f
        if(large)for(i in 0..20){val level=if(media.playing)(.3f+.7f*abs(sin(i*.9f+u.time*(i%3+2)))) else .08f;for(j in 0..(level*25).toInt())u.rect(x+21+i*(w-42)/21,y+h*.34f-j*5,8f,3f,if(j>19)u.ink.fg else u.ink.accent)}
        u.text(media.title,x+17,center,if(large)25f else 20f,u.ink.bright,w-34);u.text(media.artist,x+17,center+30,18f,u.ink.dim,w-34)
        val barY=if(large)y+h*.64f else y+h-46
        u.bar(x+17,barY,w-34,4f,if(media.duration>0)media.position.toFloat()/media.duration else 0f)
        val by=if(large)y+h*.75f else y+h-34
        val labels=listOf("|◀",if(media.playing)"Ⅱ" else "▶","▶|");val actions=listOf("previous","toggle","next")
        labels.forEachIndexed{i,s->val bx=x+w*(.16f+i*.27f);u.text("[ $s ]",bx,by,22f,u.ink.fg);u.hit(L10n.text(when(i){0->R.string.term_media_previous;1->R.string.term_media_toggle;else->R.string.term_media_next}),bx-10,by-8,w*.24f,44f){host.device.mediaAction(actions[i])}}
    }
    private class DockLayout {
        var top=0f
        var left=0f
        var columns=1
        var cellWidth=0f
        var rowHeight=0f
    }

    private fun layoutDock(slotCount:Int,fontScale:Float) {
        val targetPx=ceil(48f*resources.displayMetrics.density).toInt()
        // Expand into side margins before wrapping. Use integer px when
        // counting columns so the exact five-target width does not round down.
        val marginPx=(16f*scale).roundToInt()
        val insetPx=if(slotCount*targetPx<=width-2*marginPx)marginPx else 0
        val availablePx=width-2*insetPx
        val columns=(availablePx/targetPx).coerceIn(1,slotCount)
        val rows=(slotCount+columns-1)/columns
        val rowPx=max(targetPx,ceil((18f*fontScale+12f)*scale).toInt())
        val contentPx=(logicalHeight*scale).roundToInt()
        dockLayout.top=(contentPx-(9f*scale).roundToInt()-rows*rowPx)/scale
        dockLayout.left=insetPx/scale
        dockLayout.columns=columns
        dockLayout.cellWidth=availablePx/(columns*scale)
        dockLayout.rowHeight=rowPx/scale
    }

    private fun footer(u:TerminalUi,dock:List<AppEntry?>) {
        val layout=dockLayout
        dock.forEachIndexed{i,app->
            val x=layout.left+(i%layout.columns)*layout.cellWidth
            val y=layout.top+(i/layout.columns)*layout.rowHeight
            val label=app?.let{host.dock.displayName(it)}
            if(app!=null&&label!=null&&u.fontScale>1.27f&&u.textWidth(label,18f)>layout.cellWidth-10f){
                val size=min(layout.rowHeight,layout.cellWidth)*.52f
                val iconX=x+(layout.cellWidth-size)/2
                val iconY=y+(layout.rowHeight-size)/2
                iconBounds.set(iconX,iconY,iconX+size,iconY+size)
                u.canvas.drawBitmap(app.icon,null,iconBounds,iconPaint)
            }else{
                u.text(label?:"+",x+5f,y+(layout.rowHeight-18f*u.fontScale)/2f,18f,if(app!=null)u.ink.fg else u.ink.dim,layout.cellWidth-10f)
            }
            val swipe = app?.let(host.dock::swipe)
            if (swipe != null) {
                val cx = x + layout.cellWidth / 2
                u.line(cx-6f,y+4f,cx,y,u.ink.fg,1.8f)
                u.line(cx,y,cx+6f,y+4f,u.ink.fg,1.8f)
            }
            u.targets.add(TouchTarget(RectF(x,y,x+layout.cellWidth,y+layout.rowHeight),
                label?.let{L10n.text(R.string.term_open_app,it)}?:L10n.text(R.string.term_choose_dock,i+1),
                click={if(app==null)host.dock.chooseSlot(i) else {host.drawer(false);host.device.launch(app)}},
                hold={host.dock.chooseSlot(i)},swipeUp=swipe))
        }
        val total=host.pages().size
        for(i in 0 until total)u.dot(270f+(i-(total-1)/2f)*12,logicalHeight-3,if(i==pageIndex)2f else 1.1f,if(i==pageIndex)u.ink.accent else u.ink.border)
    }
    private fun appMatches():List<AppEntry> {
        val apps=host.device.apps
        if(matchingQuery!=query||matchingApps!==apps){
            gestures.cancel()
            matchingQuery=query
            matchingApps=apps
            val q=query.trim().lowercase()
            matches=if(q.isEmpty())apps else apps.mapNotNull{app->
                appSearch.rank(q,app.label.lowercase())?.let{RankedApp(app,it)}
            }.sortedWith(APP_RANK).map{it.app}
        }
        return matches
    }
    private data class RankedApp(val app:AppEntry,val rank:Int)
    private fun drawFavorites(u:TerminalUi,y:Float,h:Float) {
        val titleH=max(40f,19f*u.fontScale+12f)
        val toggleY=y+titleH+8f
        val toggleH=max(56f,19f*u.fontScale+12f)
        u.text(L10n.text(R.string.term_favorite_apps),26f,y+(titleH-19f*u.fontScale)/2f,19f,u.ink.accent,328f)
        u.button(L10n.text(R.string.term_edit_button),369f,y,155f,titleH){host.favorites.edit()}
        val grid=host.favorites.grid
        fun layoutButton(x:Float,gridOption:Boolean,labelId:Int) {
            val selected=grid==gridOption
            val label=L10n.text(labelId)
            u.button(if(selected)"● $label" else label,x,toggleY,251f,toggleH){
                if(host.favorites.grid!=gridOption){
                    host.favorites.grid=gridOption
                    drawerScroll=0f
                }
            }
            if(selected)u.rect(x,toggleY+toggleH-2f,251f,2f,u.ink.accent)
        }
        layoutButton(16f,false,R.string.term_favorites_list)
        layoutButton(273f,true,R.string.term_favorites_grid)
        val listTop=toggleY+toggleH+12f
        val listSpace=y+h-3f-listTop
        val suggestionsHead=max(34f,19f*u.fontScale+15f)
        val suggestionRow=46f*u.fontScale
        val favoriteRow=appRowHeight(grid,u.fontScale)
        // Keep the user's favorites taking priority when larger text or a
        // compact viewport leaves too little room for the suggestions strip.
        val suggestionCount=((listSpace-favoriteRow-suggestionsHead)/suggestionRow).toInt().coerceIn(0,3)
        val sugg=if(suggestionCount>0)host.favorites.suggestions().take(suggestionCount) else emptyList()
        val suggH=if(sugg.isEmpty())0f else suggestionsHead+sugg.size*suggestionRow
        drawApps(u,listTop,listSpace-suggH,favoritesPage=true)
        if(suggH>0f)drawSuggestions(u,y+h-suggH,suggestionsHead,sugg)
    }

    /** Bottom strip of the favorites page: busy apps missing from favorites and dock. */
    private fun drawSuggestions(u:TerminalUi,y:Float,head:Float,sugg:List<AppEntry>) {
        u.text(L10n.text(R.string.term_suggests),26f,y+8f,19f,u.ink.accent,220f)
        u.text(L10n.text(R.string.term_suggests_hint),250f,y+10f,15f,u.ink.dim,270f)
        u.line(16f,y+head-4f,524f,y+head-4f,u.ink.border)
        val rowH=46f*u.fontScale
        val iconSize=21f*u.fontScale
        sugg.forEachIndexed{i,app->
            val yy=y+head+i*rowH
            if(i%2==0)u.rect(16f,yy,508f,rowH,u.ink.faint)
            val iconY=yy+(rowH-iconSize)/2
            iconBounds.set(28f,iconY,28f+iconSize,iconY+iconSize)
            u.canvas.drawBitmap(app.icon,null,iconBounds,iconPaint)
            val labelX=40f+iconSize
            u.text(app.label.lowercase(),labelX,yy+13*u.fontScale,21f,u.ink.fg,422f-labelX)
            u.text("×"+host.device.launchCount(app.component.flattenToString()),430f,yy+14*u.fontScale,18f,u.ink.dim,80f)
            u.line(26f,yy+rowH-1f,514f,yy+rowH-1f,TerminalUi.withAlpha(u.ink.border,90))
            if (u.recordHits) u.targets.add(TouchTarget(
                RectF(16f, yy, 524f, yy + rowH),
                L10n.text(R.string.term_add_favorite, app.label),
                click = {
                    host.favorites.toggle(app)
                    drawerScroll = 0f
                    host.redraw()
                },
                swipeSideways = { host.favorites.dismissSuggestion(app) }
            ))
        }
    }

    private fun appRowHeight(grid:Boolean,fontScale:Float)=(if(grid)96f else 49f)*fontScale

    private fun drawApps(u:TerminalUi,y:Float,h:Float,favoritesPage:Boolean=false) {
        if(h<=0f)return
        val list=if(favoritesPage)host.favorites.entries() else appMatches()
        val grid=favoritesPage&&host.favorites.grid
        val columns=if(grid)3 else 1
        val cellW=508f/columns
        val rowH=appRowHeight(grid,u.fontScale)
        val rows=(list.size+columns-1)/columns
        gestures.apps.place(16f,y,524f,y+h,max(0f,rows*rowH-h))
        val scrollOffset=gestures.apps.offset
        val saved=u.canvas.save();u.canvas.clipRect(16f,y,524f,y+h)
        if(list.isEmpty()){
            val buttonH=max(40f,19f*u.fontScale+10f)
            val buttonY=y+max(63f,20f*u.fontScale+36f)
            if(h>=20f*u.fontScale)u.text(L10n.text(if(favoritesPage)R.string.term_no_favorites else R.string.term_no_matching_apps),29f,y+min(20f,h-20f*u.fontScale),20f,u.ink.dim,482f)
            if(buttonY+buttonH<=y+h){
                if(favoritesPage)u.button(L10n.text(R.string.term_choose_apps_button),26f,buttonY,488f,buttonH){host.favorites.edit()}
                else u.button(L10n.text(R.string.term_web_search_button),26f,buttonY,488f,buttonH){webSearch()}
            }
        } else {
            val first=(scrollOffset/rowH).toInt()*columns
            val end=min(list.size,ceil((scrollOffset+h)/rowH).toInt()*columns)
            val iconSize=(if(grid)42f else 21f)*u.fontScale
            val partialTarget=20f*resources.displayMetrics.density/scale
            val minVisible=min(h/2f,max(rowH*.5f,min(rowH*.7f,partialTarget)))
            for(i in first until end){
                val yy=y+(i/columns)*rowH-scrollOffset
                val top=max(y,yy)
                val bottom=min(y+h,yy+rowH)
                // Never paint a sliver that cannot be used; every painted
                // clipped row or tile has exactly the same clipped hit box.
                if(bottom-top<minVisible)continue
                val app=list[i]
                val x=16f+(i%columns)*cellW
                val label=app.label.lowercase()
                if(grid){
                    u.rect(x+3f,yy+3f,cellW-6f,rowH-6f,u.ink.faint)
                    val iconX=x+(cellW-iconSize)/2
                    val iconY=yy+12f*u.fontScale
                    iconBounds.set(iconX,iconY,iconX+iconSize,iconY+iconSize)
                    u.canvas.drawBitmap(app.icon,null,iconBounds,iconPaint)
                    val labelX=x+max(9f,(cellW-u.textWidth(label,18f))/2)
                    u.text(label,labelX,yy+61f*u.fontScale,18f,u.ink.fg,cellW-18f)
                } else {
                    if(i%2==0)u.rect(x,yy,cellW,rowH,u.ink.faint)
                    u.line(26f,yy+rowH-1f,514f,yy+rowH-1f,TerminalUi.withAlpha(u.ink.border,90))
                    val visible=bottom-top
                    val visibleIcon=min(iconSize,visible*.7f)
                    val iconY=top+(visible-visibleIcon)/2
                    iconBounds.set(28f,iconY,28f+visibleIcon,iconY+visibleIcon)
                    u.canvas.drawBitmap(app.icon,null,iconBounds,iconPaint)
                    val labelX=40f+visibleIcon
                    val textSize=min(21f,visible*.85f/u.fontScale)
                    val labelY=top+(visible-textSize*u.fontScale)/2
                    u.text(label,labelX,labelY,textSize,u.ink.fg,512f-labelX)
                }
                u.hit(L10n.text(R.string.term_app_accessibility,app.label),x,top,cellW,bottom-top,hold={host.appMenu(app)}){
                    host.drawer(false);host.device.launch(app)
                }
            }
        }
        u.canvas.restoreToCount(saved)
        u.text(L10n.text(R.string.term_app_count,list.size),350f,headerHeight+5f,15f*systemFont/u.fontScale,u.ink.dim,174f)
    }
    fun launchFirst(){val first=appMatches().firstOrNull();if(first!=null){host.drawer(false);host.device.launch(first)} else webSearch()}
    private fun webSearch(){val q=query.trim();if(q.isEmpty())return;host.drawer(false);host.open(Intent(Intent.ACTION_VIEW,Uri.parse("https://www.google.com/search?q=${Uri.encode(q)}")))}
    private fun glass(u:TerminalUi) {
        if(!host.prefs.getBoolean("crt",true))return
        if(!u.ink.print)crtEffect.draw(u)
        else for(i in 0..800)u.dot((i*83.17f)%540,(i*67.31f)%logicalHeight,.45f,TerminalUi.withAlpha(u.ink.border,28))
    }
    private fun ripple(u:TerminalUi) {
        val elapsed=(SystemClock.uptimeMillis()-gestures.downTime)/1000f
        if(elapsed in 0f..0.6f)for(i in 0..47){
            val a=i*PI/24
            u.dot(gestures.downX+cos(a).toFloat()*elapsed*150,gestures.downY+sin(a).toFloat()*elapsed*150,.9f,TerminalUi.withAlpha(u.ink.accent,((1-elapsed/.6f)*110).toInt()))
        }
    }

    private fun swipePage(direction:Int):Boolean {
        val count=host.pages().size
        if (currentPage()=="living" && gestures.downY < dockLayout.top &&
            (count == 1 || !host.prefs.getBoolean("worldBackdrop", false)) &&
            world.swipe(direction, wrap = count == 1 && transientPage == null)) {
            playCue()
            return true
        }
        val next=(pageIndex+direction+count)%count
        if(next==pageIndex&&transientPage==null)return false
        playCue()
        host.animatePageChange(direction) {
            transientPage=null;pageIndex=next;drawerScroll=0f;invalidate()
        }
        return true
    }

    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) {
        super.onSizeChanged(w,h,oldw,oldh)
        host.finishPageTransition(true)
        gestures.cancel()
    }
    override fun onApplyWindowInsets(insets:WindowInsets):WindowInsets {
        if(drawer)invalidate()
        return super.onApplyWindowInsets(insets)
    }
    override fun computeScroll()=gestures.computeScroll()

    override fun onTouchEvent(event:MotionEvent):Boolean {
        if(host.isChangingPage){gestures.cancel();return true}
        if(editor.active){editor.onTouch(event);return true}
        return gestures.touch(event,drawer)
    }

    private fun playCue() {
        if (host.prefs.getBoolean("themeSounds", false)) {
            val effect = when (host.prefs.getString("themeCue","click")) {
                "key" -> android.media.AudioManager.FX_KEYPRESS_STANDARD
                "dial" -> android.media.AudioManager.FX_FOCUS_NAVIGATION_RIGHT
                "step" -> android.media.AudioManager.FX_KEYPRESS_RETURN
                else -> android.media.AudioManager.FX_KEY_CLICK
            }
            host.getSystemService(android.media.AudioManager::class.java)?.playSoundEffect(effect)
        }
    }

    override fun performClick():Boolean { super.performClick();playCue();return true }
    override fun getAccessibilityNodeProvider():AccessibilityNodeProvider=accessibility
    override fun dispatchHoverEvent(event:MotionEvent):Boolean=accessibility.dispatchHover(event)||super.dispatchHoverEvent(event)

    private companion object {
        val HEADER_TIME:DateTimeFormatter=DateTimeFormatter.ofPattern("HH:mm")
        val WEATHER_TIME:DateTimeFormatter=DateTimeFormatter.ofPattern("HH:mm")
        val APP_RANK=compareBy<RankedApp>{it.rank}.thenBy{it.app.label}
    }
}
