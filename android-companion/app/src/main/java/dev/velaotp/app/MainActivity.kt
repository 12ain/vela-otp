package dev.velaotp.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.velaotp.app.data.AppLock
import dev.velaotp.app.ui.CompanionApp
import dev.velaotp.app.ui.LockScreen
import dev.velaotp.app.ui.VelaOtpTheme

class MainActivity : ComponentActivity() {
    private var onBackground: (() -> Unit)? = null
    private var onForeground: (() -> Unit)? = null

    override fun onStop() {
        super.onStop()
        onBackground?.invoke()
    }

    override fun onStart() {
        super.onStart()
        onForeground?.invoke()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        setContent {
            VelaOtpTheme {
                val appContext = LocalContext.current.applicationContext
                val lock = remember { AppLock(appContext) }
                // Cold start with a PIN configured always lands on the lock screen.
                var locked by remember { mutableStateOf(lock.isEnabled()) }
                var leftAt by remember { mutableStateOf(0L) }

                DisposableEffect(Unit) {
                    // Leaving for a file picker or a short switch stays unlocked; beyond the grace
                    // period the UI locks again on return.
                    onBackground = { leftAt = System.currentTimeMillis() }
                    onForeground = {
                        if (leftAt > 0L && lock.isEnabled() && System.currentTimeMillis() - leftAt > GRACE_MS) {
                            locked = true
                        }
                        leftAt = 0L
                    }
                    onDispose {
                        onBackground = null
                        onForeground = null
                    }
                }

                if (locked) {
                    LockScreen(lock = lock, onUnlocked = { locked = false })
                } else {
                    CompanionApp(lock = lock)
                }
            }
        }
    }

    private companion object {
        const val GRACE_MS = 60_000L
    }
}
