package com.example.service

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.example.data.JarvisStore

@RequiresApi(Build.VERSION_CODES.N)
class JarvisTile : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        if (JarvisStore.serviceRunning.value) {
            JarvisService.stopService(this)
        } else {
            val intent = Intent(this, JarvisService::class.java).apply {
                action = JarvisService.ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }
        syncTile()
    }

    private fun syncTile() {
        qsTile?.let { tile ->
            tile.state = if (JarvisStore.serviceRunning.value) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.label = "Jarvis"
            tile.updateTile()
        }
    }
}
