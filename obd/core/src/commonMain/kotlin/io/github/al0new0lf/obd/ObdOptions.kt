package io.github.al0new0lf.obd

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** OBD-II bus protocols, with their ELM327 protocol number (`ATSPn`). */
public enum class ObdProtocol(public val elmNumber: Char, public val displayName: String) {
    AUTO('0', "automatic search"),
    SAE_J1850_PWM('1', "SAE J1850 PWM"),
    SAE_J1850_VPW('2', "SAE J1850 VPW"),
    ISO_9141_2('3', "ISO 9141-2"),
    ISO_14230_4_KWP_5BAUD('4', "ISO 14230-4 KWP (5 baud init)"),
    ISO_14230_4_KWP_FAST('5', "ISO 14230-4 KWP (fast init)"),
    ISO_15765_4_CAN_11_500('6', "ISO 15765-4 CAN (11 bit, 500 kbps)"),
    ISO_15765_4_CAN_29_500('7', "ISO 15765-4 CAN (29 bit, 500 kbps)"),
    ISO_15765_4_CAN_11_250('8', "ISO 15765-4 CAN (11 bit, 250 kbps)"),
    ISO_15765_4_CAN_29_250('9', "ISO 15765-4 CAN (29 bit, 250 kbps)"),
}

/** Settings for [ObdClient]. */
public class ObdOptions(
    /**
     * Protocols tried in order by [ObdClient.connect]. The default tries CAN 11-bit 500 kbps first,
     * used by most cars from about 2008 on (selecting it directly is faster and more reliable with
     * clone adapters than the search), then falls back to the adapter's automatic search.
     */
    public val protocols: List<ObdProtocol> = listOf(ObdProtocol.ISO_15765_4_CAN_11_500, ObdProtocol.AUTO),
    /**
     * Allows requests that change the car's state: clearing fault codes (mode 04), mode 08 tests and
     * UDS writes, routines, resets and security access. Off by default, so an app or a console can't
     * do this by accident.
     */
    public val allowWrites: Boolean = false,
    /** How long to wait for a reply to a normal request. */
    public val commandTimeout: Duration = 5.seconds,
    /** How long the adapter's automatic protocol search may take (it tries each protocol in turn). */
    public val searchTimeout: Duration = 20.seconds,
)
