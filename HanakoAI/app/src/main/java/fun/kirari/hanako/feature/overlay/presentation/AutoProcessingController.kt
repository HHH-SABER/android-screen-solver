package `fun`.kirari.hanako.feature.overlay.presentation

import `fun`.kirari.hanako.feature.overlay.state.AutoRunState
import `fun`.kirari.hanako.platform.capture.CaptureLaunchMode
import `fun`.kirari.hanako.feature.overlay.state.OverlaySheetMode
import `fun`.kirari.hanako.feature.overlay.state.OverlayUiState

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import `fun`.kirari.hanako.feature.overlay.state.BubbleEvent
import `fun`.kirari.hanako.feature.overlay.state.BubbleState
import `fun`.kirari.hanako.feature.overlay.state.BubbleStateMachine
import `fun`.kirari.hanako.platform.capture.ScreenCaptureManager
import `fun`.kirari.hanako.core.model.AutomationActionType
import `fun`.kirari.hanako.core.model.ProcessingResult
import `fun`.kirari.hanako.core.model.loadHistoryBitmaps
import `fun`.kirari.hanako.core.debug.AppDebugLogStore
import `fun`.kirari.hanako.solve.application.SolveOperations
import `fun`.kirari.hanako.solve.application.SolveTaskHandle
import `fun`.kirari.hanako.solve.application.SolveTaskSnapshot
import `fun`.kirari.hanako.solve.model.WorkflowTaskStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class AutoProcessingController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<OverlayUiState>,
    private val solveOperations: SolveOperations,
    private val bubbleStateMachine: BubbleStateMachine
) {
    private val tag = "HanakoAutoProcessing"
    private var activeJob: Job? = null
    private var activeWorkflowTaskId: String? = null
    private var activeWorkflowObservation: Job? = null
    private var activeWorkflowBitmap: Bitmap? = null
    private var continuousRetryStreak = 0

    fun processFullScreen() {
        AppDebugLogStore.i(tag, "processFullScreen start launchMode=${uiState.value.launchMode}")
        activeJob?.cancel()
        val job = scope.launch {
            uiState.update {
                it.copy(
                    liveOcrText = "",
                    liveAnswerText = "",
                    result = null,
                    error = null,
                    working = true,
                    sheetVisible = false,
                    autoRunState = AutoRunState.RUNNING,
                    autoCopiedLabel = null,
                    pendingVibrationLetters = null
                )
            }
            bubbleStateMachine.dispatch(BubbleEvent.StartProcessing)

            runCatching {
                withContext(Dispatchers.IO) {
                    ScreenCaptureManager.captureLatestBitmap(appContext, uiState.value.settings.screenCaptureMethod)
                }
            }.onSuccess { bitmap ->
                AppDebugLogStore.i(tag, "processFullScreen capture success width=${bitmap.width} height=${bitmap.height}")
                processBitmapsNow(listOf(bitmap))
            }.onFailure { error ->
                if (error is CancellationException) {
                    AppDebugLogStore.i(tag, "processFullScreen cancelled")
                    return@onFailure
                }
                AppDebugLogStore.e(tag, "processFullScreen failed", error)
                uiState.update {
                    it.copy(
                        working = false,
                        autoRunState = AutoRunState.IDLE,
                        pendingVibrationLetters = null,
                        error = error.message ?: "截屏失败"
                    )
                }
                bubbleStateMachine.forceState(BubbleState.Idle)
            }
        }
        activeJob = job
        job.invokeOnCompletion {
            if (activeJob === job) activeJob = null
        }
    }

    fun processBitmaps(bitmaps: List<Bitmap>) {
        activeJob?.cancel()
        val job = scope.launch {
            processBitmapsNow(bitmaps)
        }
        activeJob = job
        job.invokeOnCompletion {
            if (activeJob === job) activeJob = null
        }
    }

    fun cancelActiveProcessing() {
        AppDebugLogStore.i(tag, "cancelActiveProcessing")
        activeJob?.cancel()
        activeJob = null
        activeWorkflowTaskId?.let(solveOperations::cancelTask)
        activeWorkflowTaskId = null
        activeWorkflowObservation?.cancel()
        activeWorkflowObservation = null
        activeWorkflowBitmap = null
        uiState.update {
            it.copy(
                working = false,
                autoRunState = AutoRunState.IDLE,
                autoCopiedLabel = null,
                pendingVibrationLetters = null,
                error = null
            )
        }
        bubbleStateMachine.dispatch(BubbleEvent.CancelProcessing)
        if (bubbleStateMachine.currentState !is BubbleState.Idle) {
            bubbleStateMachine.forceState(BubbleState.Idle)
        }
    }

    private suspend fun processBitmapsNow(bitmaps: List<Bitmap>) {
        val state = uiState.value
        val firstBitmap = bitmaps.firstOrNull() ?: return
        AppDebugLogStore.i(tag, "processBitmaps start route=${state.settings.processingRoute} bitmapCount=${bitmaps.size}")
        val handle = runCatching {
            solveOperations.startAutomation(state.settings, bitmaps)
        }.getOrElse { error ->
            uiState.update { it.copy(working = false, autoRunState = AutoRunState.IDLE, error = error.message) }
            bubbleStateMachine.forceState(BubbleState.Idle)
            return
        }
        observeWorkflow(handle, firstBitmap)
    }

    private fun observeWorkflow(handle: SolveTaskHandle, firstBitmap: Bitmap) {
        activeWorkflowObservation?.cancel()
        activeWorkflowTaskId = handle.taskId
        activeWorkflowBitmap = firstBitmap
        val job = scope.launch {
            handle.updates
                .onEach(::applyWorkflowSnapshot)
                .takeWhile { it.task.status == WorkflowTaskStatus.RUNNING }
                .collect {}
        }
        activeWorkflowObservation = job
        job.invokeOnCompletion {
            if (activeWorkflowObservation === job) activeWorkflowObservation = null
        }
    }

    private fun applyWorkflowSnapshot(snapshot: SolveTaskSnapshot) {
        if (snapshot.task.taskId != activeWorkflowTaskId) return
        snapshot.result?.let { result ->
            uiState.update { current ->
                current.copy(
                    result = result,
                    liveOcrText = result.extractedText,
                    liveAnswerText = result.automationThought
                )
            }
        }
        when (snapshot.task.status) {
            WorkflowTaskStatus.RUNNING -> Unit
            WorkflowTaskStatus.SUCCESS -> {
                val result = snapshot.result ?: return
                val firstBitmap = activeWorkflowBitmap ?: return
                continuousRetryStreak = 0
                finishWorkflowObservation()
                AppDebugLogStore.i(
                    tag,
                    "processBitmaps success resultId=${result.id} action=${result.automationAction?.type}"
                )
                if (result.automationAction == null) {
                    applyAutomationResultWithoutAction(result, firstBitmap)
                } else {
                    uiState.update {
                        it.copy(
                            screenshot = firstBitmap,
                            selectedBitmap = firstBitmap,
                            working = false,
                            result = result,
                            liveAnswerText = result.automationThought,
                            error = null
                        )
                    }
                }
            }
            WorkflowTaskStatus.ERROR -> {
                val message = snapshot.task.errorMessage ?: snapshot.result?.detail ?: "处理失败"
                finishWorkflowObservation()
                AppDebugLogStore.e(tag, "processBitmaps failed: $message")
                if (retryContinuousIfNeeded(message)) return
                uiState.update {
                    it.copy(
                        working = false,
                        autoRunState = AutoRunState.IDLE,
                        pendingVibrationLetters = null,
                        error = message
                    )
                }
                bubbleStateMachine.forceState(BubbleState.Idle)
            }
            WorkflowTaskStatus.CANCELLED -> {
                finishWorkflowObservation()
                AppDebugLogStore.i(tag, "processBitmaps cancelled")
            }
        }
    }

    private fun finishWorkflowObservation() {
        activeWorkflowTaskId = null
        activeWorkflowBitmap = null
    }

    fun presentAutomationEffect(result: ProcessingResult) {
        val action = result.automationAction ?: return
        val firstBitmap = result.loadHistoryBitmaps().firstOrNull() ?: uiState.value.selectedBitmap
        automationTrace(
            "applyAutomationAction type=${action.type} text=${action.text} thought=${result.automationThought} resultId=${result.id}"
        )
        when (action.type) {
            AutomationActionType.SET_CLIPBOARD -> {
                val clipboardText = action.text.takeIf { it.isNotBlank() }
                automationTrace("apply SET_CLIPBOARD clipboardText=${clipboardText.orEmpty()} willCopy=${clipboardText != null}")
                uiState.update {
                    it.copy(
                        screenshot = firstBitmap ?: it.screenshot,
                        selectedBitmap = firstBitmap ?: it.selectedBitmap,
                        working = false,
                        result = result,
                        liveAnswerText = result.automationThought,
                        autoRunState = AutoRunState.COMPLETED,
                        autoCopiedLabel = clipboardText,
                        pendingVibrationLetters = null,
                        error = null
                    )
                }
                bubbleStateMachine.dispatch(BubbleEvent.CopyComplete(action.text))
            }
            AutomationActionType.SHOW_BUBBLE_LETTERS -> {
                if (action.text.trim().equals("NONE", ignoreCase = true)) {
                    AppDebugLogStore.i(tag, "no question in frame, back to watching")
                    uiState.update {
                        it.copy(
                            working = false,
                            autoRunState = AutoRunState.IDLE,
                            autoCopiedLabel = null,
                            pendingVibrationLetters = null,
                            result = null,
                            error = null
                        )
                    }
                    bubbleStateMachine.forceState(BubbleState.Idle)
                    return
                }
                automationTrace("apply SHOW_BUBBLE_LETTERS letters=${action.text}")
                val display = mergeAnswerBoard(action.text)
                uiState.update {
                    it.copy(
                        screenshot = firstBitmap ?: it.screenshot,
                        selectedBitmap = firstBitmap ?: it.selectedBitmap,
                        working = false,
                        result = result,
                        liveAnswerText = result.automationThought,
                        autoRunState = AutoRunState.COMPLETED,
                        autoCopiedLabel = null,
                        pendingVibrationLetters = display,
                        error = null
                    )
                }
                bubbleStateMachine.dispatch(BubbleEvent.LettersComplete(display))
            }
        }
    }

    /**
     * 多题同屏的答案累积。
     *
     * 一屏放不下所有题时，模型只在能看清的题上给字母、被截断的题给 `?`；
     * 滚动后新一帧识别到的答案按题号并入，缺的题保留 `?`，最后拼成完整答案表。
     */
    private fun mergeAnswerBoard(text: String): String {
        if (!text.any(Char::isDigit)) return text
        val incoming = Regex("(\\d{1,3})\\s*\\.?\\s*([A-Z?]{1,8})").findAll(text)
            .associate { it.groupValues[1].toInt() to it.groupValues[2] }
        if (incoming.isEmpty()) return text
        // 只有一条带题号的答案：多半是「第 N 题」单题页，直接显示 46.C，避免 107 道题被累积成一条长表
        if (incoming.size == 1) {
            uiState.update { it.copy(answerBoard = emptyMap()) }
            val entry = incoming.entries.first()
            return "${entry.key}.${entry.value}"
        }

        val previous = uiState.value.answerBoard
        // 题号 1 重新出现、且与上一张答案表没有任何交集 → 认为换了一套题
        val isNewSet = incoming.containsKey(1) &&
            previous.isNotEmpty() &&
            previous.keys.none { it in incoming.keys }
        val merged: MutableMap<Int, String> = if (isNewSet) mutableMapOf() else previous.toMutableMap()
        incoming.forEach { (number, answer) ->
            if (answer == "?") {
                if (!merged.containsKey(number)) merged[number] = "?"
            } else {
                merged[number] = answer
            }
        }
        val display = merged.entries.sortedBy { it.key }.joinToString(" ") { "${it.key}.${it.value}" }
        uiState.update { it.copy(answerBoard = merged.toMap()) }
        automationTrace("answer board=$display newSet=$isNewSet")
        return display
    }

    private fun applyAutomationResultWithoutAction(
        result: ProcessingResult,
        firstBitmap: Bitmap
    ) {
        automationTrace(
            "applyAutomationResultWithoutAction thought=${result.automationThought} resultId=${result.id}"
        )
        uiState.update {
            it.copy(
                screenshot = firstBitmap,
                selectedBitmap = firstBitmap,
                working = false,
                result = result,
                liveAnswerText = result.automationThought,
                autoRunState = AutoRunState.COMPLETED,
                autoCopiedLabel = null,
                pendingVibrationLetters = null,
                error = null
            )
        }
        bubbleStateMachine.forceState(BubbleState.Idle)
    }

    private fun isContinuousActive(): Boolean =
        uiState.value.launchMode == CaptureLaunchMode.AUTO &&
            uiState.value.settings.automation.continuousModeEnabled

    private fun retryContinuousIfNeeded(message: String): Boolean {
        if (!isContinuousActive()) return false
        if (!message.contains("首字延迟超时")) return false
        if (continuousRetryStreak >= 2) return false
        continuousRetryStreak += 1
        AppDebugLogStore.i(tag, "continuous retry $continuousRetryStreak after first-token timeout")
        uiState.update {
            it.copy(
                working = false,
                autoRunState = AutoRunState.IDLE,
                pendingVibrationLetters = null,
                error = null
            )
        }
        bubbleStateMachine.forceState(BubbleState.Idle)
        scope.launch {
            kotlinx.coroutines.delay(1200)
            if (isContinuousActive()) processFullScreen()
        }
        return true
    }

    private fun automationTrace(message: String) {
        val tag = "HanakoAutomationTrace"
        message.chunked(3500).forEach { chunk ->
            Log.i(tag, chunk)
            AppDebugLogStore.i(tag, chunk)
        }
    }
}
