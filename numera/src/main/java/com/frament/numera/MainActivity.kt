package com.frament.numera

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.frament.numera.ui.NumeraRoot
import com.frament.numera.ui.theme.NumeraTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NumeraTheme {
                NumeraRoot()
            }
        }
    }
}
