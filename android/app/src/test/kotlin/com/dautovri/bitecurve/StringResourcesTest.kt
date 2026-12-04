package com.dautovri.bitecurve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The generated translations: a converter slip once left labels that were a lone backslash. */
class StringResourcesTest {
    @Test fun noTranslationIsBlank() {
        val files = File("src/main/res").listFiles { f -> f.name.startsWith("values") }!!
            .map { File(it, "strings.xml") }.filter { it.exists() }
        assertTrue(files.size > 40)
        val blank = Regex("<string name=\"([a-z0-9_]+)\"[^>]*>\\s*\\\\?\\s*</string>")
        val found = files.flatMap { file -> blank.findAll(file.readText()).map { "${file.parentFile.name}/${it.groupValues[1]}" } }
        assertEquals(emptyList<String>(), found)
    }
}
