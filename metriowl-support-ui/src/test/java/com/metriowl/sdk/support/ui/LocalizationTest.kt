package com.metriowl.sdk.support.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class LocalizationTest {
    private fun strings(file: File): Map<String, String> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        return (0 until nodes.length).associate { nodes.item(it).attributes.getNamedItem("name").nodeValue to nodes.item(it).textContent }
    }

    private val english get() = strings(SourceFiles.file("src/main/res/values/strings.xml"))
    private val german get() = strings(SourceFiles.file("src/main/res/values-de/strings.xml"))

    @Test
    fun germanAndEnglishHaveTheSameKeys() {
        assertEquals(english.keys.sorted(), german.keys.sorted())
        assertTrue(english.size > 60)
    }

    @Test
    fun noTextIsEmptyAndPlaceholdersMatch() {
        val en = english
        val de = german
        val placeholder = Regex("%\\d\\$[sd]")
        for ((key, value) in en) {
            assertTrue("$key is empty in English", value.isNotBlank())
            assertTrue("$key is empty in German", de.getValue(key).isNotBlank())
            assertEquals("placeholders of $key", placeholder.findAll(value).map { it.value }.toList(), placeholder.findAll(de.getValue(key)).map { it.value }.toList())
        }
    }

    @Test
    fun germanIsReallyTranslated() {
        val en = english
        val de = german
        // A few words are the same in both languages; most texts must differ.
        val same = en.keys.filter { en.getValue(it) == de.getValue(it) }
        assertTrue("untranslated: $same", same.size <= 8)
    }

    @Test
    fun everyStringUsedInTheCodeExists() {
        val keys = english.keys
        val used = SourceFiles.uiSources().flatMap { Regex("R\\.string\\.(metriowl_\\w+)").findAll(it.readText()).map { m -> m.groupValues[1] }.toList() }.toSet()
        assertTrue(used.isNotEmpty())
        assertEquals(emptySet<String>(), used - keys)
    }

    @Test
    fun stringsAreNotLeftUnused() {
        val used = SourceFiles.uiSources().flatMap { Regex("R\\.string\\.(metriowl_\\w+)").findAll(it.readText()).map { m -> m.groupValues[1] }.toList() }.toSet()
        val unused = english.keys - used
        assertTrue("unused strings: $unused", unused.size <= 12)
    }
}
