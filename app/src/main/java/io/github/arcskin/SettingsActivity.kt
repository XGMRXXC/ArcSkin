package io.github.arcskin

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowInsetsControllerCompat
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassNavigationRail
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.rememberGlassNavigationRailState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Import
import top.yukonga.miuix.kmp.icon.symbol.Layers
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.Save
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.icon.symbol.Share
import top.yukonga.miuix.kmp.icon.symbol.Theme
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

class SettingsActivity : ComponentActivity() {

    private lateinit var sp: SharedPreferences

    private class NavEventOwner : NavigationEventDispatcherOwner {
        override val navigationEventDispatcher = NavigationEventDispatcher()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        sp = getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        SharedConfig.writeAndBroadcast(this, sp)

        val navOwner = NavEventOwner()
        setContent {
            CompositionLocalProvider(
                LocalNavigationEventDispatcherOwner provides navOwner
            ) {
                ArcSkinTheme {
                    ApplySystemBarAppearance()
                    ArcSkinGlassStudioScreen()
                }
            }
        }
    }

    @Composable
    private fun ApplySystemBarAppearance() {
        val view = LocalView.current
        val dark = isSystemInDarkTheme()
        SideEffect {
            val activity = view.context as? ComponentActivity ?: return@SideEffect
            activity.enableEdgeToEdge(
                statusBarStyle = if (dark) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                },
                navigationBarStyle = if (dark) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                },
            )
            val ctrl = WindowInsetsControllerCompat(activity.window, view)
            ctrl.isAppearanceLightStatusBars = !dark
            ctrl.isAppearanceLightNavigationBars = !dark
        }
    }

    private fun saveAndSync(
        enabled: Boolean,
        activeThemeId: String,
        notesSrc: String,
        trackSrc: String,
        effectsSrc: String,
        bgSrc: String,
        dynamicBg: Boolean,
        debug: Boolean,
    ): SharedConfig.SyncReport {
        sp.edit()
            .putBoolean(Prefs.KEY_ENABLED, enabled)
            .putString(Prefs.KEY_THEME_ID, activeThemeId)
            .putString(Prefs.KEY_NOTES_SRC, notesSrc)
            .putString(Prefs.KEY_TRACK_SRC, trackSrc)
            .putString(Prefs.KEY_EFFECTS_SRC, effectsSrc)
            .putString(Prefs.KEY_BG_SRC, bgSrc)
            .putBoolean(Prefs.KEY_DYNAMIC_BG, dynamicBg)
            .putBoolean(Prefs.KEY_DEBUG, debug)
            .apply()
        return SharedConfig.writeAndBroadcast(this, sp)
    }

    @Composable
    private fun ArcSkinGlassStudioScreen() {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        val snackbarHostState = remember { SnackbarHostState() }
        val scrollBehavior = MiuixScrollBehavior()
        val isDark = isSystemInDarkTheme()
        val screenWidthDp = LocalConfiguration.current.screenWidthDp
        val isPad = screenWidthDp >= 600
        val railState = rememberGlassNavigationRailState(initialExpanded = true)
        val railExpandedWidth = 216.dp
        val railExpandedSpace = railExpandedWidth + 24.dp
        val railContentStartPad = if (isPad) railExpandedSpace * railState.progress else 0.dp
        val surfaceColor = MiuixTheme.colorScheme.surface
        val backdrop = rememberLayerBackdrop(backgroundColor = surfaceColor)

        val pagerState = rememberPagerState(initialPage = 0, pageCount = { 3 })
        val selectedTab = pagerState.currentPage

        fun selectTab(index: Int) {
            scope.launch {
                pagerState.animateScrollToPage(index)
            }
        }

        var themes by remember { mutableStateOf(ThemeManager.loadAllThemes(ctx)) }

        var enabled by remember { mutableStateOf(Prefs.getBool(sp, Prefs.KEY_ENABLED, Prefs.DEFAULT_ENABLED)) }
        var activeThemeId by remember { mutableStateOf(Prefs.getStr(sp, Prefs.KEY_THEME_ID, Prefs.DEFAULT_THEME_ID)) }
        var notesSrc by remember { mutableStateOf(Prefs.getStr(sp, Prefs.KEY_NOTES_SRC, Prefs.DEFAULT_NOTES_SRC)) }
        var trackSrc by remember { mutableStateOf(Prefs.getStr(sp, Prefs.KEY_TRACK_SRC, Prefs.DEFAULT_TRACK_SRC)) }
        var effectsSrc by remember { mutableStateOf(Prefs.getStr(sp, Prefs.KEY_EFFECTS_SRC, Prefs.DEFAULT_EFFECTS_SRC)) }
        var bgSrc by remember { mutableStateOf(Prefs.getStr(sp, Prefs.KEY_BG_SRC, Prefs.DEFAULT_BG_SRC)) }
        var dynamicBg by remember { mutableStateOf(Prefs.getBool(sp, Prefs.KEY_DYNAMIC_BG, Prefs.DEFAULT_DYNAMIC_BG)) }
        var debug by remember { mutableStateOf(Prefs.getBool(sp, Prefs.KEY_DEBUG, Prefs.DEFAULT_DEBUG)) }
        var syncHint by remember { mutableStateOf("游戏内「设置 → 视觉 → ArcSkin 主题」可直接切换全部主题") }

        var showSaveDialog by remember { mutableStateOf(false) }
        val saveNameState = rememberTextFieldState("我的混搭")
        val saveDescState = rememberTextFieldState("")
        var deleteTarget by remember { mutableStateOf<SkinTheme?>(null) }
        var pendingExportTheme by remember { mutableStateOf<SkinTheme?>(null) }

        fun notify(msg: String) {
            scope.launch {
                snackbarHostState.showSnackbar(msg)
            }
        }

        fun applyConfig(
            en: Boolean = enabled,
            ns: String = notesSrc,
            ts: String = trackSrc,
            es: String = effectsSrc,
            bs: String = bgSrc,
            dyn: Boolean = dynamicBg,
            dbg: Boolean = debug,
            explicitThemeId: String? = null,
            toastMsg: String? = null,
        ) {
            val matched = explicitThemeId
                ?: ThemeManager.findMatchingTheme(themes, ns, ts, es, bs, dyn)?.id
                ?: "custom_mix"
            enabled = en
            notesSrc = ns
            trackSrc = ts
            effectsSrc = es
            bgSrc = bs
            dynamicBg = dyn
            debug = dbg
            activeThemeId = matched

            scope.launch {
                val report = withContext(Dispatchers.IO) {
                    saveAndSync(en, matched, ns, ts, es, bs, dyn, dbg)
                }
                syncHint = when {
                    report.rootPushed -> "已同步主题库到游戏（Root 直写 + 免Root Provider 双通道就绪）"
                    report.providerReady -> "免Root 同步已就绪（通过 ContentProvider + 广播自动同步至游戏，支持 LSPatch / LSPosed）"
                    else -> "已保存本地配置，进入游戏后将自动拉取最新主题"
                }
                if (toastMsg != null) notify(toastMsg)
            }
        }

        fun applyTheme(theme: SkinTheme) {
            applyConfig(
                en = true,
                ns = theme.notesSrc,
                ts = theme.trackSrc,
                es = theme.effectsSrc,
                bs = theme.bgSrc,
                dyn = theme.dynamicBg,
                explicitThemeId = theme.id,
                toastMsg = "已切换主题「${theme.name}」",
            )
        }

        val importLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    ThemeManager.importThemeFromUri(ctx, uri)
                }
                res.onSuccess { imported ->
                    themes = ThemeManager.loadAllThemes(ctx)
                    applyTheme(imported)
                }.onFailure { err ->
                    notify("导入失败：${err.message ?: "无效主题包"}")
                }
            }
        }

        val exportLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("application/zip")
        ) { uri ->
            val target = pendingExportTheme
            pendingExportTheme = null
            if (uri == null || target == null) return@rememberLauncherForActivityResult
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    ThemeManager.exportThemeToUri(ctx, target, uri)
                }
                res.onSuccess { nFiles ->
                    notify("已导出主题「${target.name}」（含 $nFiles 个自定义资源文件）")
                }.onFailure { err ->
                    notify("导出失败：${err.message ?: "写入失败"}")
                }
            }
        }

        val matchedTheme = remember(themes, notesSrc, trackSrc, effectsSrc, bgSrc, dynamicBg) {
            ThemeManager.findMatchingTheme(themes, notesSrc, trackSrc, effectsSrc, bgSrc, dynamicBg)
        }

        val navItems = remember {
            listOf(
                GlassNavigationItem(icon = MiuixIcons.Symbol.Theme.toImageVector(), label = "主题"),
                GlassNavigationItem(icon = MiuixIcons.Symbol.Layers.toImageVector(), label = "混搭"),
                GlassNavigationItem(icon = MiuixIcons.Symbol.Settings.toImageVector(), label = "设置"),
            )
        }

        val topTitle = when (selectedTab) {
            0 -> "ArcSkin"
            1 -> "自由混搭"
            else -> "设置"
        }

        val openSaveDialog = {
            saveNameState.setTextAndPlaceCursorAtEnd(
                if (matchedTheme == null) "我的混搭" else "${matchedTheme.name} 副本"
            )
            saveDescState.setTextAndPlaceCursorAtEnd("")
            showSaveDialog = true
        }

        val showTopAppBar = !isPad || railState.expanded

        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                if (showTopAppBar) {
                    GlassTopAppBar(
                        title = topTitle,
                        modifier = Modifier.padding(start = railContentStartPad),
                        backdrop = backdrop,
                        scrollBehavior = scrollBehavior,
                        actions = {
                            GlassIconButton(
                                onClick = {
                                    importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                                },
                                backdrop = backdrop,
                                modifier = Modifier.padding(end = 6.dp),
                            ) {
                                Symbol(
                                    symbol = MiuixIcons.Symbol.Import,
                                    contentDescription = "导入主题",
                                    tint = MiuixTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            GlassIconButton(
                                onClick = openSaveDialog,
                                backdrop = backdrop,
                                modifier = Modifier.padding(end = 12.dp),
                            ) {
                                Symbol(
                                    symbol = MiuixIcons.Symbol.Save,
                                    contentDescription = "保存主题",
                                    tint = MiuixTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        },
                    )
                }
            },
            bottomBar = {
                if (!isPad) {
                    GlassNavigationBar(
                        items = navItems,
                        selectedIndex = selectedTab,
                        onSelect = ::selectTab,
                        backdrop = backdrop,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        defaultWindowInsetsPadding = true,
                    )
                }
            },
            snackbarHost = {
                Box(modifier = Modifier.padding(start = railContentStartPad)) {
                    SnackbarHost(snackbarHostState)
                }
            },
        ) { innerPadding ->
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MiuixTheme.colorScheme.surface)
                        .layerBackdrop(backdrop),
                ) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = railContentStartPad),
                        beyondViewportPageCount = 1,
                    ) { page ->
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(if (showTopAppBar) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier.statusBarsPadding())
                                .verticalScroll(rememberScrollState())
                                .padding(
                                    top = if (showTopAppBar) innerPadding.calculateTopPadding() else 64.dp,
                                    bottom = innerPadding.calculateBottomPadding() + 28.dp,
                                    start = if (isPad) 22.dp else 16.dp,
                                    end = if (isPad) 24.dp else 16.dp,
                                ),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            val isTwoColumn = maxWidth >= 680.dp
                            val contentModifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = if (isTwoColumn) 1180.dp else 720.dp)

                            Box(modifier = contentModifier) {
                                when (page) {
                                    0 -> ThemesTabContent(
                                        isTwoColumn = isTwoColumn,
                                        enabled = enabled,
                                        themes = themes,
                                        matchedTheme = matchedTheme,
                                        notesSrc = notesSrc,
                                        trackSrc = trackSrc,
                                        effectsSrc = effectsSrc,
                                        bgSrc = bgSrc,
                                        dynamicBg = dynamicBg,
                                        onToggleEnabled = { applyConfig(en = it) },
                                        onApplyTheme = ::applyTheme,
                                        onImportClick = {
                                            importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                                        },
                                        onSaveClick = openSaveDialog,
                                        onExportTheme = { t ->
                                            pendingExportTheme = t
                                            val safe = t.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifEmpty { "theme" }
                                            exportLauncher.launch("$safe.arcskin.zip")
                                        },
                                        onRequestDelete = { deleteTarget = it },
                                    )

                                    1 -> MixTabContent(
                                        isTwoColumn = isTwoColumn,
                                        enabled = enabled,
                                        backdrop = backdrop,
                                        themes = themes,
                                        matchedTheme = matchedTheme,
                                        notesSrc = notesSrc,
                                        trackSrc = trackSrc,
                                        effectsSrc = effectsSrc,
                                        bgSrc = bgSrc,
                                        dynamicBg = dynamicBg,
                                        onChangeNotes = { applyConfig(ns = it, toastMsg = "音符已切换") },
                                        onChangeTrack = { applyConfig(ts = it, toastMsg = "轨道已切换") },
                                        onChangeEffects = { applyConfig(es = it, toastMsg = "打击特效已切换") },
                                        onChangeBg = { newBg ->
                                            val newDyn = if (newBg == Prefs.SRC_MINIMAL) dynamicBg else false
                                            applyConfig(bs = newBg, dyn = newDyn, toastMsg = "背景已切换")
                                        },
                                        onChangeDynamicBg = { applyConfig(dyn = it) },
                                        onSaveMixClick = openSaveDialog,
                                        onQuickPreset = ::applyTheme,
                                    )

                                    else -> SettingsTabContent(
                                        isTwoColumn = isTwoColumn,
                                        debug = debug,
                                        syncHint = syncHint,
                                        onToggleDebug = { applyConfig(dbg = it) },
                                        onForceSync = {
                                            applyConfig(toastMsg = "已同步主题库并触发热换肤")
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                // --- KernelSU-style Pad Left Collapsible Liquid Glass Navigation Rail ---
                // Placed inside Scaffold above layerBackdrop so dialogs in Scaffold's popupHost
                // properly dim and overlay both the rail and main content.
                if (isPad) {
                    GlassNavigationRail(
                        items = navItems,
                        selectedIndex = selectedTab,
                        onSelect = ::selectTab,
                        backdrop = backdrop,
                        state = railState,
                        showToggle = true,
                        expandedWidth = railExpandedWidth,
                        defaultWindowInsetsPadding = true,
                        modifier = Modifier.align(Alignment.TopStart),
                    )
                }
            }

            // --- Miuix-Glass Dialog: Save current mix as Theme (hosted by Scaffold) ---
            GlassDialog(
                onDismissRequest = { showSaveDialog = false },
                show = showSaveDialog,
                backdrop = backdrop,
                title = "保存为主题",
                summary = "保存后会自动同步到游戏「设置 → 视觉 → ArcSkin 主题」菜单中，可随时在游戏内直接切换",
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlassTextField(
                        state = saveNameState,
                        label = "主题名称",
                        lineLimits = TextFieldLineLimits.SingleLine,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    GlassTextField(
                        state = saveDescState,
                        label = "备注说明（可选）",
                        lineLimits = TextFieldLineLimits.SingleLine,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        GlassDialogButton(
                            onClick = { showSaveDialog = false },
                            role = GlassDialogButtonRole.Normal,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("取消")
                        }
                        GlassDialogButton(
                            onClick = {
                                val saved = ThemeManager.saveCurrentAsTheme(
                                    ctx = ctx,
                                    name = saveNameState.text.toString(),
                                    description = saveDescState.text.toString(),
                                    notesSrc = notesSrc,
                                    trackSrc = trackSrc,
                                    effectsSrc = effectsSrc,
                                    bgSrc = bgSrc,
                                    dynamicBg = dynamicBg,
                                )
                                themes = ThemeManager.loadAllThemes(ctx)
                                showSaveDialog = false
                                applyTheme(saved)
                            },
                            role = GlassDialogButtonRole.Primary,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("保存")
                        }
                    }
                }
            }

            // --- Miuix-Glass Dialog: Confirm delete user theme ---
            val toDelete = deleteTarget
            GlassDialog(
                onDismissRequest = { deleteTarget = null },
                show = toDelete != null,
                backdrop = backdrop,
                title = "删除主题",
                summary = if (toDelete != null) "确定要删除「${toDelete.name}」及其本地导入资源吗？此操作不可撤销。" else null,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlassDialogButton(
                        onClick = { deleteTarget = null },
                        role = GlassDialogButtonRole.Normal,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("取消")
                    }
                    GlassDialogButton(
                        onClick = {
                            if (toDelete != null) {
                                val customTag = Prefs.SRC_CUSTOM_PREFIX + toDelete.id
                                ThemeManager.deleteTheme(ctx, toDelete.id)
                                themes = ThemeManager.loadAllThemes(ctx)
                                val fallbackNotes = if (notesSrc == customTag) Prefs.SRC_MINIMAL else notesSrc
                                val fallbackTrack = if (trackSrc == customTag) Prefs.SRC_MINIMAL else trackSrc
                                val fallbackEff = if (effectsSrc == customTag) Prefs.SRC_MINIMAL else effectsSrc
                                val fallbackBg = if (bgSrc == customTag) Prefs.SRC_MINIMAL else bgSrc
                                deleteTarget = null
                                applyConfig(
                                    ns = fallbackNotes,
                                    ts = fallbackTrack,
                                    es = fallbackEff,
                                    bs = fallbackBg,
                                    toastMsg = "已删除主题「${toDelete.name}」",
                                )
                            }
                        },
                        role = GlassDialogButtonRole.Destructive,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("删除")
                    }
                }
            }
        }
    }

    @Composable
    private fun ThemesTabContent(
        isTwoColumn: Boolean,
        enabled: Boolean,
        themes: List<SkinTheme>,
        matchedTheme: SkinTheme?,
        notesSrc: String,
        trackSrc: String,
        effectsSrc: String,
        bgSrc: String,
        dynamicBg: Boolean,
        onToggleEnabled: (Boolean) -> Unit,
        onApplyTheme: (SkinTheme) -> Unit,
        onImportClick: () -> Unit,
        onSaveClick: () -> Unit,
        onExportTheme: (SkinTheme) -> Unit,
        onRequestDelete: (SkinTheme) -> Unit,
    ) {
        val builtins = remember(themes) { themes.filter { it.builtIn } }
        val userThemes = remember(themes) { themes.filter { !it.builtIn } }

        val overviewColumn: @Composable () -> Unit = {
            Column {
                SmallTitle(text = "当前状态")
                ActiveThemeHeroCard(
                    enabled = enabled,
                    title = matchedTheme?.name ?: "自由混搭",
                    subtitle = ThemeManager.buildAutoSummary(notesSrc, trackSrc, effectsSrc, bgSrc, dynamicBg, themes),
                    themeKind = matchedTheme?.id ?: "custom_mix",
                )

                Spacer(Modifier.height(12.dp))

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    SwitchPreference(
                        checked = enabled,
                        onCheckedChange = onToggleEnabled,
                        title = "启用皮肤替换",
                        summary = if (enabled) "正在生效 · 亦可直接在游戏「设置 → 视觉 → ArcSkin 主题」切换" else "已切回游戏原版外观（随时可在游戏内直接切换主题）",
                    )
                }

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GlassDialogButton(
                        onClick = onImportClick,
                        role = GlassDialogButtonRole.Normal,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("导入主题包")
                    }
                    GlassDialogButton(
                        onClick = onSaveClick,
                        role = GlassDialogButtonRole.Primary,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("保存当前主题")
                    }
                }
            }
        }

        val libraryColumn: @Composable () -> Unit = {
            Column {
                SmallTitle(text = "内置主题")
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    builtins.forEach { t ->
                        ThemeRowItem(
                            theme = t,
                            isSelected = enabled && matchedTheme?.id == t.id,
                            onClick = { onApplyTheme(t) },
                            onExport = { onExportTheme(t) },
                            onDelete = null,
                        )
                    }
                }

                SmallTitle(text = "我的主题与导入包")
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    if (userThemes.isEmpty()) {
                        BasicComponent(
                            title = "暂无自定义或导入主题",
                            summary = "在「混搭」页保存组合或导入 .arcskin / .zip 主题包后，将自动同步到游戏内视觉设置菜单",
                        )
                    } else {
                        userThemes.forEach { t ->
                            ThemeRowItem(
                                theme = t,
                                isSelected = enabled && matchedTheme?.id == t.id,
                                onClick = { onApplyTheme(t) },
                                onExport = { onExportTheme(t) },
                                onDelete = { onRequestDelete(t) },
                            )
                        }
                    }
                }
            }
        }

        Column {
            Spacer(Modifier.height(4.dp))
            if (isTwoColumn) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(modifier = Modifier.weight(1f)) { overviewColumn() }
                    Box(modifier = Modifier.weight(1f)) { libraryColumn() }
                }
            } else {
                overviewColumn()
                libraryColumn()
            }
        }
    }

    @Composable
    private fun MixTabContent(
        isTwoColumn: Boolean,
        enabled: Boolean,
        backdrop: Backdrop,
        themes: List<SkinTheme>,
        matchedTheme: SkinTheme?,
        notesSrc: String,
        trackSrc: String,
        effectsSrc: String,
        bgSrc: String,
        dynamicBg: Boolean,
        onChangeNotes: (String) -> Unit,
        onChangeTrack: (String) -> Unit,
        onChangeEffects: (String) -> Unit,
        onChangeBg: (String) -> Unit,
        onChangeDynamicBg: (Boolean) -> Unit,
        onSaveMixClick: () -> Unit,
        onQuickPreset: (SkinTheme) -> Unit,
    ) {
        val notesOpts = remember(themes) { ThemeManager.slotOptions(SkinSlot.NOTES, themes) }
        val trackOpts = remember(themes) { ThemeManager.slotOptions(SkinSlot.TRACK, themes) }
        val effectsOpts = remember(themes) { ThemeManager.slotOptions(SkinSlot.EFFECTS, themes) }
        val bgOpts = remember(themes) { ThemeManager.slotOptions(SkinSlot.BG, themes) }

        val slotsColumn: @Composable () -> Unit = {
            Column {
                SmallTitle(text = "独立槽位混搭（液态玻璃选择器）")
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    GlassDropdownPreference(
                        onSelectedIndexChange = { idx ->
                            notesOpts.getOrNull(idx)?.let { onChangeNotes(it.sourceId) }
                        },
                        items = notesOpts.map { it.label },
                        selectedIndex = notesOpts.indexOfFirst { it.sourceId == notesSrc }.coerceAtLeast(0),
                        title = "音符外观",
                        summary = "地面 Tap、长条 Hold、天键 Arctap 与 SFX 音符",
                        backdrop = backdrop,
                        enabled = enabled,
                    )
                    GlassDropdownPreference(
                        onSelectedIndexChange = { idx ->
                            trackOpts.getOrNull(idx)?.let { onChangeTrack(it.sourceId) }
                        },
                        items = trackOpts.map { it.label },
                        selectedIndex = trackOpts.indexOfFirst { it.sourceId == trackSrc }.coerceAtLeast(0),
                        title = "轨道与判定线",
                        summary = "主轨道、扩展轨道、判定线、按压光柱、Sky Input 横线与光晕",
                        backdrop = backdrop,
                        enabled = enabled,
                    )
                    GlassDropdownPreference(
                        onSelectedIndexChange = { idx ->
                            effectsOpts.getOrNull(idx)?.let { onChangeEffects(it.sourceId) }
                        },
                        items = effectsOpts.map { it.label },
                        selectedIndex = effectsOpts.indexOfFirst { it.sourceId == effectsSrc }.coerceAtLeast(0),
                        title = "蛇与打击特效",
                        summary = "紧凑高亮扩散光环、长按蛇粒子、Arc 蛇体与 PURE / FAR / LOST",
                        backdrop = backdrop,
                        enabled = enabled,
                    )
                    GlassDropdownPreference(
                        onSelectedIndexChange = { idx ->
                            bgOpts.getOrNull(idx)?.let { onChangeBg(it.sourceId) }
                        },
                        items = bgOpts.map { it.label },
                        selectedIndex = bgOpts.indexOfFirst { it.sourceId == bgSrc }.coerceAtLeast(0),
                        title = "游戏背景",
                        summary = "歌曲背景与 Clear 遮罩（官方全暗/全亮自动切换对应 Conflict / Light 侧曲绘）",
                        backdrop = backdrop,
                        enabled = enabled,
                    )
                }
            }
        }

        val statusAndExtrasColumn: @Composable () -> Unit = {
            Column {
                SmallTitle(text = "当前组合")
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = if (matchedTheme != null) "当前匹配：${matchedTheme.name}" else "当前状态：自由混搭（未保存）",
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = ThemeManager.buildAutoSummary(notesSrc, trackSrc, effectsSrc, bgSrc, dynamicBg, themes),
                            fontSize = 12.5.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GlassDialogButton(
                                onClick = onSaveMixClick,
                                role = GlassDialogButtonRole.Primary,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("保存混搭为主题")
                            }
                            GlassDialogButton(
                                onClick = { onQuickPreset(ThemeManager.BUILTIN_MINIMAL) },
                                role = GlassDialogButtonRole.Normal,
                                modifier = Modifier.weight(0.7f),
                            ) {
                                Text("恢复简约")
                            }
                        }
                    }
                }

                SmallTitle(text = "背景动态渲染")
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    val canDynamic = enabled && bgSrc == Prefs.SRC_MINIMAL
                    SwitchPreference(
                        checked = dynamicBg && bgSrc == Prefs.SRC_MINIMAL,
                        onCheckedChange = onChangeDynamicBg,
                        title = "GPU 实时动态深空背景",
                        summary = if (bgSrc == Prefs.SRC_MINIMAL) {
                            "开启时实时渲染极光星云、飘动星尘与流星；关闭则使用静态 4:3 深空图"
                        } else {
                            "当前背景槽位为「${ThemeManager.sourceDisplayName(bgSrc, themes)}」，切换回「简约」后可开启"
                        },
                        enabled = canDynamic,
                    )
                }

                SmallTitle(text = "自定义主题包格式")
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "支持导入 .arcskin / .zip 压缩包，按需包含以下目录：\n" +
                                "• notes/  音符贴图（img/note*.png、models/tap_*.png）\n" +
                                "• track/  轨道贴图（img/track*.png、air_input.png 等）\n" +
                                "• effects/ 打击特效（particle/note_*.png、img/hit_*.png 等）\n" +
                                "• bg/     背景图（bg_custom.jpg / .png，推荐 4:3 1920×1440）\n" +
                                "直接压缩原生 Arcaea 路径（img/、particle/、models/）也会自动归类。",
                            fontSize = 12.5.sp,
                            lineHeight = 19.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }

        Column {
            Spacer(Modifier.height(4.dp))
            if (isTwoColumn) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(modifier = Modifier.weight(1f)) { slotsColumn() }
                    Box(modifier = Modifier.weight(1f)) { statusAndExtrasColumn() }
                }
            } else {
                statusAndExtrasColumn()
                slotsColumn()
            }
        }
    }

    @Composable
    private fun SettingsTabContent(
        isTwoColumn: Boolean,
        debug: Boolean,
        syncHint: String,
        onToggleDebug: (Boolean) -> Unit,
        onForceSync: () -> Unit,
    ) {
        val controlsColumn: @Composable () -> Unit = {
            Column {
                SmallTitle(text = "游戏内直切主题与同步")
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    BasicComponent(
                        title = "当前同步状态",
                        summary = syncHint,
                    )
                    ArrowPreference(
                        title = "立即重新同步主题库到游戏",
                        summary = "把已保存/导入的主题列表与资源推送至游戏目录（此后可直接在游戏内切换）",
                        onClick = onForceSync,
                        startAction = {
                            Symbol(
                                symbol = MiuixIcons.Symbol.Refresh,
                                contentDescription = null,
                                tint = MiuixTheme.colorScheme.primary,
                                modifier = Modifier.padding(end = 12.dp).size(22.dp),
                            )
                        },
                    )
                }

                SmallTitle(text = "高级与诊断")
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    SwitchPreference(
                        checked = debug,
                        onCheckedChange = onToggleDebug,
                        title = "输出资源替换日志",
                        summary = "在 logcat 中记录贴图重定向与热换肤明细（tag: ArcSkinNative）",
                    )
                }
            }
        }

        val guideColumn: @Composable () -> Unit = {
            Column {
                SmallTitle(text = "使用说明")
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "1. 兼容 LSPosed 与免 Root LSPatch：同时内置 libxposed API 102 与传统 Xposed API 82 双入口，并通过免 Root ContentProvider + 广播通道同步主题包与配置，无需授予本 App Root 权限。\n\n" +
                                "2. 游戏内直接切换主题：打开 Arcaea「设置 → 视觉」翻到最后一页（帧率右侧），点击「ArcSkin 主题」即可直接在「关闭 / 简约 / 官方全暗 / 官方全亮 / 已保存及导入主题」之间循环切换并即时热换肤，无需切回本 App。\n\n" +
                                "3. 主题混搭与备份：所有内置与导入主题都可按音符、轨道、特效、背景 4 个槽位自由混搭，并支持保存与导出 .arcskin.zip 分享。\n\n" +
                                "4. 免责声明：本模块仅做纯本地贴图外观重定向与界面选项注入，不修改游戏数值或判定；LSPatch 重打包会改变游戏签名，建议仅用于本地离线练习，风险自负。",
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }

        Column {
            Spacer(Modifier.height(4.dp))
            if (isTwoColumn) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(modifier = Modifier.weight(1f)) { controlsColumn() }
                    Box(modifier = Modifier.weight(1f)) { guideColumn() }
                }
            } else {
                controlsColumn()
                guideColumn()
            }
        }
    }

    @Composable
    private fun ActiveThemeHeroCard(
        enabled: Boolean,
        title: String,
        subtitle: String,
        themeKind: String,
    ) {
        val isOfficialDark = themeKind == Prefs.SRC_OFFICIAL_DARK
        val isOfficialLight = themeKind == Prefs.SRC_OFFICIAL_LIGHT
        val bgColors = when {
            !enabled -> listOf(Color(0xD81A1E28), Color(0xD8232938), Color(0xD8171B24))
            isOfficialDark -> listOf(Color(0xE014081E), Color(0xE02A113C), Color(0xE0190A26))
            isOfficialLight -> listOf(Color(0xE8EEF6FF), Color(0xE8DCEBFF), Color(0xE8F3EDFF))
            else -> listOf(Color(0xE0050C1D), Color(0xE00C2047), Color(0xE0061026))
        }
        val borderColor = when {
            !enabled -> Color(0x55808A9B)
            isOfficialDark -> Color(0xAAC078FF)
            isOfficialLight -> Color(0xAA7CB6F5)
            else -> Color(0xAA88DCFF)
        }
        val titleColor = if (enabled && isOfficialLight) Color(0xFF14243D) else Color(0xFFF4F9FF)
        val subColor = if (enabled && isOfficialLight) Color(0xCC2C466B) else Color(0xD0C8E2FF)
        val accentChipBg = when {
            !enabled -> Color(0x339CA3AF)
            isOfficialDark -> Color(0x44A855F7)
            isOfficialLight -> Color(0x2A2B7DE9)
            else -> Color(0x3360D5FF)
        }
        val accentChipFg = when {
            !enabled -> Color(0xFFD1D5DB)
            isOfficialDark -> Color(0xFFE9D5FF)
            isOfficialLight -> Color(0xFF1A56B0)
            else -> Color(0xFFCCF2FF)
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.linearGradient(bgColors))
                .border(1.dp, borderColor, RoundedCornerShape(22.dp))
                .padding(18.dp),
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (enabled) "当前主题 · $title" else "皮肤替换已关闭",
                        color = titleColor,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(accentChipBg)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = if (enabled) "游戏内直切就绪" else "原版模式",
                            color = accentChipFg,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = subtitle,
                    color = subColor,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val noteSwatch = when {
                        isOfficialDark -> Color(0xFF5A3384)
                        isOfficialLight -> Color(0xFFFFFFFF)
                        else -> Color(0xFFF0F9FF)
                    }
                    val arcLeft = if (isOfficialDark) Color(0xFF43B0F1) else Color(0xFF56C8FF)
                    val arcRight = if (isOfficialDark) Color(0xFFE63E7A) else Color(0xFFF0558D)
                    val hitRing = when {
                        isOfficialDark -> Color(0xFFC878FF)
                        isOfficialLight -> Color(0xFF63A8FF)
                        else -> Color(0xFF9AF2FF)
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(noteSwatch)
                            .border(
                                width = if (isOfficialLight) 1.dp else 0.dp,
                                color = if (isOfficialLight) Color(0x443B82F6) else Color.Transparent,
                                shape = RoundedCornerShape(5.dp),
                            ),
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(arcLeft),
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(arcRight),
                    )
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .border(2.dp, hitRing, CircleShape),
                    )
                }
            }
        }
    }

    @Composable
    private fun ThemeRowItem(
        theme: SkinTheme,
        isSelected: Boolean,
        onClick: () -> Unit,
        onExport: () -> Unit,
        onDelete: (() -> Unit)?,
    ) {
        val swatchBrush = when (theme.id) {
            Prefs.SRC_MINIMAL -> Brush.linearGradient(listOf(Color(0xFF0A1B3C), Color(0xFF5CE1FF)))
            Prefs.SRC_OFFICIAL_DARK -> Brush.linearGradient(listOf(Color(0xFF1F0C33), Color(0xFFB84588)))
            Prefs.SRC_OFFICIAL_LIGHT -> Brush.linearGradient(listOf(Color(0xFFEBF5FF), Color(0xFF9ED0FF)))
            else -> Brush.linearGradient(listOf(Color(0xFF17253B), Color(0xFF5B8DEF)))
        }
        val badgeText = when {
            theme.id == Prefs.SRC_MINIMAL -> "默认"
            theme.id == Prefs.SRC_OFFICIAL_DARK -> "Conflict 暗侧"
            theme.id == Prefs.SRC_OFFICIAL_LIGHT -> "Light 亮侧"
            theme.hasCustomNotes || theme.hasCustomTrack || theme.hasCustomEffects || theme.hasCustomBg -> "导入包"
            else -> "混搭"
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(swatchBrush)
                    .border(
                        width = if (isSelected) 2.dp else 1.dp,
                        color = if (isSelected) MiuixTheme.colorScheme.primary else Color(0x33FFFFFF),
                        shape = RoundedCornerShape(12.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(Color.White),
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = theme.name,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isSelected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MiuixTheme.colorScheme.secondaryContainer)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = badgeText,
                            fontSize = 10.sp,
                            color = MiuixTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
                if (theme.description.isNotEmpty()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = theme.description,
                        fontSize = 12.sp,
                        lineHeight = 16.5.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.width(4.dp))

            IconButton(
                onClick = onExport,
                minWidth = 36.dp,
                minHeight = 36.dp,
            ) {
                Symbol(
                    symbol = MiuixIcons.Symbol.Share,
                    contentDescription = "导出主题",
                    tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (onDelete != null) {
                IconButton(
                    onClick = onDelete,
                    minWidth = 36.dp,
                    minHeight = 36.dp,
                ) {
                    Symbol(
                        symbol = MiuixIcons.Symbol.Delete,
                        contentDescription = "删除主题",
                        tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
