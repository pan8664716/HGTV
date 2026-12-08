// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.host

import android.content.Context
import android.os.Build
import com.hgtv.star.content.api.PluginSettingsStore

/**
 * 按插件 id 隔离的 SharedPreferences 设置存储。
 *
 * 每个动态插件拥有独立的偏好文件，卸载时一并清理，避免多插件键值冲突或残留。
 */
internal class SharedPrefsPluginSettingsStore(
    context: Context,
    pluginId: String,
) : PluginSettingsStore {
    private val prefsName = prefsNameFor(pluginId)
    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override fun getString(key: String?, defaultValue: String?): String? {
        if (key == null) return defaultValue
        return prefs.getString(key, defaultValue)
    }

    override fun getBoolean(key: String?, defaultValue: Boolean): Boolean {
        if (key == null) return defaultValue
        return prefs.getBoolean(key, defaultValue)
    }

    override fun getFloat(key: String?, defaultValue: Float): Float {
        if (key == null) return defaultValue
        return prefs.getFloat(key, defaultValue)
    }

    override fun putString(key: String?, value: String?) {
        if (key == null) return
        prefs.edit().apply {
            if (value == null) remove(key) else putString(key, value)
        }.apply()
    }

    override fun putBoolean(key: String?, value: Boolean) {
        if (key == null) return
        prefs.edit().putBoolean(key, value).apply()
    }

    override fun putFloat(key: String?, value: Float) {
        if (key == null) return
        prefs.edit().putFloat(key, value).apply()
    }

    override fun remove(key: String?) {
        if (key == null) return
        prefs.edit().remove(key).apply()
    }

    override fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        private val SAFE_ID = Regex("[^A-Za-z0-9._-]")

        fun prefsNameFor(pluginId: String): String =
            "hgtv_plugin_settings_${pluginId.trim().replace(SAFE_ID, "_")}"

        fun clearForPlugin(context: Context, pluginId: String) {
            val app = context.applicationContext
            val name = prefsNameFor(pluginId)
            app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().apply()
            if (Build.VERSION.SDK_INT >= 24) {
                app.deleteSharedPreferences(name)
            }
        }
    }
}
