package roro.stellar.manager.ui.navigation.components
import com.itos.coui.backdrop.CouiBackdrop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import com.itos.coui.theme.LocalCouiDarkTheme
import com.itos.coui.topappbar.CouiTopAppBarDefaults
import com.itos.coui.topappbar.CouiTopAppBarScrollBehavior
import com.itos.coui.topappbar.LargeTopAppBar
import com.itos.coui.topappbar.TopAppBar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberTopAppBarState(): TopAppBarState {
    return rememberSaveable(saver = TopAppBarState.Saver) {
        TopAppBarState(
            initialHeightOffsetLimit = -Float.MAX_VALUE,
            initialHeightOffset = 0f,
            initialContentOffset = 0f
        )
    }
}

/**
 * COUI collapsing top bar scroll behavior. The legacy [topAppBarState] is
 * kept for source compatibility with screens that still animate it.
 */
@Composable
fun createTopAppBarScrollBehavior(
    topAppBarState: TopAppBarState
): CouiTopAppBarScrollBehavior {
    @Suppress("UNUSED_EXPRESSION")
    topAppBarState
    return CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior()
}

@Composable
fun StandardLargeTopAppBar(
    modifier: Modifier = Modifier,
    title: String,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {},
    titleContent: @Composable (() -> Unit)? = null,
    scrollBehavior: CouiTopAppBarScrollBehavior,
    backdrop: CouiBackdrop
) {
    val dark = LocalCouiDarkTheme.current ?: isSystemInDarkTheme()
    LargeTopAppBar(
        modifier = modifier,
        title = {
            if (titleContent != null) {
                titleContent()
            } else {
                Text(
                    text = title,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        navigationIcon = navigationIcon,
        actions = { actions() },
        scrollBehavior = scrollBehavior,
        dark = dark,
        backdrop = backdrop
    )
}

@Composable
fun FixedTopAppBar(
    title: String,
    backdrop: CouiBackdrop,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {}
) {
    val dark = LocalCouiDarkTheme.current ?: isSystemInDarkTheme()
    TopAppBar(
        title = {
            Text(
                text = title,
                fontWeight = FontWeight.Bold
            )
        },
        navigationIcon = navigationIcon,
        actions = { actions() },
        dark = dark,
        backdrop = backdrop
    )
}
