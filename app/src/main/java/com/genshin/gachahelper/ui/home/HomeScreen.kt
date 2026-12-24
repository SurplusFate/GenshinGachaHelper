package com.genshin.gachahelper.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.genshin.gachahelper.analysis.LuckConfidence
import com.genshin.gachahelper.analysis.PoolStats
import com.genshin.gachahelper.auth.AppLog
import com.genshin.gachahelper.auth.CaptchaData
import com.genshin.gachahelper.auth.DailyNoteData
import com.genshin.gachahelper.auth.ResourceProjection
import com.genshin.gachahelper.data.local.entity.GachaRecordEntity
import com.genshin.gachahelper.data.model.GachaType
import com.genshin.gachahelper.sync.SyncState
import com.genshin.gachahelper.ui.dockContentBottomPadding
import com.genshin.gachahelper.ui.navigation.Screen
import com.genshin.gachahelper.ui.theme.FiveStarColor
import com.genshin.gachahelper.ui.theme.WishEmptyGlow
import com.genshin.gachahelper.ui.theme.WishShapes
import com.genshin.gachahelper.ui.theme.goldGlowBorder
import com.genshin.gachahelper.ui.GlassSurface
import com.genshin.gachahelper.ui.theme.homeHeroCardGradient
import com.genshin.gachahelper.ui.theme.isWishDark
import com.genshin.gachahelper.ui.theme.rememberReduceMotion
import com.genshin.gachahelper.ui.theme.wishCardBg
import com.genshin.gachahelper.ui.theme.wishAccentGold
import com.genshin.gachahelper.ui.theme.wishSuccess
import com.genshin.gachahelper.ui.theme.wishWarning
import android.annotation.SuppressLint
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    navController: NavController,
    viewModel: HomeViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()

    // 2026-09-20：米游社签到入口从设置页迁到便笺页（用户需求"把自动签到放到便笺来"）
    val dailySignEnabled by viewModel.dailySignEnabled.collectAsState()
    val dailySignResult by viewModel.dailySignResult.collectAsState()

    // Android 13+ 通知权限申请（仅用于展示签到结果，未授权不影响签到）
    val signContext = LocalContext.current
    // 诊断开关：点「重新尝试」旁的按钮时弹出极验诊断页
    var showCaptchaDialog by remember { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* 授权结果不阻塞流程 */ }
    val requestNotificationPermissionIfNeeded = {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                signContext, Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // 极验诊断弹窗（2026-12）：只用来收集页面执行轨迹，不追求跑通
    if (showCaptchaDialog) {
        // 从当前 captcha 状态取参数；没有就先申请一套
        val cap = uiState.captcha
        if (cap == null) {
            LaunchedEffect(Unit) { viewModel.startCaptchaVerification() }
        }
        val payload = if (cap != null) {
            com.google.gson.JsonObject().apply {
                addProperty("gt", cap.gt)
                addProperty("challenge", cap.challenge)
                addProperty("newCaptcha", cap.newCaptcha)
            }.toString()
        } else ""
        CaptchaDialog(
            payloadJson = payload,
            onSolved = { json ->
                showCaptchaDialog = false
                viewModel.onCaptchaSolved(json)
            },
            onDismiss = {
                showCaptchaDialog = false
                viewModel.dismissCaptcha()
            }
        )
    }

    // 2026-12 起不再内置极验 WebView 验证。
    // 极验 v3 的 fullpage 脚本硬编码 http:// 加载自身，而 WebView 的
    // CORS + Permissions-Policy（unload）会双重拦截，脚本初始化被中断，
    // 弹窗一片白。product 参数 / meta 标签 / 劫持 window.unload / 本地
    // 回环服务器 / 反向代理五轮尝试均无效——这是极验旧版脚本与现代
    // WebView 策略的结构性冲突，在外层改不掉。
    // 改为引导用户到米游社 App 完成签到（见 DailyNoteCard 的按钮）。

    // 2026-09-20：日志导出弹窗已迁至「设置 → 关于」区块（测试期诊断入口收编），
    // 首页右上角的「日志」浮动按钮同步移除。

    // 首页背景（2026-09-20 统一化改造）：
    // 不再铺 homeNightBackdrop 纯渐变层——那层会把全局背景的两枚柔光斑
    // 盖住，导致首页与其他页面观感割裂。现在直接透出全局背景画布
    // （深空/浅蓝白渐变 + 柔光斑，与其他 tab 完全同底），
    // 星空画布继续叠加其上——四页唯一差异只剩"首页有星星"。
    Box(modifier = Modifier.fillMaxSize()) {
        // 浅色模式不叠加星空，与全局背景完全一致
        if (isWishDark()) {
            NightSkyCanvas(modifier = Modifier.fillMaxSize())
        }

        when {
            uiState.isLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = wishAccentGold())
                }
            }

            // 既没登录也没有本地数据 → 引导页
            !uiState.isLoggedIn && !uiState.hasData -> {
                WishEmptyGlow(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "原神抽卡助手",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "授权米游社自动同步，或手动导入 UIGF 数据，分析你的抽卡运气",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                        )
                        Spacer(modifier = Modifier.height(32.dp))
                        Button(
                            onClick = { navController.navigate(Screen.Auth.route) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = WishShapes.lg,
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFE7C877),
                                contentColor = Color(0xFF1A1508)
                            )
                        ) {
                            Text("授权米游社", fontWeight = FontWeight.Bold)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { navController.navigate(Screen.Settings.route) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = WishShapes.lg,
                            colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                        ) {
                            Text("导入 UIGF 数据")
                        }
                    }
                }
            }

            else -> LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    // 2026-09-22：9/20 顶栏移除后此处又自加了一份状态栏高度，与 Scaffold
                    // innerPadding（无 topBar 时即为状态栏高度）重复避让，页面顶部凭空
                    // 多空一条。状态栏统一由 GachaAppNavHost 的 Scaffold 避让，只留 8dp。
                    top = 8.dp,
                    // 底部为悬浮 DOCK 预留空白：最后一张卡片不会被胶囊压住
                    bottom = dockContentBottomPadding() + 12.dp
                )
            ) {
                // 0. 实时状态（树脂 / 洞天宝钱 / 米游社签到）：仅登录且已拿到数据/错误时占位
                if (uiState.isLoggedIn && (uiState.dailyNote != null || uiState.dailyNoteError != null)) {
                    item {
                        DailyNoteCard(
                            uiState = uiState,
                            onRefresh = { viewModel.refreshDailyNote(force = true) },
                            onVerify = {
                                com.genshin.gachahelper.auth.AppLog.i(
                                    "CaptchaDiag", "button", "诊断按钮被点击"
                                )
                                showCaptchaDialog = true
                                // 先开弹窗（页面会立刻加载），参数拿到后再注入。
                                // 不在这里同步调用 startCaptchaVerification ——
                                // 它是挂起函数，同步调用会让点击看起来"没反应"。
                                viewModel.startCaptchaVerification()
                            },
                            signEnabled = dailySignEnabled,
                            signResult = dailySignResult,
                            onToggleSign = { enabled ->
                                viewModel.setDailySignEnabled(enabled)
                                if (enabled) requestNotificationPermissionIfNeeded()
                            },
                            onManualSignIn = { viewModel.manualDailySignIn() }
                        )
                    }
                }

                // 1. Hero + 运气环 (方案A + 方案C 融合)
                item { HeroLuckCard(uiState) }

                // 2. 最近出金横滑 (方案B)
                if (uiState.recentFiveStars.isNotEmpty()) {
                    item { SectionHeader("最近出金") }
                    item {
                        RecentFiveStarsRow(
                            records = uiState.recentFiveStars,
                            intervals = uiState.recentFiveStarIntervals
                        )
                    }
                }

                // 3. 保底进度网格 (方案A)
                item { SectionHeader("保底进度") }
                val pools = listOf(
                    "角色池" to uiState.characterStats,
                    "角色池-2" to uiState.character2Stats,
                    "武器池" to uiState.weaponStats,
                    "常驻池" to uiState.standardStats,
                    "新手池" to uiState.noviceStats,
                    "集录池" to uiState.chronicledStats
                )
                items(pools.chunked(2)) { rowPools ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        rowPools.forEach { (label, stats) ->
                            PityGridCard(
                                label = label,
                                poolStats = stats,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (rowPools.size < 2) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }

                // 4. 运气拆解 (方案C)
                item { SectionHeader("运气拆解") }
                item { LuckDetailCard(uiState) }

                // 5. 同步按钮
                item { SyncSection(uiState, viewModel, navController) }
            }
        }
    }
}

/** 首页夜空氛围层：顶部鎏金光晕 + 随机星点（仅深色模式显示星点，浅色暖白底不画星） */
@Composable
private fun NightSkyCanvas(modifier: Modifier = Modifier) {
    val dark = isWishDark()
    val stars = remember {
        // 固定种子生成 42 颗星，避免重组随机闪烁
        val seed = 20260908
        var state = seed
        fun next(): Float {
            state = state * 1103515245 + 12345
            return ((state ushr 16) and 0x7fff) / 32767f
        }
        List(42) {
            Triple(next() * 1f, next() * 1f, 0.15f + next() * 0.7f)
        }
    }
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        // 左上 / 右上两团鎏金氛围光（模仿网页版 radial-gradient）
        drawCircle(
            brush = Brush.radialGradient(
                listOf(Color(0xFFE7C877).copy(alpha = 0.10f), Color.Transparent),
                center = androidx.compose.ui.geometry.Offset(w * 0.92f, 0f),
                radius = w * 0.9f
            )
        )
        drawCircle(
            brush = Brush.radialGradient(
                listOf(Color(0xFF4C6FFF).copy(alpha = 0.06f), Color.Transparent),
                center = androidx.compose.ui.geometry.Offset(0f, h * 0.2f),
                radius = w * 0.75f
            )
        )
        if (dark) {
            stars.forEach { (fx, fy, alpha) ->
                drawCircle(
                    color = Color.White.copy(alpha = alpha * 0.85f),
                    radius = if (alpha > 0.72f) 1.6f else 1.1f,
                    center = androidx.compose.ui.geometry.Offset(fx * w, fy * h)
                )
            }
        }
    }
}

// ============================ 实时状态（每日便笺） ============================

/** 洞天宝钱主题色（冷青，与树脂的鎏金区分） */
private val HomeCoinColor = Color(0xFF6FC3DF)

/**
 * 实时状态卡片：树脂 / 洞天宝钱。
 *
 * 数据来自米游社每日便笺接口，仅在已登录时展示。
 * 自动刷新受 60 秒节流约束，右上角「刷新」为强制刷新（跳过窗口）。
 * 接口有频率限制，失败时保留上一次成功数据，只在无数据时展示错误文案。
 */
/**
 * 实时状态卡片：便笺数据（树脂/洞天宝钱/委托）+ 米游社签到，一体化展示。
 *
 * 签到区原为设置页功能（2026-09-20 迁至便笺页），先做成独立卡片，
 * 后按用户反馈"合到一块，不用分两个卡片"并入本卡片底部：
 * 分隔线之下一行 = 签到开关 + 「签到」快捷按钮 + 最近结果。
 */
@Composable
private fun DailyNoteCard(
    uiState: HomeUiState,
    onRefresh: () -> Unit,
    onVerify: () -> Unit = {},
    signEnabled: Boolean = false,
    signResult: String? = null,
    onToggleSign: (Boolean) -> Unit = {},
    onManualSignIn: () -> Unit = {}
) {
    val note = uiState.dailyNote
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = WishShapes.lg
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "实时状态",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = homeTextHigh()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (uiState.dailyNoteLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 2.dp,
                            color = wishAccentGold()
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        text = "刷新",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = wishAccentGold(),
                        modifier = Modifier
                            .clip(WishShapes.pill)
                            .clickable(enabled = !uiState.dailyNoteLoading) { onRefresh() }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            if (note != null) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    DailyNoteStat(
                        label = "树脂",
                        fetchedAt = note.fetchedAt,
                        accent = wishAccentGold(),
                        project = { now -> note.resinAt(now) },
                        modifier = Modifier.weight(1f)
                    )
                    DailyNoteStat(
                        label = "洞天宝钱",
                        fetchedAt = note.fetchedAt,
                        accent = HomeCoinColor,
                        project = { now -> note.homeCoinAt(now) },
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                // 委托进度与快照时间并成一行，左右两端对齐，避免两行小字挤在一起
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "每日委托 ${note.finishedTaskNum}/${note.totalTaskNum}" +
                            " · 周本减半 ${note.remainResinDiscount}/${note.resinDiscountLimit}",
                        style = MaterialTheme.typography.labelSmall,
                        color = homeTextLow()
                    )
                    Text(
                        // 每天只在首次启动同步一次快照，其余时间由本地推算
                        text = "快照 ${formatSyncTime(note.fetchedAt)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = homeTextLow()
                    )
                }
            } else {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = uiState.dailyNoteError ?: "暂无数据",
                    style = MaterialTheme.typography.labelSmall,
                    color = wishWarning()
                )
                // 风控入口（2026-12 改）：不再内置 WebView 验证，改为跳转米游社 App。
                // 极验 v3 在 WebView 里被 CORS + unload 策略卡死（详见上方说明），
                // 与其给一个永远白屏的弹窗，不如直接把用户送到能真正完成验证的地方。
                if (uiState.dailyNoteErrorCode == 1034 || uiState.dailyNoteErrorCode == -1) {
                    Spacer(modifier = Modifier.height(8.dp))
                    // 如实说明：1034 是米游社按设备指纹判定的风控，与签到无关。
                    // 之前写「打开米游社签到一次即可」是错的（用户实测签到后依旧
                    // 1034），会让人白跑一趟。这里改成不承诺、只说明现状。
                    Text(
                        text = "米游社对这台设备的请求做了风控拦截（1034），" +
                            "需要完成人机验证才能继续读取便笺。\n" +
                            "本机 WebView 无法渲染极验滑块（已验证），" +
                            "通常停用几天、减少请求后会自行解除。",
                        style = MaterialTheme.typography.labelSmall,
                        color = wishWarning()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Button(
                        // 2026-12 修正：这里之前错绑成 onRefresh，点下去只是重发
                        // 便笺请求、必然又撞 1034，看起来就是"点了没反应"。
                        onClick = onVerify,
                        modifier = Modifier.fillMaxWidth(),
                        shape = WishShapes.pill,
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFE7C877),
                            contentColor = Color(0xFF1A1508)
                        )
                    ) {
                        Text("完成安全验证", fontWeight = FontWeight.Bold)
                    }
                }
            }

            // ─── 米游社签到区（与便笺数据合卡展示，分隔线隔开） ───
            Spacer(modifier = Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(homeTextLow().copy(alpha = 0.25f))
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "米游社签到",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = homeTextHigh()
                    )
                    signResult?.let { result ->
                        Text(
                            text = result,
                            style = MaterialTheme.typography.labelSmall,
                            color = homeTextLow()
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (signEnabled) {
                        // 「签到」快捷按钮：与右上「刷新」同款 pill 文字按钮
                        Text(
                            text = "签到",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = wishAccentGold(),
                            modifier = Modifier
                                .clip(WishShapes.pill)
                                .clickable { onManualSignIn() }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    Switch(
                        checked = signEnabled,
                        onCheckedChange = onToggleSign
                    )
                }
            }
        }
    }
}


/**
 * 单项资源：数值 + 进度条 + 回满倒计时。
 *
 * 数值与倒计时均由便笺快照 + 本地时钟每秒外推（[project]），页面停留期间
 * 不发起任何网络请求；网络同步每天只在首次启动时发生一次。
 */
@Composable
private fun DailyNoteStat(
    label: String,
    fetchedAt: Long,
    accent: Color,
    project: (Long) -> ResourceProjection,
    modifier: Modifier = Modifier
) {
    var now by remember(fetchedAt) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(fetchedAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }

    val projection = project(now)
    val ratio = if (projection.max > 0) {
        (projection.value.toFloat() / projection.max).coerceIn(0f, 1f)
    } else {
        0f
    }
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = homeTextMid()
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "${projection.value}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Black,
                color = accent
            )
            Text(
                text = "/${projection.max}",
                style = MaterialTheme.typography.labelSmall,
                color = homeTextLow()
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { ratio },
            modifier = Modifier.fillMaxWidth(),
            color = accent,
            trackColor = homeTrack()
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (projection.isFull) "已回满"
            else "回满还需 ${formatCountdown(projection.fullInSeconds)}",
            style = MaterialTheme.typography.labelSmall,
            color = homeTextLow()
        )
    }
}

/** 秒数 → 倒计时文案（≥ 1 小时显示 h:mm:ss，否则 mm:ss） */
private fun formatCountdown(totalSeconds: Long): String {
    val remain = totalSeconds.coerceAtLeast(0L)
    val hours = remain / 3600
    val minutes = remain % 3600 / 60
    val seconds = remain % 60
    return if (hours > 0) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
    }
}

/** 便笺快照的同步时刻文案（MM-dd HH:mm） */
private fun formatSyncTime(fetchedAt: Long): String =
    java.text.SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(java.util.Date(fetchedAt))

// ============================ Hero + 运气环 ============================

@Composable
private fun HeroLuckCard(uiState: HomeUiState) {
    // 角色池301和400各自显示单池统计，汇总时两个池都计入
    val stats = listOfNotNull(
        uiState.characterStats,
        uiState.character2Stats,
        uiState.weaponStats,
        uiState.standardStats,
        uiState.noviceStats,
        uiState.chronicledStats
    )
    val totalPulls = stats.sumOf { it.totalPulls }
    val totalFiveStars = stats.sumOf { it.fiveStarCount }
    // 使用计算引擎生成的全局报告平均值，禁止在 UI 层用 totalPulls / totalFiveStars
    val avgPulls = uiState.report?.avgPullsPerFiveStar ?: 0.0

    // UP 率：仅角色池（301 + 400）统计
    val upFiveStars = (uiState.characterStats?.upFiveStarCount ?: 0) +
            (uiState.character2Stats?.upFiveStarCount ?: 0)
    val charFiveStars = (uiState.characterStats?.fiveStarCount ?: 0) +
            (uiState.character2Stats?.fiveStarCount ?: 0)
    val upRate = if (charFiveStars > 0) upFiveStars.toDouble() / charFiveStars * 100 else 0.0

    // 运气评分：使用计算引擎基于真实概率模型生成的综合运气分
    val luckScore = uiState.report?.overallLuckScore ?: 0
    val luckConfidence = uiState.report?.overallLuckConfidence ?: LuckConfidence.INSUFFICIENT
    val luckVerdict = luckVerdictText(luckScore)

    val gold = wishAccentGold()
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .goldGlowBorder(
                glowColor = gold,
                radius = 28.dp,
                shape = WishShapes.lg
            ),
        colors = CardDefaults.cardColors(
            containerColor = Color.Transparent
        ),
        shape = WishShapes.lg,
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Box(
            modifier = Modifier
                .homeHeroCardGradient()
                .drawBehind {
                    // 顶部鎏金氛围光（模仿网页版 hero 右上角 radial-gradient）
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(Color(0xFFE7C877).copy(alpha = 0.13f), Color.Transparent),
                            center = androidx.compose.ui.geometry.Offset(size.width * 0.92f, size.height * 0.06f),
                            radius = size.width * 0.85f
                        )
                    )
                }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
            ) {
                // 账号信息行
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (uiState.isLoggedIn) (uiState.nickname ?: "旅行者")
                        else "本地数据",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = homeTextHigh()
                    )
                    Text(
                        text = "UID: ${uiState.uid ?: "未绑定"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = homeTextMid()
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                // 大数字
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "$totalPulls",
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Black,
                        color = gold
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "抽",
                        style = MaterialTheme.typography.titleMedium,
                        color = homeTextMid(),
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
                Text(
                    text = "五星 $totalFiveStars · 平均 ${String.format("%.1f", avgPulls)} 抽出金",
                    style = MaterialTheme.typography.bodySmall,
                    color = homeTextMid()
                )

                Spacer(modifier = Modifier.height(12.dp))

                // 三栏统计
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    HeroStat(
                        label = "五星数",
                        value = "$totalFiveStars",
                        valueColor = FiveStarColor,
                        modifier = Modifier.weight(1f)
                    )
                    HeroStat(
                        label = "平均出金",
                        value = if (totalFiveStars > 0)
                            String.format("%.1f", avgPulls) else "—",
                        valueSuffix = if (totalFiveStars > 0) "抽" else "",
                        modifier = Modifier.weight(1f)
                    )
                    HeroStat(
                        label = "UP率",
                        value = if (charFiveStars > 0)
                            String.format("%.0f", upRate) else "—",
                        valueSuffix = if (charFiveStars > 0) "%" else "",
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                // 运气指数：整行轻量条，彻底避开右侧窄栏的挤压与截断
                if (totalFiveStars > 0) {
                    LuckScoreStrip(
                        score = luckScore,
                        confidenceName = luckConfidence.displayName,
                        verdict = luckVerdict
                    )
                } else {
                    // 空态：没有五星时不渲染 0 分，避免误导为"0 分非酋本酋"
                    Text(
                        text = "暂无运气分析 · 出金后生成",
                        style = MaterialTheme.typography.labelSmall,
                        color = homeTextLow()
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color? = null,
    valueSuffix: String = ""
) {
    val effectiveValueColor = valueColor ?: homeTextHigh()
    Column(
        modifier = modifier
            .clip(WishShapes.xs)
            .background(homeChip())
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = homeTextMid()
        )
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Black,
                color = effectiveValueColor
            )
            if (valueSuffix.isNotEmpty()) {
                Text(
                    text = valueSuffix,
                    style = MaterialTheme.typography.labelSmall,
                    color = effectiveValueColor,
                    modifier = Modifier.padding(bottom = 2.dp)
                )
            }
        }
    }
}

/** 运气指数轻量条：整行「标签 + 细进度条 + 分数」，下方一行结论，不再占据侧栏 */
@Composable
private fun LuckScoreStrip(
    score: Int,
    confidenceName: String,
    verdict: String,
    modifier: Modifier = Modifier
) {
    val animatedScore = remember { Animatable(0f) }
    LaunchedEffect(score) {
        animatedScore.snapTo(0f)
        animatedScore.animateTo(score.toFloat(), tween(1200, easing = FastOutSlowInEasing))
    }

    val gold = wishAccentGold()
    val fraction = (animatedScore.value / 100f).coerceIn(0f, 1f)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "运气指数",
                style = MaterialTheme.typography.labelSmall,
                color = homeTextMid()
            )
            Spacer(modifier = Modifier.width(10.dp))
            // 细进度条：轨道 + 金色渐变填充，长度随分值生长；无扫光、无往复动画
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(5.dp)
                    .clip(RoundedCornerShape(2.5.dp))
                    .background(homeTrack())
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(5.dp)
                        .clip(RoundedCornerShape(2.5.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(gold.copy(alpha = 0.55f), gold)
                            )
                        )
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "${animatedScore.value.toInt()}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Black,
                color = gold
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "$verdict · $confidenceName",
            style = MaterialTheme.typography.labelSmall,
            color = homeTextLow()
        )
    }
}



// ============================ 保底进度网格 ============================

@Composable
private fun PityGridCard(
    label: String,
    poolStats: PoolStats?,
    modifier: Modifier = Modifier
) {
    if (poolStats == null) {
        GlassSurface(
            modifier = modifier,
            shape = WishShapes.md
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = homeTextLow()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "暂无数据",
                    style = MaterialTheme.typography.bodySmall,
                    color = homeTextWeak()
                )
            }
        }
        return
    }

    val isNovice = poolStats.poolType == GachaType.NOVICE.value
    // 新手池：pityCeiling=20 是「池总抽数」，不是五星保底阈值，进度语义为"已抽 X/20"
    // 其他池：进度语义"已垫抽 X/保底上限"
    val pityPercent = (poolStats.currentPity.toFloat() / poolStats.pityCeiling).coerceIn(0f, 1f)
    val pityLeft = poolStats.pityCeiling - poolStats.currentPity
    val progressColor = if (isNovice) {
        noviceProgressColor(poolStats.currentPity, poolStats.pityCeiling)
    } else {
        pityProgressColor(poolStats.currentPity, poolStats.pityCeiling)
    }

    GlassSurface(
        modifier = modifier,
        shape = WishShapes.md
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = homeTextMid()
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    text = "${poolStats.currentPity}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = progressColor
                )
                Text(
                    text = "/${poolStats.pityCeiling}",
                    style = MaterialTheme.typography.labelSmall,
                    color = homeTextLow()
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            // 胶囊形进度条：使用 BoxWithConstraints 显式指定宽度，避免 Surface 内部
            // 约束传播导致 fillMaxWidth(fraction) 失效（进度条永远显示 100%）
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(WishShapes.pill)
                    .background(homeTrack())
            ) {
                Box(
                    modifier = Modifier
                        .width(maxWidth * pityPercent)
                        .height(6.dp)
                        .clip(WishShapes.pill)
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    progressColor.copy(alpha = 0.55f),
                                    progressColor,
                                    progressColor.copy(alpha = 0.9f)
                                )
                            )
                        )
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (isNovice) {
                    // 新手池只有 20 抽：抽满自动关闭，没有五星保底概念
                    if (pityLeft <= 0) "新手池已关闭" else "池剩余 ${pityLeft} 抽（共 ${poolStats.pityCeiling} 抽）"
                } else {
                    "距保底 ${pityLeft} 抽"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (isNovice) {
                    when {
                        pityLeft <= 0 -> homeTextHigh()
                        poolStats.currentPity >= 15 -> if (isWishDark()) Color(0xFF8AB4FF) else Color(0xFF1E4FD8)
                        else -> homeTextHigh()
                    }
                } else {
                    if (poolStats.currentPity >= 60) progressColor
                    else homeTextHigh()
                }
            )
            Spacer(modifier = Modifier.height(4.dp))
            // 本池累计统计（用户在首页即可看到各池的"总抽数 / 五星数"，不用切到统计页）
            val fiveStarColor = FiveStarColor
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "总 ${poolStats.totalPulls} 抽",
                    style = MaterialTheme.typography.labelSmall,
                    color = homeTextMid()
                )
                Text(
                    text = "五星 ${poolStats.fiveStarCount}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = fiveStarColor.copy(alpha = 0.9f)
                )
            }
        }
    }
}

@Composable
private fun pityProgressColor(currentPity: Int, ceiling: Int): Color {
    val remaining = ceiling - currentPity
    return when {
        remaining <= 10 -> wishAccentGold()
        else -> MaterialTheme.colorScheme.primary
    }
}

/**
 * 新手池进度颜色：远距离用星蓝，接近用完用金色。
 */
@Composable
private fun noviceProgressColor(currentPity: Int, ceiling: Int): Color {
    val remaining = if (ceiling <= 0) 0 else ceiling - currentPity
    return when {
        remaining <= 4 -> wishAccentGold()
        else -> MaterialTheme.colorScheme.primary
    }
}

// ============================ 最近五星横滑 ============================

@Composable
private fun RecentFiveStarsRow(
    records: List<GachaRecordEntity>,
    intervals: List<Int>
) {
    val pairs = records.zip(intervals)
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        itemsIndexed(pairs) { index, (record, interval) ->
            RecentFiveStarCard(
                record = record,
                interval = interval,
                playGlow = index == 0
            )
        }
    }
}

@Composable
private fun RecentFiveStarCard(
    record: GachaRecordEntity,
    interval: Int,
    playGlow: Boolean = false
) {
    val glow = rememberFiveStarGlow(play = playGlow)
    GlassSurface(
        modifier = Modifier
            .width(130.dp)
            .drawBehind {
                if (glow > 0f) {
                    drawRoundRect(
                        color = FiveStarColor.copy(alpha = glow),
                        cornerRadius = CornerRadius(18.dp.toPx())
                    )
                }
            },
        shape = WishShapes.md,
        borderStroke = BorderStroke(1.5.dp, FiveStarColor.copy(alpha = 0.4f))
    ) {
        Box {
            Column(modifier = Modifier.padding(start = 12.dp, top = 12.dp, end = 28.dp, bottom = 12.dp)) {
                Text(
                    text = record.itemName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = homeTextHigh(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "距上次 $interval 抽",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = FiveStarColor
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = record.time.substringBefore(" ").ifEmpty { record.time },
                    style = MaterialTheme.typography.labelSmall,
                    color = homeTextLow()
                )
            }
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp),
                shape = WishShapes.xs,
                color = FiveStarColor.copy(alpha = 0.22f)
            ) {
                Text(
                    text = "5",
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    color = FiveStarColor,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

// ============================ 运气拆解 ============================

@Composable
private fun LuckDetailCard(uiState: HomeUiState) {
    // 角色池301和400各自显示单池统计，汇总时两个池都计入
    val stats = listOfNotNull(
        uiState.characterStats,
        uiState.character2Stats,
        uiState.weaponStats,
        uiState.standardStats,
        uiState.noviceStats,
        uiState.chronicledStats
    )
    val totalPulls = stats.sumOf { it.totalPulls }
    val totalFiveStars = stats.sumOf { it.fiveStarCount }
    // 使用计算引擎生成的全局报告数据，禁止在 UI 层自行计算
    val avgPulls = uiState.report?.avgPullsPerFiveStar ?: 0.0
    val worstLuck = uiState.report?.worstLuck ?: 0
    val bestLuck = uiState.report?.bestLuck ?: 0
    val recentInterval = uiState.recentFiveStarIntervals.firstOrNull() ?: 0

    // UP率：仅角色池（301 + 400）统计
    val upFiveStars = (uiState.characterStats?.upFiveStarCount ?: 0) +
            (uiState.character2Stats?.upFiveStarCount ?: 0)
    val charFiveStars = (uiState.characterStats?.fiveStarCount ?: 0) +
            (uiState.character2Stats?.fiveStarCount ?: 0)
    val upRate = if (charFiveStars > 0) upFiveStars.toDouble() / charFiveStars * 100 else 0.0

    val success = wishSuccess()
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = WishShapes.md
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            LuckDetailRow("平均出金", if (totalFiveStars > 0) String.format("%.1f 抽", avgPulls) else "—", wishAccentGold())
            LuckDetailRow("最近五星", if (recentInterval > 0) "$recentInterval 抽" else "—", success)
            LuckDetailRow("最非", if (worstLuck > 0) "$worstLuck 抽" else "—", wishWarning())
            LuckDetailRow("最欧", if (bestLuck > 0) "$bestLuck 抽" else "—", success)
            LuckDetailRow("UP成功率", String.format("%.0f%%", upRate), MaterialTheme.colorScheme.primary)
            LuckDetailRow("总抽数", "$totalPulls", homeTextHigh())
        }
    }
}

@Composable
private fun LuckDetailRow(label: String, value: String, valueColor: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = homeTextLow()
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = valueColor
        )
    }
}

// ============================ 同步 / 登录 ============================

@Composable
private fun SyncSection(
    uiState: HomeUiState,
    viewModel: HomeViewModel,
    navController: NavController
) {
    if (uiState.isLoggedIn) {
        Column(modifier = Modifier.fillMaxWidth()) {
            when (val sync = uiState.syncState) {
                is SyncState.Idle, is SyncState.Success -> {
                    if (sync is SyncState.Success) {
                        Text(
                            text = "上次同步：新增 ${sync.totalNew} 条",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                    Button(
                        onClick = { viewModel.sync() },
                        modifier = Modifier.fillMaxWidth(),
                        shape = WishShapes.lg,
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFE7C877),
                            contentColor = Color(0xFF1A1508)
                        )
                    ) {
                        Text("同步抽卡记录", fontWeight = FontWeight.Bold)
                    }
                }
                is SyncState.Loading -> {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = sync.message,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
                is SyncState.Progress -> {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "正在同步：${sync.currentPool}（${sync.totalRecords} 条）",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = "新增 ${sync.newRecords} 条",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                is SyncState.Error -> {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = sync.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                        OutlinedButton(
                            onClick = { viewModel.sync() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("重试")
                        }
                    }
                }
                is SyncState.RateLimited -> {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "访问过于频繁，请 ${sync.cooldownSeconds} 秒后重试",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                        OutlinedButton(
                            onClick = { viewModel.sync() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("我知道了")
                        }
                    }
                }
            }
        }
    } else {
        GlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = WishShapes.md
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "本地数据",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = homeTextHigh()
                    )
                    Text(
                        text = "UID: ${uiState.uid ?: "未绑定"}（手动导入）",
                        style = MaterialTheme.typography.bodySmall,
                        color = homeTextLow()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = { navController.navigate(Screen.Auth.route) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = WishShapes.lg,
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFE7C877),
                            contentColor = Color(0xFF1A1508)
                        )
                    ) {
                    Text("登录米游社以同步最新数据", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// ============================ 小工具 ============================

@Composable
private fun SectionHeader(title: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(width = 3.dp, height = 14.dp)
                .clip(WishShapes.pill)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            wishAccentGold().copy(alpha = 0.95f),
                            wishAccentGold().copy(alpha = 0.45f)
                        )
                    )
                )
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

// ============================ 运气评语 ============================

@Composable
private fun rememberFiveStarGlow(play: Boolean): Float {
    val reduceMotion = rememberReduceMotion()
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(play, reduceMotion) {
        if (play && !reduceMotion) {
            alpha.snapTo(0f)
            alpha.animateTo(0.25f, tween(200))
            alpha.animateTo(0f, tween(400))
        }
    }
    return alpha.value
}

/**
 * 运气分文案。
 *
 * 语义：运气分 = P(理论概率模型下出金抽数 > 你的抽数) × 100，
 * 即"模型下比你更非的比例"——对比对象是官方概率生成的理想分布，
 * 不是全服/真实玩家数据库。文案因此使用"模型预期"措辞，
 * 避免用户误读为"与全服玩家比"。
 */
private fun luckVerdictText(score: Int): String = when {
    score >= 90 -> "远超模型预期"
    score >= 70 -> "优于模型预期"
    score >= 45 -> "与模型预期相近"
    score >= 25 -> "低于模型预期"
    else -> "远低于模型预期"
}


// ============================ 首页卡片双主题 helpers ============================
// 深色模式：卡片为深色夜空玻璃，文字白系鎏金；
// 浅色模式：卡片为白/近白，文字自动切到深蓝黑 —— 杜绝"白字浮白卡"与整片深蓝大卡。
@Composable
private fun homeTextHigh(): Color =
    if (isWishDark()) Color.White else Color(0xFF17203A)

@Composable
private fun homeTextMid(): Color =
    if (isWishDark()) Color.White.copy(alpha = 0.62f) else Color(0xFF17203A).copy(alpha = 0.68f)

@Composable
private fun homeTextLow(): Color =
    if (isWishDark()) Color.White.copy(alpha = 0.45f) else Color(0xFF17203A).copy(alpha = 0.55f)

@Composable
private fun homeTextWeak(): Color =
    if (isWishDark()) Color.White.copy(alpha = 0.30f) else Color(0xFF17203A).copy(alpha = 0.36f)

@Composable
private fun homeTrack(): Color =
    if (isWishDark()) Color.White.copy(alpha = 0.14f) else Color(0xFF17203A).copy(alpha = 0.12f)

@Composable
private fun homeChip(): Color =
    if (isWishDark()) Color.White.copy(alpha = 0.07f) else Color(0xFF17203A).copy(alpha = 0.05f)

@Composable
private fun homeCardBorder(): Color =
    if (isWishDark()) Color.White.copy(alpha = 0.08f) else Color(0xFF17203A).copy(alpha = 0.10f)

// ==================== 日志导出（已迁出） ====================
// 2026-09-20：ExportLogButton（首页右上角浮动按钮）与 LogExportDialog 弹窗
// 已整体迁至 ui/logexport/LogExport.kt 共享组件 +「设置 → 关于」区块入口。


/**
 * 打开米游社 App 让用户完成安全验证（2026-12 替代内置 WebView 验证）。
 *
 * 背景：极验 v3 的 fullpage 脚本在 WebView 里因 CORS + unload 策略无法初始化，
 * 弹窗必然白屏。与其留一个死掉的入口，不如把用户送到官方 App——
 * 那里验证是原生功能，完成一次即可，之后本应用凭 v2 凭据正常工作。
 *
 * 依次尝试：
 *   1. 米游社 App 的签到页（com.mihoyo.hyperion）
 *   2. 米游社 App 主界面
 *   3. 浏览器打开米游社网页版兜底
 */
private fun openMihoyoApp(context: android.content.Context) {
    val pkg = "com.mihoyo.hyperion"
    val candidates = listOf(
        // 真实启动页（2026-12 用 resolve-activity 实测确认：
        //   包名是 com.mihoyo.hyperion，Activity 是 .splash.SplashActivity）。
        // 之前写成 activity.SplashActivity 导致启动失败，一路兜底到浏览器，
        // 用户看到的是网页版 —— 就是他反馈的「点击跳转到网页」。
        android.content.Intent().apply {
            setClassName(pkg, "com.mihoyo.hyperion.splash.SplashActivity")
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        },
        // 用 PackageManager 取启动 Intent 作为兜底，避免硬编码路径写错
        context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    )
    for (it in candidates) {
        if (it == null) continue
        try {
            context.startActivity(it)
            return
        } catch (_: Exception) {
            // 试下一个
        }
    }
    // 没装米游社 App，或都打不开 → 才用浏览器兜底。
    // 注意：网页版登录态与本应用无关，网页里完成验证对本应用没有帮助，
    // 所以这是最后手段，正常情况下不该走到这里。
    try {
        context.startActivity(
            android.content.Intent(
                android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse("https://user.mihoyo.com/")
            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: Exception) {
        // 彻底打不开就算了，UI 上已有文字说明
    }
}


/**
 * 极验验证页诊断版本（2026-12）。
 *
 * ── 为什么需要 ──────────────────────────────────────────────
 * 前五轮修复都把控制台的 `Permissions policy violation: unload is not allowed`
 * 当成致命错误，据此改了 product 参数 / meta 标签 / 劫持 window.unload /
 * 本地服务器 / 反向代理——全部无效。
 *
 * 用户的质疑点破了问题：米游社官方同样跑在浏览器里却正常，
 * 说明那条警告很可能**不是**致命错误，真正断点在别处。
 * 而我一直没有页面内部的执行轨迹可看。
 *
 * 本页在极验每个节点写 console（App 侧 onConsoleMessage 会落日志），
 * 关键三态：
 *   [DIAG] callback-entered   initGeetest 回调真的进来了 → 组件有救
 *   若停在 init-returned 之后没有 callback-entered → 初始化卡死
 *   若出现 init-threw / error → 拿得到具体异常
 * ──────────────────────────────────────────────────────────────
 */
private const val CAPTCHA_DIAG_HTML = """<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,user-scalable=no">
<style>
html,body{margin:0;padding:0;background:#fff;font-family:sans-serif;height:100%}
#msg{color:#666;font-size:13px;padding:16px;line-height:1.6}
#captcha{width:100%}
</style>
<script>
/* 诊断用：把每个阶段的执行情况写进 console，由 App 侧 onConsoleMessage 收集。
   不修任何东西，只记录。哪行是最后出现的，断点就在哪。 */
(function () {
  function diag(s) {
    try { console.log('[DIAG] ' + s); } catch (e) { }
    try {
      var el = document.getElementById('msg');
      if (el) el.textContent = '[DIAG] ' + s;
    } catch (e) { }
  }
  window.__diag = diag;

  // 全局错误捕获：脚本内部抛的异常如果不 catch，会在这里出现
  window.onerror = function (msg, src, line, col, err) {
    diag('error: ' + msg + ' @' + (src || '?') + ':' + line);
    return false;
  };
  window.addEventListener('unhandledrejection', function (e) {
    diag('promise-reject: ' + (e.reason && e.reason.message ? e.reason.message : e.reason));
  });

  // 探测 unload 是否真的被禁（读 document.featurePolicy 若无则跳过）
  try {
    if (document.featurePolicy && document.featurePolicy.allowsFeature) {
      diag('unload-allowed=' + document.featurePolicy.allowsFeature('unload'));
    } else {
      diag('featurePolicy-api-unavailable');
    }
  } catch (e) { diag('featurePolicy-probe-failed:' + e.message); }
})();
</script>
</head>
<body>
<div id="msg">[DIAG] page-loaded</div>
<div id="captcha"></div>
<script>
/**
 * 直接加载 slide 脚本（不是 fullpage 外壳）。
 * 极验配置里 slide 是 /static/js/slide.7.9.3.js，
 * 而 fullpage.9.2.0 只是整页外壳——外壳里才有 unload 调用。
 * 这里走 slide 路径，看能否绕开。
 */
window.__diag('page-loaded');
(function () {
  var urls = [
    '/proxy/static.geetest.com/static/js/gt.0.5.0.js',
    'https://static.geetest.com/static/js/gt.0.5.0.js'
  ];
  var i = 0;
  function next() {
    if (i >= urls.length) { window.__diag('gt-js-load-failed'); return; }
    var s = document.createElement('script');
    s.src = urls[i++];
    s.onload = function () {
      var ok = (typeof initGeetest === 'function');
      window.__diag('gt-js-loaded initGeetest=' + ok);
      if (ok) startIt();
    };
    s.onerror = function () { window.__diag('gt-js-error ' + s.src); next(); };
    document.head.appendChild(s);
  }
  next();
})();

function startIt() {
  var p = window.__captchaPayload || {};
  if (!p.gt) { window.__diag('no-payload-yet'); return; }
  window.__diag('init-called gt=' + String(p.gt).slice(0, 8));
  try {
    initGeetest({
      gt: p.gt,
      challenge: p.challenge,
      offline: false,
      new_captcha: p.newCaptcha === true,
      // 2026-12 诊断：显式指定 float，避开 fullpage 外壳（unload 就在那里面）
      product: 'float',
      lang: 'zh-cn'
    }, function (captchaObj) {
      window.__diag('callback-entered');
      try {
        captchaObj.appendTo('#captcha');
        window.__diag('append-done');
        captchaObj.onSuccess(function () {
          var v = captchaObj.getValidate();
          window.__diag('success ' + JSON.stringify(v).slice(0, 200));
          if (window.AndroidBridge && window.AndroidBridge.onValidated) {
            window.AndroidBridge.onValidated(JSON.stringify(v));
          }
        });
        captchaObj.onError(function (e) {
          window.__diag('captcha-obj-error ' + JSON.stringify(e).slice(0, 200));
        });
      } catch (e) {
        window.__diag('append-threw: ' + e.message);
      }
    });
    window.__diag('init-returned');
  } catch (e) {
    window.__diag('init-threw: ' + e.message);
  }
}

function startGeetestJson(json) {
  try { window.__captchaPayload = JSON.parse(json); } catch (e) { }
  if (typeof initGeetest === 'function') startIt();
}
</script>
</body>
</html>
"""

/**
 * 极验诊断对话框（2026-12，临时）。
 *
 * 只做一件事：把页面里的执行轨迹通过 console 打到 logcat，
 * 从而定位「白屏到底断在哪」。不尝试修复。
 */
@Composable
private fun CaptchaDialog(
    payloadJson: String,
    onSolved: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val server = remember { com.genshin.gachahelper.auth.CaptchaDiagnosticServer() }
    var status by remember { mutableStateOf("准备中…") }

    DisposableEffect(Unit) {
        onDispose { server.stop() }
    }

    // 参数是异步到手的：页面 onPageFinished 往往先于 uiState.captcha 更新，
    // 那一轮注入会拿到空 payload（日志实证：no-payload-yet）。
    // 这里用 WebView 引用，参数一到就补注入一次。
    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    LaunchedEffect(payloadJson) {
        if (payloadJson.isNotEmpty()) {
            com.genshin.gachahelper.auth.AppLog.i(
                "CaptchaDiag", "inject", "参数到手，注入 startGeetestJson"
            )
            webViewRef.value?.post {
                webViewRef.value?.evaluateJavascript(
                    "startGeetestJson('$payloadJson')", null
                )
            }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color.White,
            modifier = Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.9f)
        ) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("安全验证", fontWeight = FontWeight.Bold, color = Color(0xFF333333))
                    Text(
                        "关闭",
                        color = Color(0xFF999999),
                        modifier = Modifier
                            .clip(WishShapes.pill)
                            .clickable { onDismiss() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Text(
                    text = "米游社风控校验，请按提示完成",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF888888),
                    modifier = Modifier.padding(vertical = 4.dp)
                )
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            webViewRef.value = this
                            @SuppressLint("SetJavaScriptEnabled")
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.mixedContentMode =
                                android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                            settings.userAgentString = CAPTCHA_UA
                            settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE

                            // 验证成功后页面回调到这里，交给 ViewModel 提交
                            addJavascriptInterface(
                                object : Any() {
                                    @JavascriptInterface
                                    fun onValidated(json: String) {
                                        com.genshin.gachahelper.auth.AppLog.i(
                                            "CaptchaDiag", "onValidated",
                                            "拿到三元组: ${json.take(160)}"
                                        )
                                        // 切回主线程再刷新 Compose 状态
                                        android.os.Handler(
                                            android.os.Looper.getMainLooper()
                                        ).post { onSolved(json) }
                                    }
                                },
                                "AndroidBridge"
                            )

                            // 捕获 console —— 诊断的全部信息都从这里来
                            webChromeClient = object : android.webkit.WebChromeClient() {
                                override fun onConsoleMessage(
                                    m: android.webkit.ConsoleMessage?
                                ): Boolean {
                                    m ?: return true
                                    val line = m.message()
                                    com.genshin.gachahelper.auth.AppLog.i(
                                        "CaptchaDiag", "console", line
                                    )
                                    // 把 DIAG 行同步到弹窗标题下，方便当场看到
                                    if (line.contains("[DIAG]")) {
                                        status = line.substringAfter("[DIAG]").trim()
                                    }
                                    return true
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(v: WebView?, url: String?) {
                                    com.genshin.gachahelper.auth.AppLog.i(
                                        "CaptchaDiag", "pageFinished", "url=$url"
                                    )
                                    // 注入统一由外层 LaunchedEffect(payloadJson) 负责：
                                    // onPageFinished 往往早于参数到手，在这里注入会拿到空值
                                    // （日志实证：旧实现每轮都走到「没有验证参数」分支）。
                                    com.genshin.gachahelper.auth.AppLog.i(
                                        "CaptchaDiag", "pageFinished",
                                        "页面就绪，等待参数注入"
                                    )
                                }

                                override fun onReceivedError(
                                    v: WebView?,
                                    req: android.webkit.WebResourceRequest?,
                                    err: android.webkit.WebResourceError?
                                ) {
                                    com.genshin.gachahelper.auth.AppLog.w(
                                        "CaptchaDiag", "resourceError",
                                        "url=${req?.url} desc=${err?.description}"
                                    )
                                }

                                // 2026-12 移除：这里曾把极验的 http 请求重写到本地代理，
                                // 但返回的是**空响应体**——极验拿到空数据后卡在
                                // gettype.php 这一步，回调永远不触发（日志实证：
                                // init-returned 之后只剩 rewrite，再无 callback-entered）。
                                // 这个空响应是我自己加的障碍，不是极验的问题。
                            }

                            val url = server.start(CAPTCHA_DIAG_HTML)
                            if (url != null) {
                                loadUrl(url)
                            } else {
                                status = "本地服务器启动失败"
                            }
                        }
                    }
                )
            }
        }
    }
}

/**
 * 诊断用 UA：去掉 "; wv)" 标记。
 * Android WebView 默认 UA 带 wv 会被极验识别为嵌入式环境并降级。
 */
private const val CAPTCHA_UA =
    "Mozilla/5.0 (Linux; Android 13; SM-S9180 Build/TP1A.220624.014) " +
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/108.0.5359.128 Mobile Safari/537.36"
