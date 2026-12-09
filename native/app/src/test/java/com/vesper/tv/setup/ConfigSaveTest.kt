package com.vesper.tv.setup

import com.vesper.tv.dev.Config
import com.vesper.tv.dev.ConfigStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The config the wizard saves: the JSON the computer writes (tools/tvspike.py config), read back the same, and saved
 * whole or not at all. Invented values.
 */
class ConfigSaveTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val config = Config(
        server = "https://media.example.net/jellyfin",
        token = "0123456789abcdef0123456789abcdef",
        deviceId = "fedcba9876543210fedcba9876543210",
        client = "Vesper",
        device = "Salón",
        version = "0.1.0",
        tmdbKey = "0123456789abcdef0123456789abcdef",
        geminiKey = null,
        traktClientId = "0123456789abcdef".repeat(4),
    )

    @Test
    fun theJsonReadsBackTheSame() {
        assertEquals(config, Config.parse(config.toJson()))
        val bare = config.copy(tmdbKey = null, traktClientId = null)
        assertEquals(bare, Config.parse(bare.toJson()))
        // The computer's own JSON (tools/tvspike.py config) names the keys the same
        assertEquals("0123456789abcdef0123456789abcdef", Config.parse(
            """{"server":"https://media.example.net","token":"t","deviceId":"d","tmdb":"0123456789abcdef0123456789abcdef"}""")?.tmdbKey)
    }

    @Test
    fun savedWhole() {
        val file = File(folder.root, "dev-config.json")
        assertTrue(ConfigStore.save(file, config))
        assertEquals(config, Config.parse(file.readText()))
        val next = config.copy(token = "fedcba9876543210fedcba9876543210")
        assertTrue(ConfigStore.save(file, next))
        assertEquals(next, Config.parse(file.readText()))
        assertEquals(listOf("dev-config.json"), folder.root.list()!!.toList())
    }

    @Test
    fun whatWouldNotReadBackTheSameIsNotSaved() {
        val file = File(folder.root, "dev-config.json")
        assertTrue(ConfigStore.save(file, config))
        val before = file.readText()
        // A server Config.parse would read otherwise (its last slash dropped): the old config stays, nothing half written
        assertFalse(ConfigStore.save(file, config.copy(server = "https://media.example.net/")))
        assertFalse(ConfigStore.save(file, config.copy(token = "")))
        assertEquals(before, file.readText())
        assertEquals(listOf("dev-config.json"), folder.root.list()!!.toList())
    }

    @Test
    fun aFolderThatIsNotThereSavesNothing() {
        val file = File(folder.root, "missing/dev-config.json")
        assertFalse(ConfigStore.save(file, config))
        assertFalse(file.exists())
    }

    @Test
    fun theConfigNeverPrintsItsSecrets() {
        val printed = config.toString()
        assertFalse(printed.contains(config.token))
        assertFalse(printed.contains("media.example.net"))
    }
}
