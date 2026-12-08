package com.vesper.tv.shots

import org.junit.Test

/**
 * One screen and the keys given on the command line (python native/tools/shots.py <screen> --keys "down down
 * right*3"): a shot at the start and after every key, each named by its number and key.
 */
class Keys : ShotTest() {
    @Test
    fun keys() {
        val screen = System.getProperty("vesper.shots.screen")
            ?: error("No screen: -Pshots.screen=<name> (${Screens.all.joinToString { it.name }})")
        play(Screens.named(screen), System.getProperty("vesper.shots.keys").orEmpty(), every = true)
    }
}
