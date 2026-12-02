package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.inkflow.ui.InkFlowViewModel
import com.example.inkflow.ui.InkFlowWorkspaceScreen
import com.example.ui.theme.InkFlowTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            InkFlowTheme(darkTheme = true) {
                val inkViewModel: InkFlowViewModel = viewModel()
                InkFlowWorkspaceScreen(viewModel = inkViewModel)
            }
        }
    }
}
