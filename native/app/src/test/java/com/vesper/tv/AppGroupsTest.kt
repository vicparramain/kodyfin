package com.vesper.tv

import android.content.pm.ApplicationInfo
import com.vesper.tv.apps.AppGroup
import com.vesper.tv.apps.AppGroups
import org.junit.Assert.assertEquals
import org.junit.Test

/** Todas las apps' sections on the computer: Vesper Home's rules (Apps.guess), with invented packages but the known ones. */
class AppGroupsTest {
    @Test
    fun knownAppsKeepTheirSection() {
        assertEquals(AppGroup.WATCH, AppGroups.guess("com.netflix.ninja"))
        assertEquals(AppGroup.LISTEN, AppGroups.guess("com.spotify.tv.android", ApplicationInfo.CATEGORY_GAME))
        assertEquals(AppGroup.PLAY, AppGroups.guess("com.retroarch"))
        assertEquals(AppGroup.TOOLS, AppGroups.guess("com.android.vending"))
    }

    @Test
    fun androidSaysBeforeTheName() {
        assertEquals(AppGroup.PLAY, AppGroups.guess("org.example.alpha", game = true))
        assertEquals(AppGroup.LISTEN, AppGroups.guess("org.example.videoclub", ApplicationInfo.CATEGORY_AUDIO))
        assertEquals(AppGroup.WATCH, AppGroups.guess("org.example.alpha", ApplicationInfo.CATEGORY_VIDEO))
        assertEquals(AppGroup.TOOLS, AppGroups.guess("org.example.alpha", ApplicationInfo.CATEGORY_NEWS))
    }

    @Test
    fun theNameLastThenEverythingElse() {
        assertEquals(AppGroup.LISTEN, AppGroups.guess("org.example.radioplaya"))
        assertEquals(AppGroup.PLAY, AppGroups.guess("org.example.arcadetotal"))
        assertEquals(AppGroup.WATCH, AppGroups.guess("org.example.cinemanorte"))
        assertEquals(AppGroup.TOOLS, AppGroups.guess("org.example.filebox"))
        assertEquals(AppGroup.OTHER, AppGroups.guess("org.example.notas"))
    }
}
