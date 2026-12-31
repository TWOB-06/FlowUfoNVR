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

    fun setRecordOnActivity(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean("record_on_activity", enabled).apply()
    }

    fun getRecordOnActivity(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean("record_on_activity", false)

    fun setSensitivity(ctx: Context, percent: Int) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt("sensitivity", percent).apply()
    }

    fun getSensitivity(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt("sensitivity", 15)
}
