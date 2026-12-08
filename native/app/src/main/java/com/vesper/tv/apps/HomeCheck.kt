package com.vesper.tv.apps

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Whether Google TV came back after Vesper became Android's home (docs/launcher.md: OTA re-enabling). tvspike.py
 * home apply turns Vesper's HomeAlias on and launcherx and setupwraith off, and an update may turn them on again:
 * launcherx back takes Home again; setupwraith back without launcherx lets its RecoveryActivity win Home, which
 * crash-loops the system until RescueParty steps in. Read as Inicio first shows; nothing to say before the switch,
 * nor while Cast's keeper has them on for its ritual ([CastKeeper.busy]).
 */
object HomeCheck {
    const val LAUNCHERX = "com.google.android.apps.tv.launcherx"
    const val SETUPWRAITH = "com.google.android.tungsten.setupwraith"
    private const val HOME_ALIAS = "com.vesper.tv.HomeAlias"

    enum class Problem {
        /** Google TV's launcher is on again: Home may land there. */
        LAUNCHER_BACK,
        /** setupwraith is on and launcherx is not: the state that crash-loops the system. */
        SETUP_BACK,
    }

    /** Whether Vesper is the home, and whether each package is on (null: not installed). */
    class State(val home: Boolean, val launcherx: Boolean?, val setupwraith: Boolean?) {
        /** Vesper the home with Google TV's launcher and setup both off: Cast's keeper's case. */
        val alone: Boolean get() = home && launcherx != true && setupwraith != true
    }

    /** What is wrong, from whether Vesper is the home and whether each package is on (null: not installed). */
    fun verdict(home: Boolean, launcherx: Boolean?, setupwraith: Boolean?): Problem? = when {
        !home -> null
        setupwraith == true && launcherx != true -> Problem.SETUP_BACK
        launcherx == true -> Problem.LAUNCHER_BACK
        else -> null
    }

    fun state(context: Context): State {
        val pm = context.packageManager
        val home = runCatching {
            pm.getComponentEnabledSetting(ComponentName(context.packageName, HOME_ALIAS)) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }.getOrDefault(false)
        return State(home, enabled(pm, LAUNCHERX), enabled(pm, SETUPWRAITH))
    }

    fun check(context: Context): Problem? {
        if (CastKeeper.busy) return null
        val state = state(context)
        if (!state.home) return null
        return verdict(true, state.launcherx, state.setupwraith)
    }

    /** Whether [pkg] is on; null when it is not installed (or not visible: the manifest's queries name both). */
    private fun enabled(pm: PackageManager, pkg: String): Boolean? =
        runCatching { pm.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS).enabled }.getOrNull()
}
