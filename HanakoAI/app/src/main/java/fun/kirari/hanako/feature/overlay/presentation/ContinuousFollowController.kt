package `fun`.kirari.hanako.feature.overlay.presentation

import android.os.SystemClock
import `fun`.kirari.hanako.core.debug.AppDebugLogStore
import `fun`.kirari.hanako.feature.overlay.state.OverlayUiState
import `fun`.kirari.hanako.platform.capture.projection.ProjectionSessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 连续跟题模式。
 *
 * 开启后持续低频采样屏幕（24×32 亮度网格，不建 Bitmap）：
 * 1. 画面没有变化 → 保持等待，不发起任何识别；
 * 2. 画面发生变化 → 等它稳定 SETTLE_MS，确认不是动画/滚动中的中间态；
 * 3. 稳定后自动触发一次全屏识别；
 * 4. 识别结束进入冷却，把结果气泡本身并入新基准，等你翻到下一题。
 *
 * 只比较正文区域（跳过顶部状态栏/标题与底部进度条），避免时钟数字跳动产生噪声，
 * 也让“两道版式相同、只换了题干”的翻页能被判出来。
 */
internal class ContinuousFollowController(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<OverlayUiState>,
    private val triggerCapture: () -> Unit
) {
    private val tag = "HanakoContinuous"
    private var job: Job? = null

    val isRunning: Boolean
        get() = job?.isActive == true

    fun start() {
        if (isRunning) return
        job = scope.launch(Dispatchers.Default) {
            AppDebugLogStore.i(tag, "continuous start sample=${SAMPLE_INTERVAL_MS}ms settle=${SETTLE_MS}ms")
            var last = ProjectionSessionManager.sampleLumaGrid()
            var changedAt = 0L
            var armed = false
            var cooldownUntil = SystemClock.elapsedRealtime() + START_GRACE_MS
            var workingSeen = false
            var pendingGrid: IntArray? = null
            var processedGrid: IntArray? = null

            // 开启时如果屏幕上已经有题，先认一次；没有题会被模型判成 NONE，然后回到等待
            delay(START_PROBE_DELAY_MS)
            if (!uiState.value.working) {
                AppDebugLogStore.i(tag, "continuous initial probe")
                triggerCapture()
                workingSeen = true
            }

            while (isActive) {
                delay(SAMPLE_INTERVAL_MS)
                val state = uiState.value
                if (state.working) {
                    workingSeen = true
                    continue
                }
                val now = SystemClock.elapsedRealtime()
                if (workingSeen) {
                    workingSeen = false
                    val current = ProjectionSessionManager.sampleLumaGrid()
                    last = current
                    armed = false
                    cooldownUntil = now + COOLDOWN_AFTER_RESULT_MS
                    val base = processedGrid
                    if (current != null && base != null && diffRatio(base, current) >= CHANGE_RATIO) {
                        // 处理期间题目已经翻页：把当前画面当成一次新变化，冷却结束后自动补答
                        changedAt = now
                        armed = true
                        pendingGrid = current
                        AppDebugLogStore.i(tag, "continuous page advanced while working, rearm")
                    }
                    AppDebugLogStore.i(tag, "continuous result done, cooldown=${COOLDOWN_AFTER_RESULT_MS}ms")
                    continue
                }
                val grid = ProjectionSessionManager.sampleLumaGrid()
                if (grid == null) continue
                val previous = last
                if (previous == null) {
                    last = grid
                    continue
                }
                val ratio = diffRatio(previous, grid)
                if (ratio >= CHANGE_RATIO) {
                    if (!armed) {
                        AppDebugLogStore.i(tag, "continuous change detected ratio=$ratio")
                    }
                    changedAt = now
                    armed = true
                    pendingGrid = grid
                } else if (armed && now - changedAt >= SETTLE_MS && now >= cooldownUntil) {
                    armed = false
                    processedGrid = pendingGrid ?: grid
                    AppDebugLogStore.i(tag, "continuous trigger settled=${now - changedAt}ms")
                    triggerCapture()
                    workingSeen = true
                }
                last = grid
            }
        }
        job?.invokeOnCompletion {
            AppDebugLogStore.i(tag, "continuous stopped")
        }
    }

    fun stop() {
        if (!isRunning) return
        AppDebugLogStore.i(tag, "continuous stop requested")
        job?.cancel()
        job = null
    }

    /** 只统计正文区域：跳过顶部 3 行（状态栏/标题/倒计时）与底部 3 行（进度条）。 */
    private fun diffRatio(a: IntArray, b: IntArray): Float {
        if (a.size != b.size || a.size != COLS * ROWS) return 0f
        var changed = 0
        var total = 0
        for (row in CONTENT_ROW_FROM until CONTENT_ROW_TO) {
            val base = row * COLS
            for (col in 0 until COLS) {
                val delta = a[base + col] - b[base + col]
                if (delta > DELTA_THRESHOLD || delta < -DELTA_THRESHOLD) changed++
                total++
            }
        }
        return if (total == 0) 0f else changed.toFloat() / total
    }

    companion object {
        private const val COLS = 24
        private const val ROWS = 32
        private const val CONTENT_ROW_FROM = 3
        private const val CONTENT_ROW_TO = 29
        private const val SAMPLE_INTERVAL_MS = 350L
        private const val SETTLE_MS = 900L
        private const val CHANGE_RATIO = 0.015f
        private const val DELTA_THRESHOLD = 18
        private const val COOLDOWN_AFTER_RESULT_MS = 2500L
        private const val START_PROBE_DELAY_MS = 700L
        private const val START_GRACE_MS = 1500L
    }
}