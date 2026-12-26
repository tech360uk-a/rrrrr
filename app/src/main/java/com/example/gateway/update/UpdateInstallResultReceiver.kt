package com.example.gateway.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import com.example.AloGatewayApp

/**
 * Receives status callbacks from Android's [PackageInstaller] session commit
 * for in-place APK upgrades. When the OS requests confirmation
 * (`STATUS_PENDING_USER_ACTION`), this launches the system confirmation screen
 * with `FLAG_ACTIVITY_NEW_TASK`.
 */
class UpdateInstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        val updater = (context.applicationContext as? AloGatewayApp)?.container?.appUpdateManager

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirmIntent) }
                        .onFailure { ex ->
                            Log.e(TAG, "Failed to launch install confirmation", ex)
                            updater?.onInstallFailure("Could not open Android installer: ${ex.message}")
                        }
                } else {
                    updater?.onInstallFailure("Android installer did not provide a confirmation intent.")
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                Log.i(TAG, "In-place update installed successfully.")
                updater?.onInstallSuccess()
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                updater?.onInstallFailure("Update cancelled by user.")
            }

            else -> {
                val detail = message.ifBlank { "Installer status code $status" }
                Log.e(TAG, "In-place update failed: $detail")
                updater?.onInstallFailure("Install failed: $detail")
            }
        }
    }

    private companion object {
        const val TAG = "AloUpdateReceiver"
    }
}
