package me.timschneeberger.rootlessjamesdsp.apo

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

enum class ApoFilterType { PK, LS, HS, LP, HP, LPQ, HPQ, NO, AP, BP, LSC, HSC, IIR }
enum class ApoChannel { ALL, L, R }

data class ApoFilter(
    val type: ApoFilterType,
    val frequencyHz: Double,
    val gainDb: Double = 0.0,
    val q: Double = 0.7071,
    val channel: ApoChannel = ApoChannel.ALL,
    val enabled: Boolean = true,
    val biquad: DoubleArray? = null
)

data class ApoConfig(
    val preampDb: Double = 0.0,
    val filters: List<ApoFilter> = emptyList(),
    val delayLeftMs: Double = 0.0,
    val delayRightMs: Double = 0.0,
    val copyRules: List<String> = emptyList(),
    val graphicEq: List<Pair<Double, Double>> = emptyList(),
    val deviceRules: List<String> = emptyList(),
    val unsupported: List<String> = emptyList(),
    val limiterDb: Double? = null,
    val stereoWidth: Double = 1.0,
    val balance: Double = 0.0,
    val loudnessDb: Double = 0.0
) {
    val preampGain: Double get() = 10.0.pow(preampDb / 20.0)
}

object ApoConfigParser {
    private fun num(s: String?): Double? = s?.toDoubleOrNull()

    fun parse(text: String, sampleRate: Double = 48000.0): ApoConfig {
        var preamp = 0.0
        var delayL = 0.0
        var delayR = 0.0
        var channel = ApoChannel.ALL
        var limiter: Double? = null
        var width = 1.0
        var balance = 0.0
        var loudness = 0.0
        val filters = mutableListOf<ApoFilter>()
        val copy = mutableListOf<String>()
        val graphic = mutableListOf<Pair<Double, Double>>()
        val devices = mutableListOf<String>()
        val unsupported = mutableListOf<String>()
        val vars = mutableMapOf(
            "sampleRate" to sampleRate,
            "inputChannelCount" to 2.0,
            "outputChannelCount" to 2.0
        )
        // If/ElseIf/Else stack: each entry = branch currently active, any branch taken
        val stack = mutableListOf<Pair<Boolean, Boolean>>()
        fun active(): Boolean = stack.all { it.first }

        fun evalExpr(expr: String): Boolean {
            val e = expr.trim()
            val m = Regex("""(\w+)\s*(==|!=|>=|<=|>|<)\s*(-?[\d.]+)""").find(e)
            if (m != null) {
                val left = vars[m.groupValues[1]] ?: return false
                val right = m.groupValues[3].toDouble()
                return when (m.groupValues[2]) {
                    "==" -> left == right
                    "!=" -> left != right
                    ">=" -> left >= right
                    "<=" -> left <= right
                    ">" -> left > right
                    else -> left < right
                }
            }
            if (e.contains("stage", true)) return true
            if (e.contains("deviceName", true)) return true
            return true
        }

        fun valueAfter(line: String, key: String): Double? {
            val m = Regex("""(?i)$key\s+(-?[\d.]+)""").find(line)
            return num(m?.groupValues?.get(1))
        }

        text.lineSequence().map { it.substringBefore('#').trim() }
            .filter { it.isNotEmpty() }.forEach { line ->
                val lower = line.lowercase()
                when {
                    lower.startsWith("if:") -> {
                        val cond = evalExpr(line.substringAfter(':'))
                        stack += cond to cond
                    }
                    lower.startsWith("elseif:") -> {
                        if (stack.isNotEmpty()) {
                            val (_, taken) = stack.removeAt(stack.lastIndex)
                            val cond = !taken && evalExpr(line.substringAfter(':'))
                            stack += cond to (taken || cond)
                        }
                    }
                    lower.startsWith("else:") -> {
                        if (stack.isNotEmpty()) {
                            val (_, taken) = stack.removeAt(stack.lastIndex)
                            stack += (!taken) to true
                        }
                    }
                    lower.startsWith("endif") -> {
                        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
                    }
                    !active() -> Unit
                    lower.startsWith("eval:") -> {
                        val m = Regex("""(\w+)\s*=\s*(-?[\d.]+)""").find(line)
                        if (m != null) vars[m.groupValues[1]] = m.groupValues[2].toDouble()
                    }
                    lower.startsWith("stage:") -> devices += line
                    lower.startsWith("device:") -> devices += line
                    lower.startsWith("include:") -> devices += line
                    lower.startsWith("channel:") -> {
                        val v = line.substringAfter(':').trim().uppercase()
                        channel = when {
                            v == "L" || v == "1" || v == "FL" -> ApoChannel.L
                            v == "R" || v == "2" || v == "FR" -> ApoChannel.R
                            else -> ApoChannel.ALL
                        }
                    }
                    lower.startsWith("preamp:") -> {
                        val v = Regex("""(-?[\d.]+)""").find(line.substringAfter(':'))
                        preamp += num(v?.groupValues?.get(1)) ?: 0.0
                    }
                    lower.startsWith("filter") -> {
                        val on = !Regex("""(?i):\s*OFF\b""").containsMatchIn(line)
                        val typeToken = Regex("""(?i):\s*(?:ON|OFF)\s+([A-Z]+)""")
                            .find(line)?.groupValues?.get(1)?.uppercase()
                        if (typeToken == "IIR") {
                            val coeffs = Regex("""-?[\d.]+(?:[eE]-?\d+)?""")
                                .findAll(line.substringAfter("IIR", line))
                                .map { it.value.toDouble() }.toList()
                            if (coeffs.size >= 6 && coeffs[3] != 0.0) {
                                val a0 = coeffs[3]
                                filters += ApoFilter(
                                    ApoFilterType.IIR, 1000.0, channel = channel, enabled = on,
                                    biquad = doubleArrayOf(
                                        coeffs[0] / a0, coeffs[1] / a0, coeffs[2] / a0,
                                        coeffs[4] / a0, coeffs[5] / a0
                                    )
                                )
                            } else unsupported += line
                        } else {
                            val type = when (typeToken) {
                                "PK", "PEQ" -> ApoFilterType.PK
                                "LS" -> ApoFilterType.LS
                                "HS" -> ApoFilterType.HS
                                "LSC" -> ApoFilterType.LSC
                                "HSC" -> ApoFilterType.HSC
                                "LP" -> ApoFilterType.LP
                                "HP" -> ApoFilterType.HP
                                "LPQ" -> ApoFilterType.LPQ
                                "HPQ" -> ApoFilterType.HPQ
                                "NO" -> ApoFilterType.NO
                                "AP" -> ApoFilterType.AP
                                "BP" -> ApoFilterType.BP
                                else -> null
                            }
                            val fc = valueAfter(line, "Fc")
                            if (type == null || fc == null) unsupported += line else {
                                var q = valueAfter(line, "Q")
                                val bw = Regex("""(?i)BW\s+Oct\s+([\d.]+)""").find(line)
                                    ?.groupValues?.get(1)?.toDoubleOrNull()
                                if (q == null && bw != null && bw > 0) {
                                    val p = 2.0.pow(bw)
                                    q = sqrt(p) / (p - 1.0)
                                }
                                val slope = valueAfter(line, "S")
                                if (q == null && slope != null && slope > 0) {
                                    q = 1.0 / sqrt(2.0) * slope.coerceIn(0.3, 2.0)
                                }
                                filters += ApoFilter(
                                    type = type,
                                    frequencyHz = fc,
                                    gainDb = valueAfter(line, "Gain") ?: 0.0,
                                    q = q ?: 0.7071,
                                    channel = channel,
                                    enabled = on
                                )
                            }
                        }
                    }
                    lower.startsWith("delay:") -> {
                        val rest = line.substringAfter(':')
                        val ms = Regex("""([\d.]+)\s*ms""", RegexOption.IGNORE_CASE)
                            .find(rest)?.groupValues?.get(1)?.toDoubleOrNull()
                        val samples = Regex("""([\d.]+)\s*samples""", RegexOption.IGNORE_CASE)
                            .find(rest)?.groupValues?.get(1)?.toDoubleOrNull()
                        val value = ms ?: samples?.let { it * 1000.0 / sampleRate } ?: 0.0
                        when (channel) {
                            ApoChannel.L -> delayL = value
                            ApoChannel.R -> delayR = value
                            ApoChannel.ALL -> { delayL = value; delayR = value }
                        }
                    }
                    lower.startsWith("copy:") -> copy += line.substringAfter(':').trim()
                    lower.startsWith("graphiceq:") -> {
                        Regex("""(-?[\d.]+)\s+(-?[\d.]+)""")
                            .findAll(line.substringAfter(':')).forEach {
                                graphic += it.groupValues[1].toDouble() to it.groupValues[2].toDouble()
                            }
                    }
                    lower.startsWith("loudnesscorrection:") -> {
                        loudness = valueAfter(line, "State") ?: 1.0
                        val ref = valueAfter(line, "ReferenceLevel")
                        if (ref != null) loudness = ((ref + 20.0) / 20.0).coerceIn(0.0, 2.0)
                    }
                    lower.startsWith("convolution:") -> unsupported += line
                    lower.startsWith("vstplugin:") -> unsupported += line
                    // ---- Supra custom commands ----
                    lower.startsWith("supralimiter:") ->
                        limiter = Regex("""(-?[\d.]+)""").find(line.substringAfter(':'))
                            ?.groupValues?.get(1)?.toDoubleOrNull()
                    lower.startsWith("suprawidth:") -> {
                        val v = Regex("""(-?[\d.]+)""").find(line.substringAfter(':'))
                            ?.groupValues?.get(1)?.toDoubleOrNull() ?: 100.0
                        width = if (v > 3.0) v / 100.0 else v
                    }
                    lower.startsWith("suprabalance:") ->
                        balance = (Regex("""(-?[\d.]+)""").find(line.substringAfter(':'))
                            ?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0).coerceIn(-100.0, 100.0) / 100.0
                    lower.startsWith("suprabass:") -> {
                        val g = Regex("""(-?[\d.]+)""").find(line.substringAfter(':'))
                            ?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
                        filters += ApoFilter(ApoFilterType.LS, 80.0, g, 0.7071, channel)
                    }
                    lower.startsWith("supratreble:") -> {
                        val g = Regex("""(-?[\d.]+)""").find(line.substringAfter(':'))
                            ?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
                        filters += ApoFilter(ApoFilterType.HS, 8000.0, g, 0.7071, channel)
                    }
                    lower.startsWith("supramono:") -> {
                        if (lower.contains("on")) copy += "L=0.5*L+0.5*R R=0.5*L+0.5*R"
                    }
                    lower.startsWith("supraswap:") -> {
                        if (lower.contains("on")) copy += "L=R R=L"
                    }
                    else -> unsupported += line
                }
            }
        return ApoConfig(
            preamp, filters, delayL, delayR, copy, graphic, devices, unsupported,
            limiter, width, balance, loudness
        )
    }
}
