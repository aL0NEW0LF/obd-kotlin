package io.github.al0new0lf.carscanner.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class UnitsTest {

    private val metric = Units()
    private val us = Units(DistanceUnit.Miles, TemperatureUnit.Fahrenheit, PressureUnit.Psi)

    @Test
    fun metricShowsTheCarsValuesAsTheyAre() {
        assertEquals(Measure("90", "°C"), metric.show("90", "°C"))
        assertEquals(Measure("101", "kPa"), metric.show("101", "kPa"))
        assertEquals(Measure("50", "km/h"), metric.show("50", "km/h"))
    }

    @Test
    fun convertsEachQuantityToTheChosenUnit() {
        assertEquals(Measure("194", "°F"), us.show("90", "°C"))
        assertEquals(Measure("-40", "°F"), us.show("-40", "°C"))
        assertEquals(Measure("31", "mph"), us.show("50", "km/h"))
        assertEquals(Measure("1243", "mi"), us.show("2000", "km"))
        assertEquals(Measure("14.6", "psi"), us.show("101", "kPa"))
    }

    @Test
    fun keepsThePrecisionOfTheValueForTheSizeOfTheNewUnit() {
        assertEquals(Measure("98.6", "°F"), us.show("37.0", "°C"))
        // A bigger unit needs more decimals to say as much: 101 kPa is 1.01 bar.
        assertEquals(Measure("1.01", "bar"), Units(pressure = PressureUnit.Bar).show("101", "kPa"))
        // A smaller one, fewer.
        assertEquals(Measure("250", "kPa"), metric.show("2.50", "bar"))
        assertEquals(Measure("30", "psi"), us.show("2.1", "bar"))
    }

    @Test
    fun valuesFromTheOtherSystemAreConvertedToo() {
        // OBDb definitions may be in imperial units.
        assertEquals(Measure("100", "°C"), metric.show("212", "°F"))
        assertEquals(Measure("97", "km/h"), metric.show("60", "mph"))
    }

    @Test
    fun leavesAloneWhatIsntANumberOrAConvertedUnit() {
        assertEquals(Measure("PARK", ""), us.show("PARK", ""))
        assertEquals(Measure("on", "°C"), us.show("on", "°C"))
        assertEquals(Measure("812", "rpm"), us.show("812", "rpm"))
        assertEquals(Measure("12.6", "V"), us.show("12.6", "V"))
        assertEquals(Measure("00:01:15", ""), us.show("00:01:15", ""))
    }

    @Test
    fun neverShowsMinusZero() {
        assertEquals(Measure("0", "°F"), us.show("-18", "°C")) // -0.4 °F
        assertEquals(Measure("0.0", "°F"), us.show("-17.8", "°C")) // -0.04 °F
        assertEquals(Measure("-0.2", "°F"), us.show("-17.9", "°C"))
        assertEquals(Measure("0", "mph"), us.show("-0", "km/h"))
    }

    @Test
    fun liveReadingsKeepTheirPlaceholder() {
        val missing = LiveReading("—", "", available = false)
        assertSame(missing, us.show(missing))
        assertEquals(LiveReading("194", "°F"), us.show(LiveReading("90", "°C")))
    }

    @Test
    fun chartsGetTheNumberAndSymbol() {
        assertEquals(194.0, us.convert(90.0, "°C"), 1e-9)
        assertEquals(812.0, us.convert(812.0, "rpm"), 0.0)
        assertEquals("mph", us.symbol("km/h"))
        assertEquals("rpm", us.symbol("rpm"))
        assertEquals("km/h", metric.symbol("km/h"))
    }

    @Test
    fun distancesInSentencesAreWholeUnits() {
        assertEquals("1873 km", DistanceUnit.Kilometers.text(1873).inEnglish())
        assertEquals("1164 mi", DistanceUnit.Miles.text(1873).inEnglish())
        assertEquals("1164 ميل", DistanceUnit.Miles.text(1873).resolve(XmlStrings("ar")))
    }
}
