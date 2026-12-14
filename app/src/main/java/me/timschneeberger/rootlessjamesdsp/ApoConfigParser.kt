package me.timschneeberger.rootlessjamesdsp.apo

import kotlin.math.pow

/** SupraAPO: Equalizer APO compatible configuration model. */
enum class ApoFilterType { PK, LS, HS, LP, HP, LPQ, HPQ, NO, AP, BP, LSC, HSC }
enum class ApoChannel { ALL, L, R }

data class ApoFilter(
    val type: ApoFilterType,
    val frequencyHz: Double,
    val gainDb: Double = 0.0,
    val q: Double = 0.7071,
    val channel: ApoChannel = ApoChannel.ALL,
    val enabled: Boolean = true
)

data class ApoConfig(
    val preampDb: Double = 0.0,
    val filters: List<ApoFilter> = emptyList(),
    val delayLeftMs: Double = 0.0,
    val delayRightMs: Double = 0.0,
    val copyRules: List<String> = emptyList(),
    val graphicEq: List<Pair<Double, Double>> = emptyList(),
    val deviceRules: List<String> = emptyList(),
    val unsupported: List<String> = emptyList()
) {
    val preampGain: Double get() = 10.0.pow(preampDb / 20.0)
}

object ApoConfigParser {
    private val filterRegex = Regex(
        """(?i)Filter\s*\d*\s*:\s*(ON|OFF)\s+([A-Z]+)\s+Fc\s+([\d.]+)\s*Hz(?:\s+Gain\s+(-?[\d.]+)\s*dB)?(?:\s+Q\s+([\d.]+))?"""
    )
    private val preampRegex = Regex("""(?i)Preamp\s*:\s*(-?[\d.]+)\s*dB""")
    private val delayRegex = Regex("""(?i)Delay\s*:\s*([\d.]+)\s*ms""")
    private val graphicRegex = Regex("""(-?[\d.]+)\s+(-?[\d.]+)""")

    fun parse(text: String): ApoConfig {
        var preamp = 0.0
        var delayL = 0.0
        var delayR = 0.0
        var channel = ApoChannel.ALL
        val filters = mutableListOf<ApoFilter>()
        val copy = mutableListOf<String>()
        val graphic = mutableListOf<Pair<Double, Double>>()
        val devices = mutableListOf<String>()
        val unsupported = mutableListOf<String>()

        text.lineSequence().map { it.substringBefore('#').trim() }
            .filter { it.isNotEmpty() }.forEach { line ->
                when {
                    line.startsWith("Channel:", true) -> {
                        val v = line.substringAfter(':').trim().uppercase()
                        channel = when {
                            v == "L" || v == "1" -> ApoChannel.L
                            v == "R" || v == "2" -> ApoChannel.R
                            else -> ApoChannel.ALL
                        }
                    }
                    line.startsWith("Preamp:", true) ->
                        preampRegex.find(line)?.let { preamp = it.groupValues[1].toDouble() }
                    line.startsWith("Filter", true) -> {
                        val m = filterRegex.find(line)
                        if (m == null) unsupported += line else {
                            val type = runCatching {
                                ApoFilterType.valueOf(m.groupValues[2].uppercase())
                            }.getOrNull()
                            if (type == null) unsupported += line else filters += ApoFilter(
                                type = type,
                                frequencyHz = m.groupValues[3].toDouble(),
                                gainDb = m.groupValues[4].toDoubleOrNull() ?: 0.0,
                                q = m.groupValues[5].toDoubleOrNull() ?: 0.7071,
                                channel = channel,
                                enabled = m.groupValues[1].equals("ON", true)
                            )
                        }
                    }
                    line.startsWith("Delay:", true) -> {
                        val ms = delayRegex.find(line)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
                        when (channel) {
                            ApoChannel.L -> delayL = ms
                            ApoChannel.R -> delayR = ms
                            ApoChannel.ALL -> { delayL = ms; delayR = ms }
                        }
                    }
                    line.startsWith("Copy:", true) -> copy += line.substringAfter(':').trim()
                    line.startsWith("GraphicEQ:", true) ->
                        graphicRegex.findAll(line.substringAfter(':')).forEach {
                            graphic += it.groupValues[1].toDouble() to it.groupValues[2].toDouble()
                        }
                    line.startsWith("Device:", true) ||
                    line.startsWith("If:", true) ||
                    line.startsWith("ElseIf:", true) ||
                    line.startsWith("EndIf:", true) -> devices += line
                    line.startsWith("Include:", true) -> devices += line
                    else -> unsupported += line
                }
            }
        return ApoConfig(preamp, filters, delayL, delayR, copy, graphic, devices, unsupported)
    }
}
