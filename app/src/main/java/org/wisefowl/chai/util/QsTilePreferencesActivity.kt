package org.wisefowl.chai.util

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.TileService
import org.wisefowl.chai.MainActivity
import org.wisefowl.chai.astronomy.redlight.RedFilterTileService
import org.wisefowl.chai.astronomy.redlight.RedLightActivity
import org.wisefowl.chai.utilities.insomnia.InsomniaActivity
import org.wisefowl.chai.utilities.insomnia.InsomniaTileService

/**
 * Routes long-presses on any Chai Quick Settings tile directly to that tile's module screen.
 */
class QsTilePreferencesActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val component: ComponentName? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME)
        }

        val targetClass = when (component?.className) {
            InsomniaTileService::class.java.name -> InsomniaActivity::class.java
            RedFilterTileService::class.java.name -> RedLightActivity::class.java
            else -> MainActivity::class.java
        }

        val launch = Intent(this, targetClass).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(launch)
        finish()
    }
}
