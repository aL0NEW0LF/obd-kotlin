package io.github.al0new0lf.obd.signalsets

import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Decodes real replies recorded by OBDb contributors and compares them with the values the OBDb
 * expects (resources/obdb, CC BY-SA 4.0: see the README there).
 */
class ObdbTestCasesTest {

    private val dir = File(assertNotNull(javaClass.getResource("/obdb/seat-ibiza")).toURI())
    private val signalSet = SignalSet.parse(File(dir, "default-excerpt.json").readText())

    @Test
    fun everyRecordedReplyDecodesToTheExpectedValue() {
        val files = File(dir, "test_cases").listFiles().orEmpty().sortedBy { it.name }
        assertEquals(8, files.size)
        var checked = 0
        for (file in files) {
            // <year>-<hdr>.<rax>.22<DID>.yaml
            val (header, reply, request) = file.name.substringAfter('-').removeSuffix(".yaml").split('.')
            val command = signalSet.commands.single {
                it.header == header && it.receiveAddress == reply && it.request == hexBytes(request)
            }
            for (case in parseCases(file.readText())) {
                val frame = hexBytes(case.response.drop(3)) // drop the 3-digit CAN ID
                assertEquals(0, frame[0] shr 4, "${file.name}: single frames only")
                val payload = frame.subList(1, 1 + frame[0])
                assertEquals(command.request, listOf(payload[0] - 0x40) + payload.subList(1, command.request.size))
                val data = payload.drop(command.request.size)

                for ((id, expected) in case.expected) {
                    val value = command.signals.single { it.id == id }.decode(data)
                    if (expected == null) {
                        assertNull(value.value, "${file.name} ${case.response}")
                    } else {
                        val actual = assertNotNull(value.value, "${file.name} ${case.response}")
                        assertTrue(abs(actual - expected) < 1e-6 * maxOf(1.0, abs(expected)), "${file.name} ${case.response}: $actual != $expected")
                    }
                    checked++
                }
            }
        }
        assertEquals(33, checked)
    }

    @Test
    fun theExcerptsCommandsCanAllBeSent() {
        assertTrue(signalSet.commands.all { it.address != null })
        assertEquals("engine", signalSet.moduleType(signalSet.commands.first { it.header == "7E0" }, 2012))
        assertNull(signalSet.moduleType(signalSet.commands.first { it.header == "714" }, 2012))
    }

    private class Case(val response: String, val expected: Map<String, Double?>)

    /** Just enough of YAML for these files: a list of `expected_values` maps and `response` strings. */
    private fun parseCases(yaml: String): List<Case> {
        val cases = mutableListOf<Case>()
        var expected = mutableMapOf<String, Double?>()
        for (line in yaml.lines()) {
            val trimmed = line.trim()
            when {
                trimmed == "- expected_values:" -> expected = mutableMapOf()
                trimmed.startsWith("response:") -> {
                    val response = trimmed.substringAfter(':').trim().trim('\'', '"')
                    cases += Case(response, expected)
                }
                line.startsWith("    ") && ':' in trimmed -> {
                    val value = trimmed.substringAfter(':').trim()
                    expected[trimmed.substringBefore(':')] = if (value == "null") null else value.toDouble()
                }
                trimmed.isEmpty() || trimmed.startsWith("command_id:") || trimmed == "test_cases:" -> Unit
                else -> fail("Unexpected line: $line")
            }
        }
        return cases
    }

    private fun hexBytes(hex: String): List<Int> = hex.chunked(2).map { it.toInt(16) }
}
