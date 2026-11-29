package com.raulshma.grack.service

import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.raulshma.grack.MainActivity
import com.raulshma.grack.notify.NotificationIntents

/** Quick Settings Wake always asks for a target; it never chooses the first MAC-bearing node. */
class GlassrackQuickTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "GRack WoL"
            subtitle = "Choose node to wake"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val intent = NotificationIntents.main(this, MainActivity.DEST_WAKE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivityAndCollapse(intent)
    }
}
