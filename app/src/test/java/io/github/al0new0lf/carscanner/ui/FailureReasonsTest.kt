package io.github.al0new0lf.carscanner.ui

import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.carscanner.obd.AdapterLink
import io.github.al0new0lf.obd.AdapterErrorException
import io.github.al0new0lf.obd.EcuNotRespondingException
import io.github.al0new0lf.obd.ModuleAddress
import io.github.al0new0lf.obd.ModuleScanReport
import io.github.al0new0lf.obd.ModuleScanResult
import io.github.al0new0lf.obd.NoDataException
import io.github.al0new0lf.obd.ObdException
import io.github.al0new0lf.obd.ObdOptions
import io.github.al0new0lf.obd.ObdProtocol
import io.github.al0new0lf.obd.ObdTimeoutException
import io.github.al0new0lf.obd.ProtocolAttempt
import io.github.al0new0lf.obd.UnansweredModule
import io.github.al0new0lf.obd.simulator.DemoScenario
import io.github.al0new0lf.obd.simulator.SimulatedElm327
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class FailureReasonsTest {

    private val can = ObdProtocol.ISO_15765_4_CAN_11_500
    private val noData = NoDataException("0100")
    private val timeout = ObdTimeoutException("0100")
    private val busError = AdapterErrorException("0100", "BUS INIT: ...ERROR")

    private fun notReached(vararg attempts: Pair<ObdProtocol, ObdException>) =
        EcuNotRespondingException(attempts.map { (protocol, error) -> ProtocolAttempt(protocol, error) })

    private fun unanswered(request: Int, vararg errors: ObdException) =
        UnansweredModule(ModuleAddress(request, request + 8), errors.toList())

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aCarWithTheIgnitionOffIsJustSilent() = runTest {
        val link = AdapterLink(ObdOptions(), timeSource = testScheduler.timeSource) {
            SimulatedElm327(DemoScenario.IGNITION_OFF, clock = { currentTime })
        }
        try {
            link.connect { }
            fail("Connected with the ignition off")
        } catch (e: EcuNotRespondingException) {
            assertEquals(uiText(R.string.msg_connect_car_silent), carNotReachedMessage(e))
            assertEquals(uiText(R.string.msg_reason_car_silent), carNotReachedReason(e))
        } finally {
            link.close()
        }
    }

    @Test
    fun withoutDetailsTheCarIsSilent() {
        assertEquals(uiText(R.string.msg_connect_car_silent), carNotReachedMessage(notReached()))
        assertEquals(uiText(R.string.msg_reason_car_silent), carNotReachedReason(notReached()))
    }

    @Test
    fun anAdapterThatNeverFinishesIsNotBlamedOnTheCar() {
        val e = notReached(can to timeout, can to timeout, ObdProtocol.AUTO to timeout)
        assertEquals(uiText(R.string.msg_connect_adapter_unfinished), carNotReachedMessage(e))
        assertEquals("the adapter didn't finish its reply", carNotReachedReason(e).inEnglish())
    }

    @Test
    fun aCanErrorIsShownUnlessTheSearchHeardNothingEither() {
        val canError = AdapterErrorException("0100", "CAN ERROR")
        val asleep = notReached(can to canError, ObdProtocol.AUTO to AdapterErrorException("0100", "UNABLE TO CONNECT"))
        assertEquals(uiText(R.string.msg_connect_car_silent), carNotReachedMessage(asleep))

        val broken = notReached(can to canError, ObdProtocol.AUTO to canError)
        assertEquals("the adapter replied \"CAN ERROR\"", carNotReachedReason(broken).inEnglish())
    }

    @Test
    fun differentFailuresAreListedOncePerProtocol() {
        val e = notReached(can to noData, can to noData, ObdProtocol.AUTO to busError)
        assertEquals(
            "The adapter works, but it couldn't reach the car. Turn the ignition ON (or start the engine) and retry. " +
                "What was tried: ISO 15765-4 CAN (11 bit, 500 kbps): no answer; " +
                "automatic search: the adapter replied \"BUS INIT: ...ERROR\".",
            carNotReachedMessage(e).inEnglish(),
        )
        assertEquals("the adapter replied \"BUS INIT: ...ERROR\"", carNotReachedReason(e).inEnglish())
    }

    @Test
    fun theAdaptersWordsStayAsTheyAreInEveryLanguage() {
        val odd = AdapterErrorException("0100", "unexpected reply: 7F 01 12")
        assertEquals("the adapter replied \"7F 01 12\"", failureReason(odd).inEnglish())
        assertEquals("l’adaptateur a répondu «\u00A07F 01 12\u00A0»", failureReason(odd).resolve(XmlStrings("fr")))
        assertEquals("ردّ المحوّل بـ «7F 01 12»", failureReason(odd).resolve(XmlStrings("ar")))
    }

    @Test
    fun addressesAreGroupedByReason() {
        val groups = groupByReason(
            listOf(
                unanswered(0x7E1, noData, noData),
                unanswered(0x7E2, timeout, noData),
                unanswered(0x7E3, noData, noData),
            ),
        )
        assertEquals(listOf("no answer", "the adapter didn't finish its reply, no answer"), groups.map { it.reason.inEnglish() })
        assertEquals(listOf(listOf("7E1/7E9", "7E3/7EB"), listOf("7E2/7EA")), groups.map { g -> g.addresses.map(::formatModuleAddress) })
    }

    @Test
    fun aScanTheAdapterSpoiledDoesNotSayThatNoModuleAnswered() {
        val spoiled = listOf(unanswered(0x7E0, timeout, busError), unanswered(0x7E1, timeout, timeout))
        assertEquals(uiText(R.string.msg_modules_not_checked), moduleScanMessage(ModuleScanReport(emptyList(), spoiled)))

        val oneSilent = spoiled + unanswered(0x7E2, timeout, noData)
        assertEquals(uiText(R.string.msg_modules_none_answered), moduleScanMessage(ModuleScanReport(emptyList(), oneSilent)))

        val engine = ModuleScanResult(ModuleAddress.ENGINE, identification = null, faultCodes = null)
        assertNull(moduleScanMessage(ModuleScanReport(listOf(engine), spoiled)))
    }
}
