package roro.stellar.manager.ui.navigation.components

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.itos.coui.theme.LocalCouiDarkTheme
import com.itos.coui.topappbar.CouiTopAppBarDefaults
import com.itos.coui.topappbar.CouiTopAppBarScrollBehavior
import com.itos.coui.topappbar.LargeTopAppBar
import com.itos.coui.topappbar.TopAppBar

/**
 * COUI top app bars. Every screen hosts them inside a COUI Scaffold, which
 * provides the page content as the top bar's backdrop source.
 */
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

@Composable
fun createTopAppBarScrollBehavior(
    @Suppress("UNUSED_PARAMETER") topAppBarState: TopAppBarState
): CouiTopAppBarScrollBehavior {
    return CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior()
}

@Composable
fun StandardLargeTopAppBar(
    modifier: Modifier = Modifier,
    title: String,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {},
    titleContent: @Composable (() -> Unit)? = null,
    scrollBehavior: CouiTopAppBarScrollBehavior
) {
    val dark = LocalCouiDarkTheme.current ?: isSystemInDarkTheme()
    LargeTopAppBar(
        modifier = modifier,
        title = {
            if (titleContent != null) {
                titleContent()
            } else {
                Text(text = title, fontWeight = FontWeight.Bold)
            }
        },
        navigationIcon = navigationIcon,
        actions = { actions() },
        scrollBehavior = scrollBehavior,
        dark = dark,
        expandedTitleStyle = TextStyle(fontSize = 32.sp, fontWeight = FontWeight.Bold),
        collapsedTitleStyle = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    )
}

@Composable
fun FixedTopAppBar(
    title: String,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {}
) {
    val dark = LocalCouiDarkTheme.current ?: isSystemInDarkTheme()
    TopAppBar(
        title = {
            Text(
                text = title,
                style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            )
        },
        navigationIcon = navigationIcon,
        actions = { actions() },
        dark = dark
    )
}
