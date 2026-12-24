package org.wisefowl.chai.module

import android.app.Activity
import androidx.annotation.DrawableRes
import org.wisefowl.chai.R
import org.wisefowl.chai.astronomy.lab.StackTimelapseActivity
import org.wisefowl.chai.astronomy.redlight.RedLightActivity
import org.wisefowl.chai.astronomy.startrails.StarTrailsActivity
import org.wisefowl.chai.music.piano.PianoActivity
import org.wisefowl.chai.utilities.insomnia.InsomniaActivity

data class ChaiSection(
    val id: String,
    val title: String,
    val subtitle: String,
    val modules: List<ChaiModule>
)

data class ChaiModule(
    val id: String,
    val title: String,
    val subtitle: String,
    @DrawableRes val iconRes: Int,
    val activityClass: Class<out Activity>
)

/**
 * Central registry of sections and modules shown on the Chai home hub.
 * Add new modules by creating a package under org.wisefowl.chai.<section> and registering here.
 */
object ModuleRegistry {

    const val MODULE_STAR_TRAILS = "astronomy_star_trails"
    const val MODULE_RED_LIGHT = "astronomy_red_light"
    const val MODULE_STACK_TIMELAPSE = "astronomy_stack_timelapse"
    const val MODULE_INSOMNIA = "utilities_insomnia"
    const val MODULE_PIANO = "music_piano"

    val sections: List<ChaiSection> = listOf(
        ChaiSection(
            id = "astronomy",
            title = "ASTRONOMY",
            subtitle = "Dark-sky imaging & night-vision tools",
            modules = listOf(
                ChaiModule(
                    id = MODULE_STAR_TRAILS,
                    title = "Star Trails",
                    subtitle = "Manual Camera2 live-stacked long exposures",
                    iconRes = R.drawable.ic_module_startrails,
                    activityClass = StarTrailsActivity::class.java
                ),
                ChaiModule(
                    id = MODULE_STACK_TIMELAPSE,
                    title = "Stack & Timelapse",
                    subtitle = "Combine saved frames into trails or MP4 timelapses",
                    iconRes = R.drawable.ic_module_lab,
                    activityClass = StackTimelapseActivity::class.java
                ),
                ChaiModule(
                    id = MODULE_RED_LIGHT,
                    title = "Red Light Filter",
                    subtitle = "System-wide night-vision overlay across all apps",
                    iconRes = R.drawable.ic_module_redlight,
                    activityClass = RedLightActivity::class.java
                )
            )
        ),
        ChaiSection(
            id = "utilities",
            title = "UTILITIES",
            subtitle = "Everyday display & device tools",
            modules = listOf(
                ChaiModule(
                    id = MODULE_INSOMNIA,
                    title = "Insomnia",
                    subtitle = "Extend screen timeout (+N min) or stay awake until lock",
                    iconRes = R.drawable.ic_module_insomnia,
                    activityClass = InsomniaActivity::class.java
                )
            )
        ),
        ChaiSection(
            id = "music",
            title = "MUSIC",
            subtitle = "Offline instruments & practice tools",
            modules = listOf(
                ChaiModule(
                    id = MODULE_PIANO,
                    title = "Piano",
                    subtitle = "88-key scrollable multi-touch grand piano keyboard",
                    iconRes = R.drawable.ic_module_piano,
                    activityClass = PianoActivity::class.java
                )
            )
        )
    )
}
