package com.figcraft.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.figcraft.mobile.ui.StudioRoute
import com.figcraft.mobile.ui.theme.FigCraftExpressiveTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FigCraftExpressiveTheme {
                StudioRoute()
            }
        }
    }
}
