package me.timschneeberger.rootlessjamesdsp.apo

import android.content.Context
import java.io.File

/**
 * SupraAPO bridge: reads the APO config from the liveprog preferences,
 * compiles it to an EEL script and writes it into the Liveprog library.
 * Returns the relative script path, or null when SupraAPO is disabled.
 */
object ApoBridge {
    fun prepare(context: Context, sampleRate: Float): String? {
        val prefs = context.getSharedPreferences("dsp_liveprog", Context.MODE_MULTI_PROCESS)
        if (!prefs.getBoolean("apo_enable", false)) return null
        val configText = prefs.getString("apo_config", "") ?: ""
        if (configText.isBlank()) return null
        val rate = if (sampleRate > 0f) sampleRate.toDouble() else 48000.0
        val script = ApoToEelCompiler.compile(ApoConfigParser.parse(configText), rate)
        val dir = File(context.getExternalFilesDir(null), "Liveprog")
        dir.mkdirs()
        File(dir, "SupraAPO.eel").writeText(script)
        return "Liveprog/SupraAPO.eel"
    }
}
