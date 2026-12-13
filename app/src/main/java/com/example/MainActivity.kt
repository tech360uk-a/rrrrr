package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.gateway.calling.ui.CallingViewModel
import com.example.gateway.ui.AloGatewayRoot
import com.example.gateway.ui.GatewayViewModel
import com.example.ui.theme.AloGatewayTheme

class MainActivity : ComponentActivity() {

    private var incomingProvisioningUri by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        captureProvisioningIntent(intent)
        val app = application as AloGatewayApp
        setContent {
            AloGatewayTheme {
                val vm: GatewayViewModel = viewModel(
                    factory = GatewayViewModel.Factory(app.container.repository)
                )
                val callingVm: CallingViewModel = viewModel(
                    factory = CallingViewModel.Factory(app.container.callingRepository)
                )
                AloGatewayRoot(
                    viewModel = vm,
                    callingViewModel = callingVm,
                    incomingProvisioningUri = incomingProvisioningUri,
                    onConsumeProvisioningUri = { incomingProvisioningUri = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureProvisioningIntent(intent)
    }

    private fun captureProvisioningIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme.equals("alo", ignoreCase = true) && data.host.equals("enroll", ignoreCase = true)) {
            incomingProvisioningUri = data.toString()
        }
    }
}
