package dev.velaotp.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import dev.velaotp.app.ui.CompanionScreen
import dev.velaotp.app.ui.VelaOtpTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            VelaOtpTheme {
                CompanionScreen()
            }
        }
    }
}
