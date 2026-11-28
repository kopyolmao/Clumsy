package com.kopyolmao.clumsy.data

import android.content.Context
import android.content.SharedPreferences

/** Saved pixel positions for the per-config floating buttons. */
object OverlayPositions {

    private const val PREFS = "clumsy_overlay_positions"

    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    fun load(id: String): Pair<Int, Int>? {
        val stored = prefs ?: return null
        if (!stored.contains("x_$id")) return null
        return stored.getInt("x_$id", 0) to stored.getInt("y_$id", 0)
    }

    fun save(id: String, x: Int, y: Int) {
        prefs?.edit()?.putInt("x_$id", x)?.putInt("y_$id", y)?.apply()
    }

    fun remove(id: String) {
        prefs?.edit()?.remove("x_$id")?.remove("y_$id")?.apply()
    }
}
