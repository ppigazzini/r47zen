package io.github.ppigazzini.r47zen

import io.github.ppigazzini.r47zen.core.model.KeypadSnapshot
import io.github.ppigazzini.r47zen.core.model.MainKeyDynamicMode
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * Loads the exported keypad fixtures: the manifest, with its upstream commit and wire sizes, and
 * each scene's metadata and labels with the label mode the core resolved it in.
 */
internal data class KeypadFixtureManifestEntry(
    val name: String,
    val fileName: String,
    val description: String,
)

internal data class KeypadFixtureManifest(
    val upstreamCommit: String,
    val metaLength: Int,
    val keyCount: Int,
    val labelsPerKey: Int,
    val scenarios: List<KeypadFixtureManifestEntry>,
)

internal data class ExportedKeypadFixture(
    val scenario: KeypadFixtureManifestEntry,
    // The label mode the core resolved the scene in.
    val mode: MainKeyDynamicMode,
    val meta: IntArray,
    val labels: Array<String>,
) {
    val name: String
        get() = scenario.name

    fun snapshot(): KeypadSnapshot = KeypadSnapshot.fromNative(meta, labels)
}

internal object KeypadFixtureResources {
    private const val RESOURCE_ROOT = "keypad-fixtures"

    private val manifestCache by lazy { loadManifestInternal() }

    fun manifest(): KeypadFixtureManifest = manifestCache

    fun load(name: String): ExportedKeypadFixture {
        val scenario = manifestCache.scenarios.first { it.name == name }
        return load(scenario)
    }

    fun loadAll(): List<ExportedKeypadFixture> {
        return manifestCache.scenarios.map(::load)
    }

    private fun load(scenario: KeypadFixtureManifestEntry): ExportedKeypadFixture {
        val json = TestJsonResources.readObject("$RESOURCE_ROOT/${scenario.fileName}")
        val mode = json.requireString("mode")
        return ExportedKeypadFixture(
            scenario = scenario,
            mode = MainKeyDynamicMode.entries.single { it.storageValue == mode },
            meta = json.getValue("meta").jsonArray.map { it.asInt() }.toIntArray(),
            labels = json.getValue("labels").jsonArray.map { it.asString() }.toTypedArray(),
        )
    }

    private fun loadManifestInternal(): KeypadFixtureManifest {
        val json = TestJsonResources.readObject("$RESOURCE_ROOT/manifest.json")
        val scenarios = json.getValue("scenarios").jsonArray.map { element ->
            val scenario = element.jsonObject
            KeypadFixtureManifestEntry(
                name = scenario.requireString("name"),
                fileName = scenario.requireString("file"),
                description = scenario.requireString("description"),
            )
        }

        return KeypadFixtureManifest(
            upstreamCommit = json.requireString("upstreamCommit"),
            metaLength = json.requireInt("metaLength"),
            keyCount = json.requireInt("keyCount"),
            labelsPerKey = json.requireInt("labelsPerKey"),
            scenarios = scenarios,
        )
    }
}
