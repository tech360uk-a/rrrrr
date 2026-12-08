package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.gateway.calling.ui.CallingViewModel
import com.example.gateway.ui.AloGatewayRoot
import com.example.gateway.ui.GatewayViewModel
import com.example.ui.theme.AloGatewayTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as AloGatewayApp
        setContent {
            AloGatewayTheme {
                val vm: GatewayViewModel = viewModel(
                    factory = GatewayViewModel.Factory(app.container.repository)
                )
                val callingVm: CallingViewModel = viewModel(
                    factory = CallingViewModel.Factory(app.container.callingRepository)
                )
                AloGatewayRoot(viewModel = vm, callingViewModel = callingVm)
            }
        }
    }
}
