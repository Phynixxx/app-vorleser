package de.yorrick.appvorleser

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Kachel in den Schnelleinstellungen: schaltet „Vorlesen aktiv“ um. */
class VorleserTile : TileService() {

    override fun onStartListening() {
        refresh()
    }

    override fun onClick() {
        val prefs = Prefs(this)
        prefs.enabled = !prefs.enabled
        refresh()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val on = Prefs(this).enabled
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.tile_label)
        tile.subtitle = if (on) "An" else "Aus"
        tile.updateTile()
    }
}
