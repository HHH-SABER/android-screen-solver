package `fun`.kirari.hanako.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

private const val PREFS_NAME = "hanako_disclaimer"
private const val KEY_ACCEPTED = "accepted_v1"

fun isDisclaimerAccepted(context: Context): Boolean =
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getBoolean(KEY_ACCEPTED, false)

fun markDisclaimerAccepted(context: Context) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putBoolean(KEY_ACCEPTED, true)
        .apply()
}

fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

@Composable
fun DisclaimerDialog(
    onAccept: () -> Unit,
    onDecline: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        ),
        icon = { Icon(Icons.Default.Info, contentDescription = null) },
        title = { Text("使用声明") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    "本应用仅供个人学习与技术研究，严禁用于考试、测评、招聘笔试等场景的作弊、代考或实时答题辅助。",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "使用者应自行遵守法律法规与平台规则。因下载、安装、使用、修改或转发本应用产生的一切后果，均由使用者自行承担，开发者不承担任何责任。",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "开发者未授权任何第三方以本应用名义提供代考、代答、付费解题或收费服务；此类行为与本应用开发者无关。",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "继续使用即表示你已阅读并同意上述声明，以及本项目的 AGPL-3.0 许可证条款。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onAccept) {
                Text("已阅读并同意")
            }
        },
        dismissButton = {
            TextButton(onClick = onDecline) {
                Text("不同意并退出")
            }
        }
    )
}
