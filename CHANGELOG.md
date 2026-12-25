# Phosphor — independent Android implementation

## 1.8.9 — pocket cat, aquarium, satellite tracker and dock shortcuts

- **Pocket cat:** name, feed, pet, play with or put your cat to sleep. Care persists across restarts. An optional miniature cat appears above the dock.
- **Night aquarium:** feed animated ASCII fish by tapping the tank, pick moon, neon or dusk lighting, and pause the scene.
- **Satellites:** download CelesTrak orbits and see approximate passes above a chosen location. The catalog is cached for offline use; observer coordinates stay on the device.
- **Dock shortcuts:** hold a dock app to assign a swipe-up action that opens a second app, runs a quick action or opens a page. An ordinary tap still opens the original app.
- Android version: 1.8.9 / versionCode 25.

## 1.8.1 — uninstall fix

- The long-press **uninstall** item now works: the system uninstall confirmation screen appeared to open and silently close because Android requires the calling app to hold `REQUEST_DELETE_PACKAGES`. The permission is added to the manifest; it is a normal install-time permission, so it is granted on update without any user action.
- Android version: 1.8.1 / versionCode 17.

## 1.8.0 — voice note

- New **Voice note** (RU: **«Голосовая заметка»**) quick action: opens a terminal-style dialog that listens to the microphone and transcribes Russian speech on-device with sherpa-onnx (streaming zipformer2 small ru, int8). The model (~28 MB) downloads from Hugging Face on first use, is SHA-256 verified, and nothing is uploaded anywhere.
- Three buttons in the dialog: **copy** — puts the text on the clipboard, stops listening and closes; **save** — stops listening and inserts the text at the top of the notes page with a separator line; **cancel** — stops listening and closes.
- Quick panel rows are larger with scrolling when needed (up to 10 actions); existing quick lists pick up the voice note item automatically.
- Dialog button captions (copy / save / cancel) are centered vertically with font metrics; they previously sat visibly high inside the buttons.
- Android version: 1.8.0 / versionCode 16.

## 1.7.6 — winter forest and a curated ASCII gallery

- Added **Winter forest** (RU: **«Зимний лес»**) as an ASCII weather style: a quiet snowy clearing with a campfire that lights the snow as it flickers, and slow-moving snow and embers. It plays silently on the dashboard, weather page and Zen, even without a forecast.
- Refreshed the offline [ascii.rest](https://ascii.rest/) gallery to 28 handpicked scenes, including Snow Train, Saturn Rise, Lake Pichola and Jungle Falls. Removed the donut, logos and other demos from the gallery. If your selected piece was removed, Art and Zen show Night Coast.
- Android version: 1.7.6 / versionCode 14.

## 1.7.5 — clownfish reef weather scene

- Added **Clownfish reef** (RU: **«Риф и рыбка»**) as the seventh ASCII weather style for the home widget, weather page and Zen. Choose it via **◆ phosphor → weather / location → ASCII weather**.
- The clownfish from [ascii-reef](https://github.com/SysAdminDoc/ascii-reef) swims and turns in depth, approaches the glass, then retreats to the anemone. The reef has a black background and leaves the launcher theme unchanged.
- Android version: 1.7.5 / versionCode 13.

## 1.7.4 — terminal-launcher parity

- New pages via the page editor: **donut** (rotating torus), **fire** (animated hearth simulation), **life** (Conway), **pipes** (streaming pipes), and countdown / progress (today, week, month, year) / binary clock / fortune for the editor pages. Default page list is unchanged; all eight are opt-in through **pages → add page**.
- **clock fonts**: block (default, byte-identical) / round / led / ascii. Clock on the home page and the live wallpaper (and the countdown page) can be styled independently; the weather-page temperature clock keeps the default block style.
- **panel lines**: full / quiet / bare for the tool panels and the live wallpaper. `quiet` hides the right label but keeps the title; `bare` hides both.
- **lock screen stat**: a large translucent value (battery, day of year, year, or weather temperature) behind the lock clock — opt-in via **lock screen**, default off.
- Bumped Android version to 1.7.4 / versionCode 12, signed with the existing update certificate.

**Verified on real hardware (SM-S918B, Android 17 / API 37):** APK installed over 1.7.3, app launched, dashboard rendered at 1080×2316 (mean 20.7); donut, fire, life and pipes render on the Pixel_9 API-36 emulator (donut mean 17.0, >80=0.083 — visible ring; fire mean 8.0, life 8.4, pipes 5.7 — all animated; countdown and fortune render their text). No AndroidRuntime output or ANR observed.

## 1.7.3 — favorites order and layout

- Reorder apps from **Favorites → Edit → Reorder favorites**. Switch between the original list and a three-column grid directly on the Favorites page without changing the saved order or the dock.

## 1.7.2 — negative temperatures in weather

- Fixed the current temperature on the home and weather screens: below-zero readings show a leading minus sign and retain the °C or °F unit.

## 1.7.1 — restore the actual 1.6.0 forest

- Fixed the ordinary **Forest lake / Лесное озеро**: 1.7 mistakenly shipped an intermediate collage-based renderer instead of the original published 1.6.0 artwork. Restored `ForestLakeRenderer.kt` directly from tag `v1.6.0`, retaining its procedural scenery, colors, proportions and weather animation.
- Left **Forest lake true-ascii** unchanged. Both preference keys and the six-choice menu remain intact; no selection migration or data reset.
- Removed the now-unused intermediate FLA2 asset and its converter. Ordinary Forest lake needs no external image asset; true-ascii retains its existing PNG manifest and references.
- Bumped Android version to 1.7.1 / versionCode 9, signed with the existing update certificate.

**Verified against published APKs:** on the same Android 16/API 36 emulator, 20 ordinary-forest frames in the hotfix matched the downloaded 1.6.0 APK pixel-for-pixel, and 20 true-ascii frames matched the downloaded 1.7.0 APK pixel-for-pixel. Comparisons cover five conditions, two aspect ratios and two animation times; every condition still animates. Actual 1.7 → 1.7.1 installation preserved note, theme, language, page order and `forest_lake` selection. Both styles were selected and inspected on the real home surface; AndroidRuntime output was empty and no ANR occurred. [Restored original](captures/hotfix-1.7.1-original-home.png), [unchanged true-ascii](captures/hotfix-1.7.1-true-ascii-home.png).

## 1.7 — separate Forest lake styles

- Shipped an intermediate collage-based **Forest lake / Лесное озеро** under `forest_lake`. This was not the published 1.6.0 renderer; corrected in 1.7.1.
- Added the generated artwork as a separate sixth option, **Forest lake true-ascii / Лесное озеро true-ascii**, with the independent `forest_lake_true_ascii` key and `ForestLakeTrueAsciiRenderer`. Existing selections are not migrated. Both styles retain full-card weather layout and apply to home, weather and Zen.

**1.7 release upgrade:** `versionCode 8` uses the same signing certificate as the downloaded published 1.6.0 APK. Actual Android 16 installation with `install -r` preserved a multiline Russian note, amber theme, language, page order and original `forest_lake` selection. The new style was selected through the real six-choice menu afterward. The release smoke reported no AndroidRuntime errors or ANR. [Preserved note](captures/release-1.7-upgrade-notes.png), [style selector](captures/release-1.7-weather-styles.png), [true-ascii after upgrade](captures/release-1.7-true-ascii-home.png).

**Separate-style verification:** built/installed the combined APK on Android 16/API 36. The restored original FLA2 is byte-identical to its pre-cutover asset. Both styles rendered distinct, animated, clipped scenes for all five conditions at 768×432 and 480×720. Actual six-choice EN/RU menus selected both styles and retained their independent keys across process restarts; both artwork surfaces were inspected. UI checks passed on SwiftShader with no ANR since that emulator boot and empty AndroidRuntime error output. The initial host-GPU attempt hit a native `HardwareRenderer.nSetStopped` focus-event ANR; no app-code workaround was applied to the restored renderer. [Russian selector](captures/weather-styles-selector-ru.png), [English selector](captures/weather-styles-selector-en.png). Temporary smoke driver and fixtures are not bundled.

- Generated ten genuine colored ASCII-character landscapes with GPT Image 2: snow, rain, overcast, sun and night, each as a 1536×864 wide reference and a native 1254×1254 square reference. Kept references separate, without collage frames, baked falling precipitation or rain-impact rings.
- Added an independent offline directory-to-PNG packager and normalized per-scene geometry manifest for true-ascii; default packaging preserves every source RGB pixel. Original binary assets and rendering remain exclusive to the original style.
- Forest lake true-ascii selects the closest source aspect and uses uniform centered cover. Cropping fills home, full weather and Zen artwork without side fields or distorted scenery.
- Cached PNG character strokes are sampled directly, with exact-copy/area-filtered/bilinear RGB paths. Removed the secondary glyph grid, luminance normalization, measured-ink underfill and synthetic sky backdrop; launcher theme does not recolor the scene.
- Retained moving lake reflections, three-layer snowfall, rain arrivals, splash jets, expanding/fading rings and local water refraction, using new per-reference open-lake polygons and celestial anchors.
- Fixed disappearing tiny animated punctuation by rasterizing native text at its destination size instead of point-sampling a large bitmap glyph. Solar glint anchors are selected once from actual warm reflection strokes; random black gaps no longer suppress them.

**Exercised:** debug APK built/installed on disposable Android 16/API 36. All five scenes animated in 768×432, 640×640, 420×760 and 900×300 native viewports, with complete fill, outside clipping, expected format selection, cached-raster reuse and matching paper/phosphor pixels. Native-size static-cache RGB exactly matched the packaged PNG. An isolated rain-water pass changed 32,281 pixels between sampled times and painted no dry-mask pixels; isolated snowfall and solar-water glints moved. Inspected actual 720×1280 home, all five weather pages, Zen and paper/XL, plus 1080×2340 home/weather. Default packaging matched all source RGB pixels and repeated byte-identically; cell/contrast/brightness controls ran. AndroidRuntime error output was empty. [Scenes](captures/weather-gpt-ascii-scenes.png), [rain animation](captures/weather-gpt-ascii-rain.gif), [actual weather pages](captures/weather-gpt-ascii-pages.png). Temporary runner and fixtures are not packaged in the app.

### Intermediate collage variant (shipped in 1.7, removed in 1.7.1)

- Switched Forest lake to the supplied `weather-square-ref.png`: two near-square snow/rain scenes and three portrait cloud/sun/night scenes, cropped without frames/gutters and without stretching or forcing common dimensions.
- Clean FLA2 cutover stores per-panel dimensions, celestial anchors and 1,481,717 full-resolution square samples. Default `cell=1` retains 1×1 source RGB and all 256 luminance levels instead of first reducing the source to 14 glyph levels. No FLA1 shim; obsolete `--dark-threshold` removed.
- Complete contain-fit replaces the extreme panoramic cover crop. The original sky, peaks, lake and foreground remain visible; the composition is bottom-aligned against a restrained source-sky backdrop. Portrait scenes deliberately retain side fields in wide cards rather than magnifying/cropping away their contents.
- Native-density ARGB8888 rasters are capped at 2048 px per axis. One area integration handles downscaling; full 8-bit tone/RGB interpolation handles equal/upscaling. Area-averaged screen masks preserve the source ASCII texture without a second large glyph grid. Original colors remain independent of launcher theme and the frame/saver loop is unchanged.
- Rain impacts now create splash jets, three expanding/fading elliptical wavefronts and local reflection refraction. Falling streak tips reach the same impact centers; drizzle reduces the effect. Integral water-mask coverage includes complete stroke/AA/filter footprints so rings and refracted reflections cannot paint banks or rocks.
- Normal water motion, layered snow and sun glints remain; sun/moon positions and radii now come from the corresponding new source panels. No additional CRT, blur or bloom pass is applied by the weather renderer.
- Reconstructed target luminance using measured glyph ink coverage and a continuous, source-colored tonal underfill. RGB clipping alone could not restore highlights through sparse glyph masks; bright sun/moon areas no longer lose most of their luminance. The backing is generated from the same tone/RGB samples, not a source-image overlay or CRT/bloom effect. Solar shimmer follows the rim so it remains visible around the corrected bright core.
- Area-filtered the master glyph masks into padded display-sized masks before drawing the fine grid. Bilinear minification changed effective ink coverage and created moiré/brightness errors; integer cache-cell placement and measured final-mask coverage now keep the tonal reconstruction stable.

**Square/portrait revision exercised:** APK built/installed on disposable Android 16/API 36. A temporary native runner rendered 24 frames for each of the five new scenes; every scene moved while reusing its cached raster. A lake-only rain pass changed 13,920 pixels between sampled times and painted no dry-mask pixels. Bright markers at all four source corners survived compact, tall, square and wide viewports; the native 256-level ramp had maximum error 0.5. Paper/phosphor artwork pixels matched. Neutral FLA2 regeneration was byte-identical; every default 1×1 RGB sample matched its cropped reference, and cell/contrast/brightness controls ran. Actual 720×1280 home/weather/Zen and compact XL surfaces were inspected. Evidence: [scenes](captures/weather-square-scenes.png), [rain ripples](captures/weather-square-rain.gif), [composition before/after](captures/weather-square-comparison.png). Test weather and the disposable runner are not packaged.

**Large viewport:** inspected the actual 1080×2340 dashboard artwork in addition to the compact/XL surfaces. AndroidRuntime error output was empty. [Large-screen home](captures/weather-square-1080-home.png).



### Earlier panoramic checks (superseded by the square/portrait source)


**Exercised:** debug APK built and installed on disposable Android 16/API 36. A temporary native runner rendered 16 frames for all five panels, observed water changes in each, independent upper-scene rain/snow/solar motion and isolated solar-water glints, and verified that dense glyphs contain no completely blank atlas scanline between rows. Paper/phosphor rendering matched pixel-for-pixel at equal time; sentinel pixels outside normal, tall and unavailable-weather bounds stayed untouched. Inspected actual 720×1280 home/weather/Zen screenshots, selected Forest lake through the native five-choice menu, and restarted the app. AndroidRuntime output was empty. Neutral offline regeneration was byte-identical; nondefault cell/contrast/brightness/threshold controls also ran. The runner and fixture weather are not part of the application APK. Evidence: [panoramas](captures/weather-ascii-magic-conditions.png), [animation](captures/weather-ascii-magic-animation.gif).

**Quality revision exercised:** rebuilt/installed on Android 16/API 36; inspected actual 720×1280 home, weather and Zen with global CRT/ambience off. A disposable native runner rendered 16 frames of each condition, checked independent precipitation/solar motion, isolated solar-water glints, clipping, theme-independent pixels, transparent atlas gutters and raster reuse between animation frames. White/gold/blue patch probes matched target luminance within one 8-bit level after area-filtering the masks; the preceding bilinear-mask version failed this probe. Verified unchanged offline glyphs/masks and exercised nondefault converter controls. AndroidRuntime output was empty. Regenerated PNGs and a nondithered GIF; [before/after](captures/weather-ascii-magic-comparison.png). Temporary runner/build injection are not packaged.



## 1.6 — weather refinement, ASCII styles and selectable Russian

- Added a dedicated **↻** touch target to home and full-page weather headers. It fetches immediately without opening settings, bypasses HTTP caches, rotates while loading and retains the last forecast. Success shows the update time; failed refreshes keep the forecast and show the cached/error status. Disabled weather routes to configuration.
- Added persistent **weather / location → ASCII weather** selection: the existing **Landscape**, plus original **Terminal icons**, **ASCII postcard** and **Orbital dial** artwork. The choice applies to home, weather and weather-mode Zen without replacing the separate ascii.rest catalogue. Local, prebuilt glyphs adapt to WMO conditions and day/night; complete drawings fit and clip to their available area at XL text size.
- Weather loading state now follows lookup, location waiting, forecast/fallback requests, completion, cancellation, disable and repository stop; stale requests cannot clear a newer request's state.
- Added a fifth style, **Forest lake**, procedurally generated from the supplied forest/lake reference. The full-color revision replaces sparse contour trees with densely textured conifers, irregular ridges/snow gullies, layered forest silhouettes and larger foreground boulders. Separate material palettes color foliage, bark, rock, water, sky and snow; they remain natural-colored even with light launcher themes.
- The 512-column glyph painting is generated entirely in code and retained in a 1536 px-wide in-memory raster cache, rebuilt only for weather/aspect changes. No source image or packaged PNG is used. Moving water samples colored terrain reflections; night stars drift/twinkle, snow falls over frosted branches, and rain drops produce expanding, fading rings constrained to the lake. Forest lake fills the entire weather-card interior behind measurements and daily forecasts, rather than a separate horizontal strip. Adaptive row count and cover scaling remove letterbox margins on home, weather and Zen. Light foreground labels and translucent scrims keep measurements readable in dark and light launcher themes.
- Removed the hourly temperature/precipitation plot from the weather widget while retaining current conditions and the three-day forecast. Removed its unused model arrays, decoding, fallback-normalization arrays and Open-Meteo hourly query; both existing caches and new current/daily-only caches remain readable.
- Weather refresh arrows now draw without an opaque background, including while loading. Terrain and tree heights are bounded relative to scene width, preserving natural proportions on tall weather pages without returning letterbox margins.
- Added **language → English / Русский** as the first settings item. Paired resources cover all 20 page types, native menus/dialogs, dates, weather states, tools, timer notification/channel labels and live wallpaper text. The choice persists and updates existing views/repositories/wallpaper engines. All 217 artwork titles/descriptions and catalogue categories have Russian metadata; stable IDs, app labels and user-authored content are preserved.

**Exercised:** debug APK built and installed on a disposable Android 16/API 36 emulator. Real Samara weather came from wttr.in; tapping the home refresh button retained the forecast during loading, then advanced the persisted cache timestamp. Offline refresh retained the cache and displayed the error. Selected all three new styles, verified persistence after force-stop/relaunch, inspected 1080×2340 and 720×1280/XL home, full weather and Zen surfaces, and checked the complete four-choice selector. Disabled-weather refresh opened configuration. A disposable native instrumentation rendered 40 condition/day/night/no-data previews at XL; its fixtures and runner are not packaged in the app. Final launcher AndroidRuntime error log was empty.

**Forest lake exercised:** final debug APK built/installed on Android 16/API 36. Selected the fifth option through the native menu, restored it after force-stop/relaunch, inspected home/weather/Zen at 1080×2340 and compact 720×1280/XL, and checked the complete five-choice compact selector. A disposable Android instrumentation generated 32 frames each of clear day, clear night, snow and rain; isolated sky/water/snow/rain-impact regions changed at +1 second. Fog, unavailable weather, tall bounds and the paper palette were also rendered. Two actual Zen screenshots showed live scene motion; battery-saver mode kept the scene visible. Real Samara weather remained configured; no fixture preferences or runner are packaged in the APK. AndroidRuntime error output was empty.
**Full-color revision exercised:** final APK built/installed on Android 16/API 36. A disposable native runner rendered 24 frames each for snow, rain, fog, clear day and clear night; isolated snow/star/water/rain-impact regions changed at +1 second. Identical daytime pixels with phosphor and paper Ink verified palette independence, and sentinel pixels verified clipping. Inspected the actual home/weather surfaces at 1080×2340 and home/Zen at 720×1280/XL with real Samara wttr.in weather. Actual Zen frames changed over time and AndroidRuntime output was empty. Preview GIF and screenshots were regenerated; temporary runner/fixtures are not bundled.

**Full-area fix exercised:** built/installed on Android 16/API 36. Inspected the actual 720×1280/XL home card and full weather page with cached real Samara data, including the paper theme, plus normal-size home/weather and regenerated Zen evidence. A disposable native runner checked every pixel inside/outside five requested rectangles: home, tall weather, Zen, ultrawide and tall unavailable-weather viewports. All interiors were painted and all exterior sentinel pixels remained untouched. Actual water-region frames changed over time; AndroidRuntime output was empty.

**Refinement/localization exercised:** final debug APK built and installed on Android 16/API 36, 720×1280/XL. A disposable native runner captured all 20 pages in both languages, exercised live repository status changes and checked all 217 artwork translations; 562 EN/RU resource pairs have matching format arguments. Real settings touch input switched languages; English and Russian survived process restarts. Native multiline Cyrillic notes saved/cancelled correctly, and keyboard-on app pickers saved/cancelled selections without changing app identities across language switches. Actual EN/RU keyguard screenshots used the same existing wallpaper engine. Inspected full-page forest proportions, transparent loading refresh and light-theme readability. With CRT off, actual water pixels changed while a static forest control region did not. A real wttr.in refresh advanced the cache timestamp, wrote current/daily-only data and restored after process restart; the old hourly-bearing cache also rendered correctly. The five-style Russian selector fits without scrolling. Temporary drivers/fixtures are not packaged.

**1.6 release upgrade:** versionCode 7/versionName 1.6 APK uses the same signing certificate as published v1.5.0. Installed the downloaded 1.5 APK on a disposable API 36 emulator, then updated in place to 1.6 without uninstalling. Existing Cyrillic notes and a nondefault palette survived; selected Russian and Forest lake through the actual menus and inspected the resulting UI. AndroidRuntime output was empty.



## 1.5 — selectable page animations

- Added **◆ phosphor → page animation** with three effects and an explicit **off · instant** option. Stable preference keys preserve the choice across process restarts; existing installations default to **CRT beam**.
- **terminal slide** moves the live page in the swipe direction, with a phosphor edge and terminal cursor. **Matrix scan** erases/reveals it through a horizontal scan beam with short binary/symbol trails; reversing the swipe reverses the scan. Both include the actual artwork WebView.
- All effects share the retained animator, paints and input/lifecycle handling. Matrix clipping is cleared on completion/interruption; no screen-sized snapshots or frame-sized allocations are introduced. Off bypasses the animator entirely, even when system animation speed is slowed; global animation disable and battery saver also remain respected.
- README includes three actual animated previews and the compact four-mode selector. This release also includes all changes listed under **1.4**.

**Exercised:** APK 1.5 (versionCode 6) built and installed on Android 16/API 36. Recorded all three effects in both directions at 1080×2340, and exercised all four modes forward/back at 720×1280/XL. Verified default CRT, persisted terminal/Matrix/off choices after force-stop/relaunch, a complete non-scrolling compact selector, both new effects with a real embedded ascii.rest scene in both directions, and instant mode with system animation scale 10. Checked both new modes with global animations disabled and battery saver; inspected light-theme Matrix, overlapping swipe/dock-tap blocking and Matrix pause/resume through actual Android settings. Smoke-checked weather, quick-actions and dock menu routing after adding the setting. Final AndroidRuntime error log was empty.

## 1.4 — dialog sizing, CRT transitions and dock labels

- Native menu rows are now styled in the adapter before ListView measures them, rather than growing after measurement. Dialogs use the available width (up to 560 dp) and wrap content vertically; compact titles use less vertical padding. Four-item menus, including wrapped weather choices, fit without unnecessary scrolling; genuinely long menus retain scrolling and checked states.
- Page swipes collapse the complete native/WebView content into a softly glowing CRT beam, swap the page while collapsed, then expand the destination. The transition reuses its animator and paints, without screen-sized snapshots. Input is blocked for the full overlapping gesture; lifecycle, home and size changes restore the content transform. Battery saver shortens the transition, and disabled system animations skip it.
- Added **widget frames** independently of **CRT glass**. It hides widget outlines, calendar-panel borders and the outer CRT contour on launcher pages and the live wallpaper, including compact tool layouts. Headers, separators, date highlights and selection controls remain; existing wallpaper engines receive changes immediately.
- Occupied dock slots now offer **choose app**, **rename label** and **empty slot** from settings or a long press. A single-line name editor preserves custom capitalization; cancel discards edits and a blank saved name restores the standard label. Aliases persist per app component and follow duplicate-free slot swaps without renaming apps in the drawer/favorites or changing their launch target. Dock reset restores both default apps and labels.

**Exercised:** APK 1.4 (versionCode 5) built and installed on a disposable Android 16/API 36 emulator. Inspected complete four-row menus at 1080×2340 and 720×1280/XL, including long wrapped weather labels; checked real scrolling in long menus and saved/cancelled native multi-choice selections. Exercised dock naming with the keyboard visible, process restart, slot swap, unchanged drawer names, actual Google Phone launch, cancel and blank reset. Recorded normal/slowed CRT transitions, compact transitions and an actual embedded ascii.rest WebView collapsing with its page. Checked both directions, wraparound, rapid overlapping input, pause/resume, home interruption, resizing, battery saver and disabled system animations. Inspected frame toggles on main/agenda/today/compact todo, light and dark palettes, live-wallpaper preview and the actual keyguard with an already-created engine. Final AndroidRuntime error log was empty. No test fixture or instrumentation is packaged.

## 1.3 — clock, favorites, wallpaper weather and CRT

- Main and live-wallpaper clocks now use a real colon with a 500 ms blink phase, keeping digit positions stable while it is hidden. A complete offset shadow is drawn before the foreground glyphs, including in dark palettes; print palettes retain an ink-colored shadow. The wallpaper still updates twice a second with its clock visible in battery saver, so the colon cannot freeze on one phase.
- Added an independent, persistent **favorites** page. Open it from settings or add the `favorites` page type to the saved page sequence; edit multiple selections, tap to launch, or long-press an app to add/remove it. Favorites reuse the icon-bearing, searchable, inertially scrolling app list and do not alter dock selections.
- Native menu titles now have a bold accent band and rule; item rows have padding, dividers and distinct selected/pressed states.
- Replaced package-name app choices with searchable, label-only rows and cached application icons. Single selection serves dock slots; multiple selection keeps choices across filtering until **save**, while **cancel** discards edits. An explicit empty-slot action remains available even with no search results.
- App-picker content is bounded by the actual keyboard-visible viewport. Compact search temporarily hides the decorative heading/count and reduces spacing, preserving a result row and the action buttons; the full heading returns when space is available. Buttons follow the launcher palette in light as well as dark themes.
- Fixed wallpaper weather remaining unconfigured after a forecast was already available on the home screen. Each repository restores the shared cache on start and consumes coalesced cache/enable changes while active; stopping removes the listener. Disabled weather clears all consumers, and an outdated city request cannot overwrite the current selection. Wallpaper empty states now show the actual weather status.
- Centered weekday labels, dates and today's highlight within equal-width month columns. Symmetric padding and the actual four/five/six-week count keep the grid centered and within its panel, including XL layouts.
- Strengthened CRT glass on the launcher and live wallpaper: a retained phosphor/raster texture, soft vignette, rounded tube edge and low-contrast moving refresh band. Shaders are cached across frames; no frame-sized bitmap or offscreen-copy pass is introduced. The existing CRT toggle and paper-theme treatment remain.

**Exercised:** APK 1.3 (versionCode 4) built and installed on a disposable Android 16/API 36 emulator. Captured both real main-clock colon phases, inspected dark/paper shadows and 12/24-hour layouts, and captured both live-wallpaper phases with Android battery saver enabled. Checked favorites selection across case-insensitive and no-result searches, cancel without saving, long-press add/remove, actual Google Clock launch, a saved favorites page and selections after force-stop/relaunch, and independent dock selection/swap/empty-slot actions. Reproduced keyboard clipping at 720×1280/XL before the viewport fix; afterward, inspected complete search/result/action layouts in paper and phosphor themes, exercised saving with the keyboard open and restored heading after dismissal. Also inspected 1080×2340. No AndroidRuntime errors were logged during the final smoke. Physical devices and earlier Android versions were not exercised.

**Additional smoke:** obtained real wttr.in weather for Samara, then observed matching **14 °C** on home and the actual Android keyguard. A wallpaper engine created before city configuration acquired the forecast without replacement; the final APK also rendered cached weather with airplane mode enabled. A disposable native instrumentation runner exercised active cache changes, constructed-before-configuration startup, stopped-listener isolation, resume with a new city/temperature, disable and reenable against two real repository instances. Fixtures were explicitly labelled, original live-weather preferences were restored durably, and the runner was removed. Inspected centered month layouts for August 2026 (six weeks), October 2026 (five) and February 2027 (four), including 720×1280/XL and paper. Inspected stronger CRT on home and live wallpaper and the disabled surface; final AndroidRuntime log was empty. Device-time overrides and test APK were removed.

## 1.2 — calendar, app drawer and Samara weather

- Replaced home notifications with the nearest valid calendar events. Home, the existing **agenda** page and **today** share one responsive widget; no duplicate calendar page type was added. **all ›** and the settings entry open agenda even when it is absent from the saved page list. Inbox notifications remain available.
- Calendar rows include ongoing, future and all-day events; exclude finished/cancelled/hidden entries; update at event boundaries; and open real Calendar event URIs with occurrence times. All-day UTC dates expire at local midnight. Permission/empty states and touch targets remain bounded in compact/XL layouts.
- Added native `OverScroller`/`VelocityTracker` inertia to both app-list entry points, converted between physical and Canvas coordinates. A new touch stops motion without launching an app; search, page/lifecycle/size changes and cancelled gestures stop stale motion. Visible rows use cached, text-sized application bitmaps loaded off the UI thread.
- Added **dock apps** settings with five ordered persistent positions, direct long-press editing, explicit empty positions, duplicate-free swaps and reset. Migrates old pinned selections once; an uninstalled app leaves its position empty rather than silently filling it.
- Fixed Cyrillic city lookup: the English Open-Meteo index did not find `Самара`. Supports country-qualified input such as `Самара, РФ`, `Самара, RU` and `Samara, RU`, retaining the selected city's time zone.
- If the Open-Meteo forecast endpoint fails to connect, fetches real wttr.in data for the resolved coordinates. Normalizes it into the existing cache format, retains original three-hour samples for the next 24 hours, identifies the provider in the UI and updates privacy disclosures. No forecast values are invented or interpolated.

**Exercised:** APK 1.2 built/installed on a disposable Android 16/API 36 emulator. Cyrillic `Самара, РФ` entered through the native city dialog produced live wttr.in weather for approximately 53.20767, 50.13553, `Europe/Samara`, with eight native forecast samples. CalendarProvider fixtures covered ongoing/future/all-day/finished/cancelled/hidden events and optional permission. Actual Google Calendar event activities received event intents. Native touch injection measured scroll offsets **474.5 → 728.0 → 1041.5** after release, then at 90/270 ms; tap-to-stop caused no app launch, search reset offset to zero, and the apps page also coasted. Checked icon rendering, dock selection/swaps, empty-slot persistence after force-stop, legacy migration, and a pinned application's uninstall leaving an empty slot. Inspected 1080×2340 and compact 720×1280 XL home/agenda. Calendar fixtures are emulator-only; no fixture APK/code is packaged. Physical devices and Russian mobile networks were not exercised.

## 1.1 — offline ascii.rest artwork

- Bundled all **217 pieces actually published in `ascii.rest` 0.4.0** under its MIT license. The live website's newer catalogue can differ from this pinned npm release.
- New **art** page and optional artwork instead of the weather landscape on **Zen**. Browse by category or search by name/description; selection, original-color/launcher-ink mode, pause state and Zen mode are saved locally.
- Uses the actual upstream renderer and glyph atlas in a strictly local, touch-through WebView scene slot. Launcher layout and controls remain Kotlin/Canvas. No website, CDN, remote scripts, account or additional permission is required. External navigation, network loads, file/content access and JavaScript interfaces are disabled.
- Whole-piece aspect ratio is retained, including square-cell colored scenes. Letterboxing matches the launcher background. Animations pause off-page/in the background and are capped at 12 FPS, or 4 FPS in Android battery saver, without restarting their play time on color/pause/FPS changes.
- Handles the system `uiMode` change without recreating this independently themed launcher: battery-saver dark-mode changes no longer reset artwork. Page edits also leave the temporary art preview correctly.
- Explicit renderer error/retry surface, recoverable WebView-renderer crashes, and the upstream attribution/license in the app.

**Use:** ◆ phosphor → **ASCII art** → **browse catalogue** / **open art page**. Toggle **Zen scene** to use the selection on Zen, or edit/add a page with type **art**. The art page has direct choose, pause/play and color controls. Android live wallpaper is unchanged by this option.

**Rebuild artwork assets:** Node 22.18+ is required only to regenerate the bundled assets, not to build/install the already complete Android project. Dependencies and renderer are pinned in `package-lock.json`.

```text
npm ci --ignore-scripts
npm run build:ascii
gradlew.bat :app:assembleDebug
```

`scripts/build-ascii.ts` generates the catalogue, bundled player, local HTML and original MIT license in `app/src/main/assets/ascii/`. Runtime never retrieves additional art. The upstream source is https://github.com/bas3line/ascii.

**Exercised:** APK 1.1 built and installed over the existing app on Android 16/API 36. All 217 pieces rendered their initial frame in both original-color and monochrome modes through the actual Android WebView player (434 configurations, no rendering errors). Inspected animated night coast, donut and Tux; canvas contents remained identical on pause and changed after play. Native selection, category/name search, swipe-through navigation, off-page frame suspension, saved selection after a force-stop/relaunch with airplane mode and Wi-Fi/data disabled, Zen, paper theme, and 720×1280 XL controls were checked. Measured approximately 12 FPS normally and 4 FPS in battery saver with the same renderer instance after the `uiMode` fix. An injected renderer crash displayed Retry, and retry restored artwork without changing the launcher PID. Main-process AndroidRuntime error output was empty after recovery. Screenshots are in `captures/ascii-*.png` (untracked).

## 1.0

Native Kotlin / Android Canvas launcher inspired by the public screens and feature descriptions at https://phosphor.zanoski.com/. Not the original paid application; no original APK, application code, fonts or packaged artwork is included. Pixel-for-pixel equivalence to the closed-source application is not claimed.

- Character-grid dashboard, block clock, seconds rail, CRT glow/scanlines, print-style clock shadows, animated ambience and touch ripple.
- Eighteen selectable page types, up to ten pages with add/remove/reorder; fourteen palettes; four text sizes, 12/24-hour time and temperature/wind units.
- Installed-app drawer with typo-tolerant search, app launch, web search, pins, app information and uninstall actions.
- Actual battery/memory/storage/uptime and network rates; quick actions use official Android panels for protected switches.
- Optional notification listener with open/dismiss and MediaSession transport controls; optional calendar agenda and busy-day markers.
- Open-Meteo city lookup / coarse-location forecast, local cache, animated weather landscape, hourly temperatures and precipitation, three-day forecast. Unavailable data is explicitly identified.
- Todo, persistent notes, BigDecimal calculator, configurable world clocks, sun/moon page, battery history, storage breakdown and device fetch.
- Persisted Pomodoro alarms, background phase changes, optional notifications/vibration, exact-alarm permission handling and boot restoration.
- Matching live wallpaper, optional clock/weather/battery/event/notification-count lines, separate palette and system-controlled lock-screen installation. Android's actual lock screen and notification overlays remain system-owned.

### Build and install

JDK 17 and Android SDK platform 35 are required. Set `JAVA_HOME` and `ANDROID_HOME`, or configure `sdk.dir` in an untracked `local.properties`.

```text
gradlew.bat :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The app declares Android 8.0/API 26 minimum and targets API 35. Open **◆ phosphor → set default launcher** to assign HOME. Optional access is under **settings → optional permissions**; configure weather separately. Long-press a blank region to edit pages, swipe sideways between pages, swipe up for apps, swipe down for the system shade. Hold an app for pin/info/uninstall.

For the reference-like lock-screen composition, select a small/compact **system** clock in Android's Wallpaper & style / Lock screen settings. The installation flow explains this: a large double-line Android clock can overlap live-wallpaper content, and third-party wallpaper cannot reposition it.

No account, ads or analytics. Local content stays on the phone. Configuring weather sends a city name to `geocoding-api.open-meteo.com` or coarse coordinates to `api.open-meteo.com`. Storage inaccessible to the app is labelled as such; media meters are visual animation, not audio-spectrum measurements. Lunar phase and golden-hour times are estimates. Exact timer delivery in doze requires Android's precise-alarm permission.

### Exercised verification

Debug APK built and installed on an isolated Android 16/API 36 emulator. Actual surfaces were inspected at 1080×2340 and 720×1280; evidence remains in `captures/` (untracked).

- HOME-role request and HOME-button routing; matching live-wallpaper preview, lock-screen binding and actual system lock screen.
- App search including `chorme` → Chrome, actual Chrome launch, long-press pinning, page add/remove/reorder, compact scrollable settings, print theme and XL layout.
- Saved todo completion and notes; calculator `0.1+0.2 = 0.3`, unary/bracket precedence `-(2+3)*4 = -20`, and visible division-by-zero feedback.
- One-minute Pomodoro switched to a five-minute break with the screen off and posted its phase notification.
- Disposable external Android fixture posted notifications, inserted a calendar event and supplied a MediaSession. Launcher showed the event, dismissed a notification, opened its real PendingIntent, and its pause control reached the fixture's MediaSession callback.
- Opening notifications exposed an Android 14+ PendingIntent sender opt-in requirement; fixed and verified. HOME-role requests use an activity-for-result flow. Reordering now retains the moved page as the selected page.
- Real geocoding responded; the forecast host timed out from both Android and the host environment. Live forecast acquisition therefore remains unverified. Weather/solar rendering and cached forecast parsing were separately exercised with explicitly labelled **TEST FIXTURE** data in the disposable emulator, then original preferences were restored. No fixture data or test application is packaged in the deliverable.

Physical devices, OEM-specific restrictions and pre-API-36 runtime behavior were not exercised.
