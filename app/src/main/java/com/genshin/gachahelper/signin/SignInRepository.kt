package com.genshin.gachahelper.signin

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.genshin.gachahelper.auth.ApiResult
import com.genshin.gachahelper.auth.AppLog
import com.genshin.gachahelper.auth.AuthRepository
import com.genshin.gachahelper.auth.MihoyoApiService
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val Context.signInDataStore by preferencesDataStore(name = "signin_store")

/**
 * 自动签到单次执行后的状态。
 *
 * 产品语义：自动签到 = 每日签到保障（每天成功一次即可），不是定时签到。
 */
enum class AutoState {
    /** 本轮处理结束：成功签到 / 今日已签到 / 普通业务失败（无需立即重试） */
    DONE,

    /** 网络等瞬时失败：交由 WorkManager 退避重试（自动签到开关保持开启） */
    RETRY,

    /** 登录失效 / 账号与绑定 UID 不一致：自动签到已暂停，等待用户处理 */
    PAUSED
}

/** 自动签到单次执行结果 */
data class AutoSignInResult(
    val message: String,
    val state: AutoState,

    /**
     * 是否需要弹系统通知。
     * 默认 true；「今日已签到」这类非进展性提示置 false，
     * 避免 App 每次打开/回前台补偿时反复打扰用户。
     */
    val notifyUser: Boolean = true
)

/**
 * 每日签到仓库
 *
 * 职责：
 * 1. 持久化「每日自动签到」开关与开启时绑定的账号 UID（DataStore）
 * 2. 通过 WorkManager 注册 24h 宽松周期任务：任务执行时检查「今天是否已签到」，
 *    未签到则尝试签到；不要求任何固定时刻（不再使用 08:00 精确调度）
 * 3. App 启动 / 回到前台 / 设备重启时补偿：开关开启且今日未签到 → 立即补签，
 *    同时确保后台周期任务在队列中
 * 4. 失败分级：网络瞬时失败由 WorkManager 退避重试；登录失效或切换账号
 *    则暂停自动签到（取消周期任务）并提示用户处理
 */
@Singleton
class SignInRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val authRepository: AuthRepository,
    private val signInApi: SignInApi,
    private val mihoyoApi: MihoyoApiService,
    private val workManager: WorkManager
) {
    companion object {
        private val KEY_ENABLED = booleanPreferencesKey("daily_signin_enabled")

        /** 记录开启自动签到时的账号 uid，切换账号时防止给错误账号签到 */
        private val KEY_UID = stringPreferencesKey("daily_signin_uid")

        private const val UNIQUE_WORK_NAME = "daily_signin_work"

        private const val SIGN_CHANNEL_ID = "daily_signin"
        private const val NOTIFICATION_ID = 10086

        /** 后台周期任务间隔：24h。不要求精确执行时刻，系统自行安排当天运行时机 */
        private const val PERIODIC_INTERVAL_HOURS = 24L

        /** 登录失效等会话错误返回码（与全项目 GachaResponseParser 判定口径一致） */
        private const val CODE_SESSION_INVALID = -100

        /** 补偿入口防抖间隔，避免 Activity 频繁回前台时发起多余请求 */
        private const val COMPENSATE_THROTTLE_MS = 30_000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lastCompensateAt = AtomicLong(0)

    private val _lastResult = MutableStateFlow<String?>(null)

    /** 最近一次签到结果提示（手动/自动共用） */
    val lastResult: MutableStateFlow<String?> = _lastResult

    /** 自动签到开关 */
    val enabledFlow: Flow<Boolean> = context.signInDataStore.data
        .map { it[KEY_ENABLED] ?: false }

    suspend fun isEnabled(): Boolean =
        context.signInDataStore.data.first()[KEY_ENABLED] ?: false

    // ------------------------------------------------------------------
    // 开关与调度
    // ------------------------------------------------------------------

    /**
     * 设置自动签到开关。
     *
     * 开启：绑定当前 UID → 注册 24h 周期后台任务 → 立即获得一次签到机会
     * （今日未签到则补签）；关闭：取消周期任务。
     */
    fun setEnabled(enabled: Boolean) {
        scope.launch {
            context.signInDataStore.edit { prefs ->
                prefs[KEY_ENABLED] = enabled
                if (enabled) {
                    prefs[KEY_UID] = authRepository.getUid() ?: ""
                }
            }
            ensureChannel()
            if (enabled) {
                if (authRepository.isLoggedIn()) {
                    ensureScheduled()
                    val r = performAutoSignIn()
                    // 尊重 performAutoSignIn 的口径：只有"进展性结果"才弹系统通知，
                    // "今日已签到"仅作页面内提示（用户此刻就在 App 里，不必再打扰）。
                    publish(r.message, notifyUser = r.notifyUser)
                } else {
                    cancelScheduled()
                    cancelNotification()
                    // 未登录不弹系统通知，仅在页面内提示；登录后会自动恢复签到
                    publish("请先登录米游社账号，登录后自动签到会自动生效", notifyUser = false)
                }
            } else {
                cancelScheduled()
                publish("已关闭每日自动签到")
            }
        }
    }

    /**
     * App 启动 / 回到前台 / 设备重启后的补偿入口。
     *
     * 幂等：先检查开关与今日签到状态，今日已签到不会重复请求签到；
     * 带 30s 防抖避免高频触发。校验未通过（未登录 / 账号不匹配）会暂停并提示。
     */
    fun onLaunchOrBoot() {
        val now = System.currentTimeMillis()
        if (now - lastCompensateAt.get() < COMPENSATE_THROTTLE_MS) return
        lastCompensateAt.set(now)
        scope.launch { checkAndRestore() }
    }

    /** 取消周期签到任务（暂停场景使用） */
    private fun cancelScheduled() {
        workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
    }

    /**
     * 清除已展示的签到通知。
     * 未登录暂停 / 退出登录时调用，避免旧通知长期挂在通知栏里继续打扰用户。
     */
    fun cancelNotification() {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
    }

    /**
     * 退出登录：关闭自动签到开关、取消周期任务、清除已展示的通知与页面提示。
     *
     * 退出后不应再有任何签到相关行为与通知（下次登录需用户重新开启自动签到）。
     */
    fun onLogout() {
        scope.launch {
            try {
                context.signInDataStore.edit { prefs ->
                    prefs[KEY_ENABLED] = false
                    prefs[KEY_UID] = ""
                }
                cancelScheduled()
                cancelNotification()
                _lastResult.value = null
            } catch (_: Exception) {
                // 登出流程不因签到侧异常中断
            }
        }
    }

    /**
     * 注册 24h 周期签到任务（宽松执行，不绑定固定时刻）。
     *
     * ── 2026-12-06 修复 ──────────────────────────────────────────
     * 两个问题叠在一起导致这个任务长期形同虚设：
     *  1. `ExistingPeriodicWorkPolicy.REPLACE`：每次 [ensureScheduled] 都取消重建，
     *     而它在「App 启动 / 回前台 / 开关变化 / 每次到点」都会被调用——
     *     周期任务被反复重置，永远攒不满 24h，实际上从没跑到过。
     *     改用 `KEEP`：已存在就保留原排程，不重置计时。
     *  2. `NetworkType.CONNECTED` 约束：`dumpsys jobscheduler` 里本 uid 长期是
     *     `Network: 105 (blocked=...)`，任务被网络约束挡住迟迟不满足条件。
     *     签到本身会处理网络失败（AutoState.RETRY），不需要靠约束预筛。
     *     去掉约束后任务到点就执行，失败交给退避重试。
     *
     * 注：真正准点干活的是 [ScheduledTaskManager] 的 01:00 / 13:00 精确闹钟，
     * 本周期任务是「兜底」，负责在闹钟被 ROM 清掉时仍能补一次。
     */
    private fun ensureScheduled() {
        val request = PeriodicWorkRequestBuilder<DailySignInWorker>(
            PERIODIC_INTERVAL_HOURS, TimeUnit.HOURS
        )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        workManager.enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
        AppLog.i(
            "SignIn", "ensureScheduled",
            "已注册 24h 周期签到任务 unique=$UNIQUE_WORK_NAME interval=${PERIODIC_INTERVAL_HOURS}h"
        )
    }

    /**
     * 补偿检查：开关开 → 校验登录态 → 确保周期任务在队列 →
     * 今日未签到则立即补签。
     */
    private suspend fun checkAndRestore() {
        if (!isEnabled()) return
        if (!authRepository.isLoggedIn()) {
            // 未登录：取消周期任务 + 清掉遗留的签到通知，只做页面内提示，
            // 不再每次打开 App 都弹系统通知（历史问题：每次启动/回前台都打扰用户）
            cancelScheduled()
            cancelNotification()
            publish("自动签到已暂停：未登录，请先登录米游社账号", notifyUser = false)
            return
        }
        val uid = authRepository.getUid()
        val region = authRepository.getServer()
        if (uid.isNullOrBlank() || region.isNullOrBlank()) {
            cancelScheduled()
            cancelNotification()
            publish("自动签到已暂停：缺少游戏账号信息(uid/region)，请重新登录", notifyUser = false)
            return
        }
        ensureScheduled()
        val r = performAutoSignIn()
        // 前台补偿一律只写页面内提示：用户此刻就在 App 里，结果已可见，无需再弹系统通知；
        // 系统通知只保留给「主动开启自动签到」「手动签到」这类需要告知结果的动作用户。
        publish(r.message, notifyUser = false)
    }

    // ------------------------------------------------------------------
    // 自动签到执行
    // ------------------------------------------------------------------

    /**
     * 自动签到一次（供 Worker / 补偿 / 开启瞬间共用）。
     *
     * 内部完成：开关检查 → 登录态检查 → 绑定 UID 校验 →
     * 今日状态查询（已签到不重复请求）→ 签到 → 失败分级。
     */
    suspend fun performAutoSignIn(): AutoSignInResult {
        AppLog.i("SignIn", "performAutoSignIn", "开始")
        if (!isEnabled()) {
            AppLog.i("SignIn", "performAutoSignIn", "开关关闭，跳过")
            return AutoSignInResult("自动签到已关闭", AutoState.DONE)
        }
        // 1. 登录态
        if (!authRepository.isLoggedIn()) {
            cancelScheduled()
            return AutoSignInResult(
                "自动签到已暂停：未登录，请重新登录米游社账号",
                AutoState.PAUSED
            )
        }
        val uid = authRepository.getUid()
        val region = authRepository.getServer()
        if (uid.isNullOrBlank() || region.isNullOrBlank()) {
            cancelScheduled()
            return AutoSignInResult(
                "自动签到已暂停：缺少游戏账号信息(uid/region)，请重新登录",
                AutoState.PAUSED
            )
        }
        // 2. 绑定 UID 校验：防止切换账号后给新账号签到
        val bindMsg = checkBinding(uid)
        if (bindMsg != null) {
            cancelScheduled()
            return AutoSignInResult(bindMsg, AutoState.PAUSED)
        }

        // 2.5 凭据自愈：2026-11-20 后只认 v2 token，老凭据先换一次
        ensureV2Credentials()

        // 3. 查询今日状态：已签到直接结束，不重复发签到请求
        when (val info = signInApi.getSignInfo(uid, region)) {
            is ApiResult.Success -> {
                if (info.data.isSign) {
                    return AutoSignInResult(
                        "今日已签到（UID $uid 本月累计 ${info.data.totalSignDay} 天）",
                        AutoState.DONE,
                        notifyUser = false
                    )
                }
            }
            is ApiResult.Error -> {
                // 状态查询失败不阻塞，直接尝试签到（retcode=-100 会在 sign 阶段统一拦截）
            }
        }

        // 4. 执行签到
        return when (val result = signInApi.sign(uid, region)) {
            is ApiResult.Success -> {
                val r = result.data
                when {
                    r.alreadySigned -> AutoSignInResult(
                        "今日已签到（UID $uid）" +
                            (r.message.takeIf { it.isNotBlank() }?.let { "：$it" } ?: ""),
                        AutoState.DONE,
                        notifyUser = false
                    )
                    r.isRisk -> AutoSignInResult(
                        "签到触发风控校验，请打开米游社 App 手动签到（UID $uid）",
                        AutoState.DONE
                    )
                    else -> AutoSignInResult("签到成功（UID $uid）：${r.message}", AutoState.DONE)
                }
            }
            is ApiResult.Error -> {
                // -100 可能是凭据过期：换一次 v2 再重试一次，仍失败才判定失效
                if (result.code == CODE_SESSION_INVALID && refreshV2Credentials()) {
                    when (val retry = signInApi.sign(uid, region)) {
                        is ApiResult.Success -> {
                            val r = retry.data
                            when {
                                r.alreadySigned -> AutoSignInResult(
                                    "今日已签到（UID $uid）", AutoState.DONE, notifyUser = false
                                )
                                r.isRisk -> AutoSignInResult(
                                    "签到触发风控校验，请打开米游社 App 手动签到（UID $uid）",
                                    AutoState.DONE
                                )
                                else -> AutoSignInResult(
                                    "签到成功（UID $uid）：${r.message}", AutoState.DONE
                                )
                            }
                        }
                        is ApiResult.Error -> classifyAutoError(retry, uid)
                    }
                } else {
                    classifyAutoError(result, uid)
                }
            }
        }
    }

    /**
     * 校验 / 迁移绑定 UID。
     * @return null 表示校验通过；非 null 为暂停原因文案（需取消周期任务并提示用户）。
     */
    private suspend fun checkBinding(currentUid: String): String? {
        val bound = context.signInDataStore.data.first()[KEY_UID]
        if (bound.isNullOrBlank()) {
            // 旧版本开启时未绑定 UID → 以当前账号补绑定（兼容迁移）
            context.signInDataStore.edit { it[KEY_UID] = currentUid }
            return null
        }
        if (bound != currentUid) {
            return "自动签到已暂停：当前账号(UID $currentUid)与开启时绑定的账号(UID $bound)不一致，" +
                "已停止自动签到，请确认账号或重新开启自动签到"
        }
        return null
    }

    /**
     * 用已存的 stoken 重新换一套 v2 凭据（无需用户重新扫码）。
     *
     * 2026-11-20 米游社改版后，改版前签发的 v1 token 打 luna / binding 一律 -100。
     * 老用户从旧版本升级上来时，DataStore 里存的还是 v1，签到必然失败；
     * 此时不该直接甩一句「请重新登录」——只要 stoken 还在，就能走
     * ma-cn-session/app/exchange 换到新的 v2 cookie_token / ltoken，
     * 换完写回 DataStore，签到链路自动恢复。
     *
     * @return true 表示已换到并写回新的 v2 凭据
     */
    private suspend fun refreshV2Credentials(): Boolean {
        val stoken = authRepository.getStoken()?.takeIf { it.isNotBlank() } ?: run {
            AppLog.w("SignIn", "refreshV2", "缺 stoken，无法自愈")
            return false
        }
        val mid = authRepository.getMid()?.takeIf { it.isNotBlank() } ?: run {
            AppLog.w("SignIn", "refreshV2", "缺 mid，无法自愈（v2 换票必须带 mid）")
            return false
        }
        val ltuid = authRepository.getLtuid()?.takeIf { it.isNotBlank() } ?: run {
            AppLog.w("SignIn", "refreshV2", "缺 ltuid，无法自愈")
            return false
        }

        val newCookieToken = when (
            val r = mihoyoApi.exchangeTokenByStoken(stoken, mid, MihoyoApiService.DST_COOKIE_TOKEN)
        ) {
            is ApiResult.Success -> r.data
            is ApiResult.Error -> return false
        }
        val newLtoken = when (
            val r = mihoyoApi.exchangeTokenByStoken(stoken, mid, MihoyoApiService.DST_LTOKEN)
        ) {
            is ApiResult.Success -> r.data
            is ApiResult.Error -> return false
        }
        authRepository.saveLoginCredentials(
            stoken = stoken,
            ltuid = ltuid,
            mid = mid,
            cookieToken = newCookieToken,
            ltoken = newLtoken
        )
        AppLog.i(
            "SignIn", "refreshV2",
            "已换到 v2 凭据 ct=${newCookieToken.take(10)}... lt=${newLtoken.take(10)}..."
        )
        return true
    }

    /**
     * 凭据自愈：存的不是 v2 就先换一次。
     *
     * 只在「当前凭据不是 v2」或「签到报 -100」时调用，正常情况零额外请求。
     */
    private suspend fun ensureV2Credentials(): Boolean {
        if (authRepository.hasV2Credentials()) return true
        return refreshV2Credentials()
    }

    /** 自动签到失败分级（仅自动流程使用：可暂停 / 可重试 / 普通失败） */
    private fun classifyAutoError(err: ApiResult.Error, uid: String): AutoSignInResult {
        val detail = err.message +
            (err.step.takeIf { it.isNotBlank() }?.let { " [$it]" } ?: "")
        // 登录 / 会话失效 → 暂停自动签到并提示重新登录
        if (err.code == CODE_SESSION_INVALID) {
            cancelScheduled()
            return AutoSignInResult(
                "签到失败（UID $uid）：$detail；登录已失效，自动签到已暂停，请重新登录",
                AutoState.PAUSED
            )
        }
        // 网络等瞬时错误 → 交给 WorkManager 退避重试（开关保持开启）
        if (err.code < 0) {
            return AutoSignInResult(
                "签到失败（UID $uid）：$detail，稍后自动重试",
                AutoState.RETRY
            )
        }
        // 普通业务失败 → 保留开关，等下次周期 / 补偿机会再尝试
        return AutoSignInResult("签到失败（UID $uid）：$detail", AutoState.DONE)
    }

    /**
     * 手动立即签到（供设置页按钮调用）。
     * 明确针对当前登录账号，不校验绑定 UID，也不影响后台周期任务。
     */
    suspend fun performManualSignIn(): String {
        val message = manualSignInOnce()
        _lastResult.value = message
        // 「今日已签到」只作为页面内的即时反馈，不再弹系统通知；
        // 未登录 / 缺少账号信息同样只做页面内提示（不发通知，避免无意义的打扰）；
        // 真正签到成功 / 失败等进展性结果仍保留系统通知。
        val silent = message.startsWith("今日已签到") ||
            message.startsWith("未登录") ||
            message.startsWith("缺少游戏账号信息")
        if (!silent) {
            notify(message)
        }
        return message
    }

    private suspend fun manualSignInOnce(): String {
        if (!authRepository.isLoggedIn()) {
            return "未登录，请先登录米游社账号"
        }
        val uid = authRepository.getUid()
        val region = authRepository.getServer()
        if (uid.isNullOrBlank() || region.isNullOrBlank()) {
            return "缺少游戏账号信息(uid/region)，请重新登录"
        }
        // 凭据自愈：老用户升级上来存的是 v1 token，先换 v2 再打接口
        ensureV2Credentials()

        when (val info = signInApi.getSignInfo(uid, region)) {
            is ApiResult.Success -> {
                if (info.data.isSign) {
                    return "今日已签到（UID $uid 本月累计 ${info.data.totalSignDay} 天）"
                }
            }
            is ApiResult.Error -> Unit
        }
        return when (val result = signInApi.sign(uid, region)) {
            is ApiResult.Success -> {
                val r = result.data
                when {
                    r.alreadySigned -> "今日已签到（UID $uid）" +
                        (r.message.takeIf { it.isNotBlank() }?.let { "：$it" } ?: "")
                    r.isRisk -> "签到触发风控校验，请打开米游社 App 手动签到（UID $uid）"
                    else -> "签到成功（UID $uid）：${r.message}"
                }
            }
            is ApiResult.Error -> {
                val err = result
                "签到失败（UID $uid）：${err.message}" +
                    (err.step.takeIf { it.isNotBlank() }?.let { " [${it}]" } ?: "")
            }
        }
    }

    // ------------------------------------------------------------------
    // 结果展示与通知
    // ------------------------------------------------------------------

    private fun publish(message: String, notifyUser: Boolean = true) {
        _lastResult.value = message
        if (notifyUser) notify(message)
    }

    /**
     * 后台 Worker 专用：签到完成后按结果决定是否补发系统通知。
     *
     * 2026-09-24 修复：此前 [DailySignInWorker] 拿到 [performAutoSignIn] 的结果后直接返回，
     * 从不发通知——后台自动签到全程静默，用户以为"自动签到没生效 / 没收到通知"。
     * 与前台补偿（[checkAndRestore] 一律 notifyUser=false，因为用户就在 App 里看得到）
     * 区分开：后台是"用户不在场"场景，进展性结果必须靠系统通知触达。
     * 今日已签到（notifyUser=false）与网络重试（RETRY）不打扰用户。
     */
    fun publishAutoResult(result: AutoSignInResult) {
        if (result.state == AutoState.RETRY) return
        if (result.notifyUser) notify(result.message)
    }

    /** 创建签到通知渠道（幂等） */
    fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            SIGN_CHANNEL_ID,
            "每日签到",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "米游社每日自动签到结果"
        }
        manager.createNotificationChannel(channel)
    }

    private fun notify(message: String) {
        // Android 12 及以下不存在 POST_NOTIFICATIONS 运行时权限，系统默认允许通知；
        // 若按 13+ 口径硬查该权限字符串会误判为「未授权」，导致所有通知静默。
        val permissionGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        if (!permissionGranted) return

        ensureChannel()
        val notification = NotificationCompat.Builder(context, SIGN_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("每日签到")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context)
                .notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // 无通知权限时静默失败，不影响签到逻辑
        }
    }
}
