package org.wisefowl.chai.utilities.insomnia

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Quick Settings tile for one-tap screen-timeout extension (+N min per tap) and Insomnia cancel.
 * Long-pressing the tile opens [InsomniaActivity] via [org.wisefowl.chai.util.QsTilePreferencesActivity].
 */
class InsomniaTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val current = InsomniaService.state.value

        // Ignore accidental taps on the lock screen when idle
        if (isLocked && current.mode == InsomniaMode.IDLE) {
            return
        }

        InsomniaService.tap(this)

        // Optimistic immediate tile refresh; InsomniaService will also sync exact state
        val tile = qsTile ?: return
        when (current.mode) {
            InsomniaMode.INSOMNIA -> {
                val defSec = InsomniaService.getDefaultTimeoutSeconds(this)
                applyTileUi(tile, InsomniaMode.IDLE, 0, 0, defSec)
            }
            InsomniaMode.IDLE -> {
                val stepSec = InsomniaService.loadStepMinutes(this) * 60
                val defSec = InsomniaService.getDefaultTimeoutSeconds(this)
                applyTileUi(tile, InsomniaMode.TIMED, defSec + stepSec, stepSec, defSec)
            }
            InsomniaMode.TIMED -> {
                val stepSec = InsomniaService.loadStepMinutes(this) * 60
                applyTileUi(
                    tile,
                    InsomniaMode.TIMED,
                    current.remainingSec + stepSec,
                    current.addedSec + stepSec,
                    current.defaultSec
                )
            }
        }
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val current = InsomniaService.state.value
        val defSec = if (current.mode == InsomniaMode.IDLE) {
            InsomniaService.getDefaultTimeoutSeconds(this)
        } else {
            current.defaultSec
        }
        applyTileUi(tile, current.mode, current.remainingSec, current.addedSec, defSec)
    }

    private fun applyTileUi(
        tile: Tile,
        mode: InsomniaMode,
        remainingSec: Int,
        addedSec: Int,
        defaultSec: Int
    ) {
        tile.label = "Insomnia"
        when (mode) {
            InsomniaMode.IDLE -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Off • ${InsomniaService.formatDurationShort(defaultSec)}"
                }
            }
            InsomniaMode.TIMED -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val rem = InsomniaService.formatCountdown(remainingSec)
                    val add = InsomniaService.formatDurationShort(addedSec)
                    tile.subtitle = "$rem (+$add)"
                }
            }
            InsomniaMode.INSOMNIA -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "∞ Until lock"
                }
            }
        }
        tile.updateTile()
    }
}
