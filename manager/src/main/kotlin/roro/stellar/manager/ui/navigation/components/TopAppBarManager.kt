package roro.stellar.manager.ui.navigation.components

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.TopAppBarState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar as MaterialTopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.text.font.FontWeight
import com.itos.coui.backdrop.CouiBackdrop
import com.itos.coui.theme.LocalCouiDarkTheme
import com.itos.coui.topappbar.CouiTopAppBarDefaults
import com.itos.coui.topappbar.CouiTopAppBarScrollBehavior
import com.itos.coui.topappbar.LargeTopAppBar as CouiLargeTopAppBar
import com.itos.coui.topappbar.TopAppBar as CouiTopAppBar
import roro.stellar.manager.ui.theme.ThemePreferences

/**
 * 顶栏滚动行为封装：按「更多 COUI」开关在 COUI 与 Material 3 顶栏之间切换。
 */
class StellarTopAppBarScrollBehavior internal constructor(
    internal val coui: CouiTopAppBarScrollBehavior?,
    internal val material: TopAppBarScrollBehavior?,
    val nestedScrollConnection: NestedScrollConnection
)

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun createTopAppBarScrollBehavior(
    topAppBarState: TopAppBarState
): StellarTopAppBarScrollBehavior {
    val moreCoui = ThemePreferences.moreCoui.value
    val couiBehavior = CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val materialBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(topAppBarState)
    return remember(moreCoui, couiBehavior, materialBehavior) {
        if (moreCoui) {
            StellarTopAppBarScrollBehavior(
                coui = couiBehavior,
                material = null,
                nestedScrollConnection = couiBehavior.nestedScrollConnection
            )
        } else {
            StellarTopAppBarScrollBehavior(
                coui = null,
                material = materialBehavior,
                nestedScrollConnection = materialBehavior.nestedScrollConnection
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StandardLargeTopAppBar(
    modifier: Modifier = Modifier,
    title: String,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {},
    titleContent: @Composable (() -> Unit)? = null,
    scrollBehavior: StellarTopAppBarScrollBehavior,
    backdrop: CouiBackdrop
) {
    val titleSlot: @Composable () -> Unit = {
        if (titleContent != null) {
            titleContent()
        } else {
            Text(text = title, fontWeight = FontWeight.Bold)
        }
    }
    val couiBehavior = scrollBehavior.coui
    if (couiBehavior != null) {
        val dark = LocalCouiDarkTheme.current ?: isSystemInDarkTheme()
        CouiLargeTopAppBar(
            modifier = modifier,
            title = titleSlot,
            navigationIcon = navigationIcon,
            actions = { actions() },
            scrollBehavior = couiBehavior,
            dark = dark,
            backdrop = backdrop
        )
    } else {
        LargeTopAppBar(
            modifier = modifier,
            title = titleSlot,
            navigationIcon = navigationIcon,
            actions = { actions() },
            scrollBehavior = scrollBehavior.material!!
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FixedTopAppBar(
    title: String,
    backdrop: CouiBackdrop,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {}
) {
    if (ThemePreferences.moreCoui.value) {
        val dark = LocalCouiDarkTheme.current ?: isSystemInDarkTheme()
        CouiTopAppBar(
            title = { Text(text = title, fontWeight = FontWeight.Bold) },
            navigationIcon = navigationIcon,
            actions = { actions() },
            dark = dark,
            backdrop = backdrop
        )
    } else {
        MaterialTopAppBar(
            title = { Text(text = title, fontWeight = FontWeight.Bold) },
            navigationIcon = navigationIcon,
            actions = { actions() }
        )
    }
}
