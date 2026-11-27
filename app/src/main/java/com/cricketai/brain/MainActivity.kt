package com.cricketai.brain

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import com.cricketai.brain.core.LogBuffer

/**
 * One-shot entry point: verify the overlay permission, deep-link to settings if
 * it is missing, otherwise hand off to the accessibility-driven bubble and finish.
 */
class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            LogBuffer.w(TAG, "overlay permission missing; deep-linking to settings")
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }
        finish()
    }

    companion object {
        private const val TAG = "MainActivity"
    }
}