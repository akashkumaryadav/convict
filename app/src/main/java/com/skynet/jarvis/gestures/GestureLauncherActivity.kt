/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast

/**
 * Invisible trampoline. Android only lets a camera foreground service start while one of the app's
 * activities is visible, so voice "gesture mode on" briefly opens this, starts the service, and closes.
 */
class GestureLauncherActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startForegroundService(Intent(this, GestureService::class.java))
        } else {
            Toast.makeText(this, "Grant camera permission in Skynet first", Toast.LENGTH_LONG).show()
        }
        finish()
    }
}
