package com.tamimarafat.ferngeist.genui

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Runs the vendored OpenUI conformance cases (§Appendix B) through the one public seam.
 *
 * A case is text in, snapshot out: `input.oui` in one batch, or `chunks.json` fed one chunk at a
 * time. Nothing here touches lexer, parser or evaluator internals, so a failure means the client's
 * contract differs from the spec's, not that a class moved.
 */
class OpenUiConformanceTest {
    private val library = GenUiLibrary.fromJson(read("library.json"))

    private companion object {
        val CASES_PER_AREA = mapOf("grammar" to 7, "entry" to 7, "streaming" to 4)
    }

    @Test
    fun grammar_cases_conform() = assertArea("grammar")

    @Test
    fun entry_cases_conform() = assertArea("entry")

    @Test
    fun streaming_cases_conform() = assertArea("streaming")

    private fun assertArea(area: String) {
        val cases =
            areaDirectory(area)
                .listFiles()
                .orEmpty()
                .filter { it.isDirectory }
                .sortedBy { it.name }
        // Pinned so a vendored directory that comes up empty fails instead of passing silently.
        assertEquals("$area case count", CASES_PER_AREA.getValue(area), cases.size)
        val failures = cases.flatMap(::caseFailures)
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun caseFailures(case: File): List<String> {
        val expected = Json.parseToJsonElement(File(case, "expected.json").readText()) as JsonObject
        val actual = snapshotOf(case).toSummaryJson()
        val failures = ArrayList<String>()
        compare(case.name, expected, actual, failures)
        return failures
    }

    /** `chunks.json` is fed one chunk at a time; every chunk must produce a snapshot without throwing. */
    private fun snapshotOf(case: File): GenUiSnapshot {
        val chunks = File(case, "chunks.json")
        if (!chunks.exists()) {
            return GenUiInterpreter(library).update(File(case, "input.oui").readText(), finished = true)
        }
        val interpreter = GenUiInterpreter(library)
        val text = StringBuilder()
        Json.decodeFromString<List<String>>(chunks.readText()).forEach { chunk ->
            interpreter.update(text.append(chunk).toString(), finished = false)
        }
        return interpreter.update(text.toString(), finished = true)
    }

    private fun compare(
        path: String,
        expected: JsonElement,
        actual: JsonElement,
        failures: MutableList<String>,
    ) {
        when {
            expected is JsonObject && actual is JsonObject ->
                expected.forEach { (key, value) ->
                    val actualValue = actual[key]
                    if (actualValue == null) {
                        failures += "$path.$key: expected ${value.short()}, was missing"
                    } else {
                        compare("$path.$key", value, actualValue, failures)
                    }
                }
            expected is JsonArray && actual is JsonArray -> compareArrays(path, expected, actual, failures)
            expected is JsonPrimitive && actual is JsonPrimitive ->
                if (!sameValue(expected, actual)) {
                    failures += "$path: expected ${expected.short()}, was ${actual.short()}"
                }
            else -> failures += "$path: expected ${expected.short()}, was ${actual.short()}"
        }
    }

    private fun compareArrays(
        path: String,
        expected: JsonArray,
        actual: JsonArray,
        failures: MutableList<String>,
    ) {
        if (expected.size != actual.size) {
            failures += "$path: expected ${expected.short()}, was ${actual.short()}"
            return
        }
        expected.indices.forEach { index -> compare("$path[$index]", expected[index], actual[index], failures) }
    }

    /** Strings compare exactly; numbers compare by value, so `8` and `8.0` are the same answer. */
    private fun sameValue(
        expected: JsonPrimitive,
        actual: JsonPrimitive,
    ): Boolean =
        if (expected.isString) {
            actual.isString && expected.content == actual.content
        } else {
            expected.content.toDoubleOrNull() == actual.content.toDoubleOrNull()
        }

    private fun areaDirectory(area: String): File {
        val root =
            checkNotNull(javaClass.classLoader?.getResource("openui/1.0")) {
                "Vendored fixtures are missing from the test resources"
            }
        return File(File(root.toURI()), area)
    }

    private fun read(name: String): String =
        checkNotNull(javaClass.classLoader?.getResource("openui/1.0/$name")) {
            "openui/1.0/$name is missing from the test resources"
        }.readText()
}

/** The `expected.json` projection of a snapshot: the fixture format, not a product API. */
private fun GenUiSnapshot.toSummaryJson(): JsonObject =
    buildJsonObject {
        put("root", root?.toJson() ?: JsonNull)
        put(
            "errors",
            JsonArray(
                errors.map { error ->
                    buildJsonObject {
                        put("code", JsonPrimitive(error.code.wireName))
                        error.statementId?.let { put("statementId", JsonPrimitive(it)) }
                    }
                },
            ),
        )
        put("unresolved", JsonArray(unresolved.map { JsonPrimitive(it) }))
        put("orphans", JsonArray(orphans.map { JsonPrimitive(it) }))
        put("incomplete", JsonPrimitive(incomplete))
        put("state", JsonObject(state.mapValues { (_, value) -> value.toJson() }))
    }

private fun JsonElement.short(): String = toString().let { if (it.length <= 160) it else it.take(157) + "..." }
