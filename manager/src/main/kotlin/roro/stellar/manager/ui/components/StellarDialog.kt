package roro.stellar.manager.ui.components

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogPlacement
import com.itos.coui.dialog.Dialog as CouiDialog
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.LocalCouiDarkTheme
import roro.stellar.manager.R

/**
 * 通用弹窗：使用 COUI 17.0.1 Dialog（actionRows）实现。
 */
@Composable
fun StellarDialog(
    onDismissRequest: () -> Unit,
    title: String,
    confirmText: String = stringResource(R.string.confirm),
    dismissText: String = stringResource(R.string.cancel),
    onConfirm: () -> Unit,
    onDismiss: () -> Unit = onDismissRequest,
    confirmEnabled: Boolean = true,
    showDismissButton: Boolean = true,
    extraActionText: String? = null,
    extraActionEnabled: Boolean = true,
    onExtraAction: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val dark = LocalCouiDarkTheme.current ?: isSystemInDarkTheme()
    val confirmAction = CouiDialogAction(
        text = confirmText,
        onClick = onConfirm,
        enabled = confirmEnabled,
        style = CouiDialogActionStyle.Primary
    )
    val lastRow = buildList {
        if (showDismissButton) {
            add(CouiDialogAction(text = dismissText, onClick = onDismiss))
        }
        add(confirmAction)
    }
    val actionRows = if (!extraActionText.isNullOrBlank() && onExtraAction != null) {
        listOf(
            listOf(
                CouiDialogAction(
                    text = extraActionText,
                    onClick = onExtraAction,
                    enabled = extraActionEnabled
                )
            ),
            lastRow
        )
    } else {
        listOf(lastRow)
    }

    CouiDialog(
        onDismissRequest = onDismissRequest,
        actionRows = actionRows,
        dark = dark,
        title = title,
        placement = CouiDialogPlacement.Center,
        cornerRadius = 32.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            content()
        }
    }
}

@Composable
fun StellarInfoDialog(
    onDismissRequest: () -> Unit,
    title: String,
    message: String,
    confirmText: String = stringResource(R.string.confirm),
    onConfirm: () -> Unit = onDismissRequest
) {
    StellarDialog(
        onDismissRequest = onDismissRequest,
        title = title,
        confirmText = confirmText,
        onConfirm = onConfirm,
        showDismissButton = false
    ) {
        CouiText(text = message, kind = CouiTextKind.ItemSummary)
    }
}
