package sh.hnet.keyboard

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import sh.hnet.keyboard.about.WhatsNew
import sh.hnet.keyboard.ui.KeyboardApp
import sh.hnet.keyboard.ui.theme.KeyboardTheme

/** The app: the first-run wizard, then Settings (SPEC §2.3). Also the keyboard's settings activity (res/xml/method.xml) and what the strip's Settings tool opens. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) WhatsNew.recordStart(this)
        setContent {
            KeyboardTheme {
                KeyboardApp()
            }
        }
    }
}
