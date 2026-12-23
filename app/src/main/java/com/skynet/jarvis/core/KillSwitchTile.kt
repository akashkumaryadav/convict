/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Quick Settings tile: one tap in the notification shade turns all of Skynet off (or back on). */
class KillSwitchTile : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onStartListening() = render()

    override fun onClick() {
        val off = KillSwitch.isOff(this)
        scope.launch {
            if (off) { KillSwitch.turnOn(this@KillSwitchTile); render() }
            else { render(turningOff = true); KillSwitch.turnOff(this@KillSwitchTile) }
        }
    }

    private fun render(turningOff: Boolean = false) {
        val t = qsTile ?: return
        val off = turningOff || KillSwitch.isOff(this)
        t.state = if (off) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
        t.label = "Skynet"
        t.subtitle = if (off) "Off" else "On"
        t.updateTile()
    }
}
