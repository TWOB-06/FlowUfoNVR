package com.example.flowufodvr

import android.content.Context

object SettingsStore {
    private const val PREFS = "flowufo_settings"

    fun setScale(ctx: Context, scale: Int) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt("scale", scale).apply()
    }

    fun getScale(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("scale", 1)

    fun setOrientation(ctx: Context, mode: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString("orientation", mode).apply()
    }

    fun getOrientation(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("orientation", "auto") ?: "auto"

    fun setInputUrls(ctx: Context, urls: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString("input_urls", urls).apply()
    }

    fun getInputUrls(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("input_urls", "") ?: ""
}
