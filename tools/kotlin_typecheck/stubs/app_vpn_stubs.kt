package com.vpnbox.client.vpn

import android.content.Context
import android.content.Intent

object BoxVpnService {
    fun prepare(context: Context): Intent? = null
    fun connect(context: Context, serverId: String?) {}
    fun disconnect(context: Context) {}
}
