package sh.hnet.keyboard.ui.ime

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import sh.hnet.keyboard.R
import sh.hnet.keyboard.ui.components.TooltipIconButton

/** The transparent band above the strip where the top row's key previews rise (SPEC §2.1): part of the window, outside its content and touchable area. */
val PREVIEW_ZONE = 24.dp

/**
 * The keyboard's window (SPEC §2.1), top to bottom: the preview zone, the strip, the keys area and the system's navigation area, the ground (`surface-container`) continuing under it. Sizes are the default height's: a 48 dp strip and a 224 dp keys area in portrait (4 dp, four rows of 54, 4 dp), a 40 dp strip and rows at 0.7 of the pitch in landscape (§10.1).
 */
@Composable
fun KeyboardWindow(unlocked: Boolean, onOpenSettings: () -> Unit) {
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val strip = if (landscape) STRIP_LANDSCAPE else STRIP
    val pitch = if (landscape) PITCH * LANDSCAPE_FACTOR else PITCH
    Column(Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(PREVIEW_ZONE))
        Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .windowInsetsPadding(WindowInsets.navigationBars),
        ) {
            Strip(strip, unlocked, onOpenSettings)
            Spacer(Modifier.fillMaxWidth().height(keysArea(pitch)))
        }
    }
}

/**
 * The strip (SPEC §6.1, §7.1) while there is nothing to suggest: the tools row, spaced evenly once the other tools join; the Settings tool always last, at the end. Before the first unlock it is left out, since the app's pages can't open then.
 */
@Composable
private fun Strip(height: Dp, unlocked: Boolean, onOpenSettings: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().height(height).padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (unlocked) {
            TooltipIconButton(
                R.drawable.ic_settings,
                stringResource(R.string.tooltip_settings),
                onOpenSettings,
                colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
            )
        }
    }
}

/** The keys area's height for a row pitch: four rows with 4 dp above and below (SPEC §2.1). */
private fun keysArea(pitch: Dp): Dp = 4.dp + pitch * 4 + 4.dp

private val STRIP = 48.dp
private val STRIP_LANDSCAPE = 40.dp
private val PITCH = 54.dp
private const val LANDSCAPE_FACTOR = 0.7f
