package com.smartmedication.assistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.smartmedication.assistant.ui.navigation.SmaApp
import com.smartmedication.assistant.ui.theme.SmaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as SmaApplication).container
        setContent {
            SmaTheme {
                SmaApp(container = container)
            }
        }
    }
}
