package com.rainy.droittrace.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.rainy.droittrace.R
import com.rainy.droittrace.capture.CaptureOptions
import com.rainy.droittrace.capture.CaptureService
import com.rainy.droittrace.capture.CaptureState
import com.rainy.droittrace.capture.DeviceInfo
import com.rainy.droittrace.capture.RootShell
import com.rainy.droittrace.data.CaptureRecord
import com.rainy.droittrace.data.CaptureStore
import com.rainy.droittrace.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import java.io.File
import java.util.Locale

private val DangerRed = Color(0xFFD32F2F)
private val SuccessGreen = Color(0xFF2E7D32)
private val WarningAmber = Color(0xFFEF6C00)

private sealed interface RootStatus {
    data object Checking : RootStatus
    data object Granted : RootStatus
    data class Denied(val reason: String) : RootStatus
}

@Composable
fun DroidTraceApp(initialTab: Int = 0) {
    val context = LocalContext.current
    var themeModeName by rememberSaveable { mutableStateOf(SettingsStore.loadThemeMode(context)) }
    val controller = remember(themeModeName) { ThemeController(ColorSchemeMode.valueOf(themeModeName)) }

    MiuixTheme(controller = controller) {
        val backdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.background)
        var selectedTab by rememberSaveable {
            mutableIntStateOf(initialTab.coerceIn(0, 2))
        }
        var options by remember { mutableStateOf(SettingsStore.loadOptions(context)) }
        var rootStatus by remember { mutableStateOf<RootStatus>(RootStatus.Checking) }
        var historyVersion by remember { mutableIntStateOf(0) }
        val captureState by CaptureService.state.collectAsState()

        LaunchedEffect(captureState.lastZipPath) {
            if (captureState.lastZipPath != null) historyVersion++
        }

        val projectionManager = remember {
            context.getSystemService(MediaProjectionManager::class.java)
        }
        var pendingOptions by remember { mutableStateOf<CaptureOptions?>(null) }

        val projectionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            val pending = pendingOptions
            pendingOptions = null
            if (pending == null) return@rememberLauncherForActivityResult
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                CaptureService.start(context, result.resultCode, result.data, pending)
            } else {
                Toast.makeText(context, "未获得屏幕录制授权", Toast.LENGTH_SHORT).show()
            }
        }

        val permissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions(),
        ) {
            val pending = pendingOptions ?: return@rememberLauncherForActivityResult
            val effective = pending.copy(
                audio = pending.audio && ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED,
            )
            pendingOptions = effective
            if (effective.screenRecord) {
                projectionLauncher.launch(projectionManager.createScreenCaptureIntent())
            } else {
                pendingOptions = null
                CaptureService.start(context, Activity.RESULT_CANCELED, null, effective)
            }
        }

        fun beginCapture(requested: CaptureOptions) {
            pendingOptions = requested
            val permissions = buildList {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (requested.audio &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO,
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    add(Manifest.permission.RECORD_AUDIO)
                }
            }
            if (permissions.isNotEmpty()) {
                permissionLauncher.launch(permissions.toTypedArray())
            } else if (requested.screenRecord) {
                projectionLauncher.launch(projectionManager.createScreenCaptureIntent())
            } else {
                pendingOptions = null
                CaptureService.start(context, Activity.RESULT_CANCELED, null, requested)
            }
        }

        Scaffold(
            topBar = {
                SmallTopAppBar(
                    title = "DroidTrace",
                    subtitle = "一键抓取 · 打包分享",
                )
            },
            bottomBar = {
                DroidTraceBottomBar(
                    selectedTab = selectedTab,
                    onSelected = { selectedTab = it },
                    backdrop = backdrop,
                )
            },
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = padding.calculateTopPadding())
                    .layerBackdrop(backdrop),
            ) {
                when (selectedTab) {
                    0 -> CaptureScreen(
                        state = captureState,
                        options = options,
                        onOptionsChange = {
                            options = it
                            SettingsStore.saveOptions(context, it)
                        },
                        rootStatus = rootStatus,
                        onRecheckRoot = {
                            rootStatus = RootStatus.Checking
                            // The check itself happens in a small coroutine above via the key below.
                        },
                        onStart = { beginCapture(options) },
                        onStop = { CaptureService.stop(context) },
                        onShareLast = { shareFile(context, File(captureState.lastZipPath!!)) },
                    )

                    1 -> HistoryScreen(
                        refreshKey = historyVersion,
                        onShare = { shareFile(context, it) },
                        onChanged = { historyVersion++ },
                    )

                    2 -> SettingsScreen(
                        themeModeName = themeModeName,
                        onThemeModeChange = {
                            themeModeName = it
                            SettingsStore.saveThemeMode(context, it)
                        },
                        rootStatus = rootStatus,
                        onRecheckRoot = { rootStatus = RootStatus.Checking },
                        refreshKey = historyVersion,
                    )
                }
            }
        }

        // Re-run the root check whenever the UI asks for it.
        LaunchedEffect(rootStatus) {
            if (rootStatus is RootStatus.Checking) {
                rootStatus = checkRoot()
            }
        }
    }
}

@Composable
private fun DroidTraceBottomBar(
    selectedTab: Int,
    onSelected: (Int) -> Unit,
    backdrop: Backdrop,
) {
    val items = listOf(
        GlassNavigationItem(
            icon = ImageVector.vectorResource(R.drawable.ic_tab_capture),
            label = "抓取",
            contentDescription = "抓取",
        ),
        GlassNavigationItem(
            icon = ImageVector.vectorResource(R.drawable.ic_tab_history),
            label = "记录",
            contentDescription = "记录",
        ),
        GlassNavigationItem(
            icon = ImageVector.vectorResource(R.drawable.ic_tab_settings),
            label = "设置",
            contentDescription = "设置",
        ),
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp),
    ) {
        GlassNavigationBar(
            items = items,
            selectedIndex = selectedTab.coerceIn(0, items.lastIndex),
            onSelect = onSelected,
            backdrop = backdrop,
        )
    }
}

private suspend fun checkRoot(): RootStatus = withContext(Dispatchers.IO) {
    if (RootShell.isRootAvailable(force = true)) {
        RootStatus.Granted
    } else {
        RootStatus.Denied("未获得 Root 授权")
    }
}

private fun shareFile(context: Context, file: File) {
    runCatching { CaptureStore.share(context, file) }
        .onFailure { Toast.makeText(context, "分享失败: ${it.message}", Toast.LENGTH_SHORT).show() }
}

@Composable
private fun CaptureScreen(
    state: CaptureState,
    options: CaptureOptions,
    onOptionsChange: (CaptureOptions) -> Unit,
    rootStatus: RootStatus,
    onRecheckRoot: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onShareLast: () -> Unit,
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.running, state.startedAt) {
        while (state.running) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val elapsedSeconds = if (state.startedAt > 0) {
        ((now - state.startedAt) / 1000).coerceAtLeast(0)
    } else {
        0
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Card {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .background(
                                color = when {
                                    state.running -> DangerRed
                                    state.error != null -> WarningAmber
                                    else -> SuccessGreen
                                },
                                shape = CircleShape,
                            ),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = when {
                            state.running -> "正在抓取"
                            state.error != null -> "上一次抓取失败"
                            state.lastZipPath != null -> "抓取完成"
                            else -> "准备就绪"
                        },
                        style = MiuixTheme.textStyles.title3,
                    )
                }
                Text(
                    text = when {
                        state.running -> state.phase
                        state.lastZipPath != null && state.error == null -> "日志包已生成，可直接分享"
                        else -> "点击开始抓取，复现问题后停止并打包"
                    },
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (state.running) {
                    Text(
                        text = formatElapsed(elapsedSeconds),
                        fontSize = 44.sp,
                        fontWeight = FontWeight.Light,
                        modifier = Modifier.padding(vertical = 10.dp),
                    )
                    if (state.detail.isNotBlank()) {
                        Text(
                            text = state.detail,
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
                if (state.error != null) {
                    Text(
                        text = state.error,
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Spacer(Modifier.height(18.dp))
                if (state.running) {
                    Button(
                        onClick = onStop,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            color = DangerRed,
                            contentColor = Color.White,
                        ),
                    ) {
                        Text("停止并打包")
                    }
                } else {
                    Button(
                        onClick = onStart,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) {
                        Text(if (state.error != null) "重新开始抓取" else "开始抓取")
                    }
                }
            }
        }

        if (state.lastZipPath != null && !state.running) {
            Card(modifier = Modifier.padding(top = 12.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("上次日志包", style = MiuixTheme.textStyles.headline1)
                    Text(
                        text = File(state.lastZipPath).name + " · " + DeviceInfo.formatBytes(state.lastZipSize),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(text = "分享 ZIP", onClick = onShareLast)
                    }
                }
            }
        }

        SmallTitle("采集内容")
        Card {
            SwitchPreference(
                checked = options.logcat,
                onCheckedChange = { onOptionsChange(options.copy(logcat = it)) },
                title = "Logcat 全缓冲区",
                summary = "main / system / crash / events / kernel 持续写入",
                enabled = !state.running,
            )
            SwitchPreference(
                checked = options.dmesg,
                onCheckedChange = { onOptionsChange(options.copy(dmesg = it)) },
                title = "Dmesg 内核日志",
                summary = "记录驱动与内核报错，需要 Root",
                enabled = !state.running,
            )
            SwitchPreference(
                checked = options.dumpsys,
                onCheckedChange = { onOptionsChange(options.copy(dumpsys = it)) },
                title = "完整 Dumpsys",
                summary = "所有系统服务状态，文件较大但信息最全",
                enabled = !state.running,
            )
            SwitchPreference(
                checked = options.systemSnapshot,
                onCheckedChange = { onOptionsChange(options.copy(systemSnapshot = it)) },
                title = "系统快照",
                summary = "getprop / ps / top / proc / 网络 / settings",
                enabled = !state.running,
            )
            SwitchPreference(
                checked = options.anrTombstones,
                onCheckedChange = { onOptionsChange(options.copy(anrTombstones = it)) },
                title = "ANR / Tombstone",
                summary = "复制 /data/anr 与 /data/tombstones，需要 Root",
                enabled = !state.running,
            )
            SwitchPreference(
                checked = options.dropbox,
                onCheckedChange = { onOptionsChange(options.copy(dropbox = it)) },
                title = "Dropbox 崩溃记录",
                summary = "系统崩溃数据库，可能包含隐私内容，默认关闭",
                enabled = !state.running,
            )
            SwitchPreference(
                checked = options.screenRecord,
                onCheckedChange = { onOptionsChange(options.copy(screenRecord = it)) },
                title = "屏幕录制",
                summary = "录制操作过程，停止后与日志一起打包",
                enabled = !state.running,
            )
            SwitchPreference(
                checked = options.audio,
                onCheckedChange = { onOptionsChange(options.copy(audio = it)) },
                title = "录制麦克风",
                summary = "同时录下讲解声音，需要麦克风授权",
                enabled = !state.running && options.screenRecord,
            )
        }

        SmallTitle("Root 权限")
        RootCard(rootStatus = rootStatus, onRecheck = onRecheckRoot)

        SmallTitle("使用提示")
        Card {
            Column(Modifier.padding(16.dp)) {
                Text(
                    "1. 点击开始抓取并允许录屏\n" +
                        "2. 切换到目标应用复现 Bug\n" +
                        "3. 下拉通知栏点击「停止并打包」\n" +
                        "4. 回到 DroidTrace，在「记录」页分享 ZIP",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        Spacer(Modifier.height(140.dp))
    }
}

@Composable
private fun RootCard(rootStatus: RootStatus, onRecheck: () -> Unit) {
    Card {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Root 状态", style = MiuixTheme.textStyles.headline1)
                Spacer(Modifier.weight(1f))
                Text(
                    text = when (rootStatus) {
                        RootStatus.Checking -> "检测中…"
                        RootStatus.Granted -> "已授权"
                        is RootStatus.Denied -> "未授权"
                    },
                    style = MiuixTheme.textStyles.body2,
                    color = when (rootStatus) {
                        RootStatus.Granted -> SuccessGreen
                        is RootStatus.Denied -> WarningAmber
                        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                    },
                    fontWeight = FontWeight.Medium,
                )
            }
            Text(
                text = when (rootStatus) {
                    RootStatus.Checking -> "正在通过 su 检查 Root 权限"
                    RootStatus.Granted -> "完整的 logcat、dmesg、ANR 与 Tombstone 采集已启用"
                    is RootStatus.Denied -> "无 Root 时将退化为应用可见日志 + 录屏。可在 Magisk / KernelSU 中授权后重新检测。"
                },
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(top = 6.dp),
            )
            if (rootStatus is RootStatus.Denied) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(text = "重新检测", onClick = onRecheck)
                }
            }
        }
    }
}

@Composable
private fun HistoryScreen(
    refreshKey: Int,
    onShare: (File) -> Unit,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    var records by remember { mutableStateOf<List<CaptureRecord>>(emptyList()) }
    var pendingDelete by remember { mutableStateOf<CaptureRecord?>(null) }

    LaunchedEffect(refreshKey) {
        records = withContext(Dispatchers.IO) { CaptureStore.list(context) }
    }

    if (records.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "还没有日志包\n完成一次抓取后会显示在这里",
                style = MiuixTheme.textStyles.body1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
            )
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = 16.dp,
                end = 16.dp,
                bottom = 140.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(records, key = { it.file.absolutePath }) { record ->
                Card {
                    Column(Modifier.padding(16.dp)) {
                        Text(record.displayName, style = MiuixTheme.textStyles.headline1)
                        Text(
                            text = CaptureStore.formatTime(record.createdAt) +
                                " · " + CaptureStore.formatSize(record.sizeBytes),
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(text = "分享", onClick = { onShare(record.file) })
                            TextButton(
                                text = "删除",
                                onClick = { pendingDelete = record },
                                colors = ButtonDefaults.textButtonColors(
                                    textColor = DangerRed,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    OverlayDialog(
        show = pendingDelete != null,
        title = "删除日志包",
        summary = pendingDelete?.let { "${it.displayName}\n删除后无法恢复" } ?: "",
        onDismissRequest = { pendingDelete = null },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(text = "取消", onClick = { pendingDelete = null })
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    pendingDelete?.let { record ->
                        CaptureStore.delete(record)
                        records = CaptureStore.list(context)
                        pendingDelete = null
                        onChanged()
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    color = DangerRed,
                    contentColor = Color.White,
                ),
            ) {
                Text("删除")
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    themeModeName: String,
    onThemeModeChange: (String) -> Unit,
    rootStatus: RootStatus,
    onRecheckRoot: () -> Unit,
    refreshKey: Int,
) {
    val context = LocalContext.current
    var showClearDialog by remember { mutableStateOf(false) }
    var totalSize by remember { mutableLongStateOf(0L) }
    LaunchedEffect(refreshKey) {
        totalSize = withContext(Dispatchers.IO) { CaptureStore.totalSize(context) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        SmallTitle("外观")
        Card {
            Column(Modifier.padding(16.dp)) {
                Text("主题模式", style = MiuixTheme.textStyles.headline1)
                Text(
                    "Miuix 动态配色，跟随系统或手动切换",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(top = 4.dp),
                )
                val modes = listOf("System", "Light", "Dark")
                TabRow(
                    tabs = listOf("跟随系统", "浅色", "深色"),
                    selectedTabIndex = modes.indexOf(themeModeName).coerceAtLeast(0),
                    onTabSelected = { onThemeModeChange(modes[it]) },
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }

        SmallTitle("Root 权限")
        RootCard(rootStatus = rootStatus, onRecheck = onRecheckRoot)

        SmallTitle("录屏增强（LSPosed）")
        Card {
            Column(Modifier.padding(16.dp)) {
                Text("FLAG_SECURE 清理", style = MiuixTheme.textStyles.headline1)
                Text(
                    text = "DroidTrace 内置一个 Xposed 模块。在 LSPosed 中启用 DroidTrace，" +
                        "并把需要录屏的应用加入作用域后，模块会清除其 FLAG_SECURE / " +
                        "SurfaceView.setSecure，避免 MediaProjection 录屏出现黑屏。" +
                        "修改作用域后需要先强制停止目标应用再重新打开。",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Text(
                    text = "注意：只能处理应用层安全标记；Widevine 等硬件 DRM、" +
                        "银行安全键盘或带反调试/反录屏检测的应用仍可能无法录制。" +
                        "请只对你拥有或获授权测试的应用使用。",
                    style = MiuixTheme.textStyles.body2,
                    color = WarningAmber,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(text = "打开 LSPosed", onClick = { openLsposedManager(context) })
                }
            }
        }

        SmallTitle("存储")
        Card {
            Column(Modifier.padding(16.dp)) {
                Text("日志包占用", style = MiuixTheme.textStyles.headline1)
                Text(
                    CaptureStore.formatSize(totalSize),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        text = "清空全部日志包",
                        onClick = { showClearDialog = true },
                        colors = ButtonDefaults.textButtonColors(textColor = DangerRed),
                    )
                }
            }
        }

        SmallTitle("关于")
        Card {
            Column(Modifier.padding(16.dp)) {
                Text("DroidTrace 1.2.0", style = MiuixTheme.textStyles.headline1)
                Text(
                    "日志抓取 · 屏幕录制 · 一键打包分享\n" +
                        "UI: Miuix 0.9.5-rc06 (Compose Multiplatform 1.13.0)\n" +
                        "所有数据仅保存在本机，分享前请确认内容不含敏感信息。",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
        Spacer(Modifier.height(140.dp))
    }

    OverlayDialog(
        show = showClearDialog,
        title = "清空全部日志包",
        summary = "将删除所有已生成的 ZIP，操作不可恢复。",
        onDismissRequest = { showClearDialog = false },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(text = "取消", onClick = { showClearDialog = false })
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    CaptureStore.list(context).forEach { CaptureStore.delete(it) }
                    totalSize = 0L
                    showClearDialog = false
                },
                colors = ButtonDefaults.buttonColors(
                    color = DangerRed,
                    contentColor = Color.White,
                ),
            ) {
                Text("全部删除")
            }
        }
    }
}

private fun openLsposedManager(context: Context) {
    val candidates = listOf(
        Intent("org.lsposed.manager.LAUNCH_MANAGER"),
        Intent().setClassName(
            "org.lsposed.manager",
            "org.lsposed.manager.ui.activity.MainActivity",
        ),
    )
    for (intent in candidates) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = runCatching { context.startActivity(intent) }.isSuccess
        if (opened) return
    }
    Toast.makeText(context, "未找到 LSPosed 管理器，请先安装并启用模块", Toast.LENGTH_SHORT).show()
}

private fun formatElapsed(seconds: Long): String {
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    val secs = seconds % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, secs)
    }
}
