package sh.hnet.keyboard.ui.components

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope

/** The shell's snackbars, for a page that tells something without a host of its own ("No app can open this."). */
val LocalSnackbars = staticCompositionLocalOf { SnackbarHostState() }

/** The shell's scope, for a snackbar with Undo that outlives the page it was asked from (a language removed from its own page, which closes). */
val LocalMessageScope = staticCompositionLocalOf<CoroutineScope> { MainScope() }
