package com.vpnbox.client.vpn

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.content.Intent
import com.vpnbox.client.MainActivity

/** Quick Settings tile — one-tap connect/disconnect like v2rayNG / Happ. */
class VpnTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = if (VpnState.state.value.status == VpnState.Status.CONNECTED) {
                Tile.STATE_ACTIVE
            } else {
                Tile.STATE_INACTIVE
            }
            label = "VpnBox"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        if (VpnState.state.value.status == VpnState.Status.CONNECTED) {
            BoxVpnService.disconnect(this)
        } else {
            // Tile cannot request VPN permission directly — open the app.
            val intent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivityAndCollapse(intent)
        }
    }
}
