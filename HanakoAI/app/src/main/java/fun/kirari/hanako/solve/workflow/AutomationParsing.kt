package `fun`.kirari.hanako.solve.workflow

import `fun`.kirari.hanako.core.model.AutomationActionType
import `fun`.kirari.hanako.core.model.AutomationActionRecord
import `fun`.kirari.hanako.solve.model.AutomationResult
import `fun`.kirari.hanako.solve.model.bubbleLettersAction
import `fun`.kirari.hanako.solve.model.clipboardAction

private val singleAnswerPattern = Regex("^[A-Za-z]{1,8}$|^(对|错|√|×)$|^[?？]$")

/** 单条「题号+答案」，答案可以是字母或 ?（该题被截断、看不清） */
private val answerToken = "[A-Za-z]{1,8}|[?？]"

/** 单条「题号+字母」，题号 1-2 位，字母 1-8 位，中间允许 . 、 空格 */
private val numberedAnswerPattern = Regex("(\\d{1,3})\\s*[.、]?\\s*($answerToken)")

/** 只有一条带题号的答案，例如 1.A */
private val singleNumberedPattern = Regex("^\\s*\\d{1,3}\\s*[.、]?\\s*(?:$answerToken)\\s*$")

/** 多题答案列表：至少两条「题号+答案」，用空格/逗号/分号/斜杠分隔 */
private val answerListPattern = Regex(
    "^\\s*\\d{1,3}\\s*[.、]?\\s*(?:$answerToken)(?:\\s*[,，;；/、\\s]\\s*\\d{1,3}\\s*[.、]?\\s*(?:$answerToken))+\\s*$"
)

/**
 * 把模型给出的答案整理成统一的展示格式：`46.C 47.B`。
 * 题号去前导零、字母转大写，题号与答案之间统一用点号。
 */
private fun normalizeAnswerList(text: String): String =
    numberedAnswerPattern.findAll(text)
        .map { match ->
            val number = match.groupValues[1].trimStart('0').ifEmpty { "0" }
            val raw = match.groupValues[2]
            val answer = if (raw == "?" || raw == "？") "?" else raw.uppercase()
            "$number.$answer"
        }
        .joinToString(" ")

/** 单题时把各种问号写法统一成 ? */
private fun normalizeSingleToken(text: String): String =
    if (text == "?" || text == "？") "?" else text.uppercase()

internal fun validateAutomationAction(name: String, text: String): AutomationActionRecord {
    val normalized = text.trim()
    require(normalized.isNotBlank()) { "自动模式工具参数不能为空" }
    return when (name) {
        "set_clipboard" -> clipboardAction(normalized)
        "show_bubble_letters" -> {
            when {
                singleAnswerPattern.matches(normalized) -> {
                    bubbleLettersAction(normalizeSingleToken(normalized))
                }

                answerListPattern.matches(normalized) || singleNumberedPattern.matches(normalized) -> {
                    val pretty = normalizeAnswerList(normalized)
                    require(pretty.isNotBlank()) { "多题答案格式无法解析" }
                    bubbleLettersAction(pretty)
                }

                else -> error(
                    "悬浮球字母必须是 1-8 个英文字母、'对'/'错'/'√'/'×'，" +
                        "或多题答案列表（如 1A 2B 3C）"
                )
            }
        }

        else -> error("未知自动模式工具：$name")
    }
}

internal fun buildAutomationResultFromModelOutput(
    toolName: String?,
    toolText: String?,
    thought: String
): AutomationResult {
    val normalizedThought = thought.trim()
    val normalizedToolText = toolText?.trim().orEmpty()
    if (toolName != null) {
        val action = runCatching { validateAutomationAction(toolName, normalizedToolText) }.getOrNull()
        if (action != null) return AutomationResult(normalizedThought, action)
    }

    return AutomationResult(
        thought = normalizedThought,
        action = null
    )
}
