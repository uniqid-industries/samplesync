package com.uniqidindustries.samplesync

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.io.File

/** Just the storage of an app: a folder, and the preferences as maps by name. */
class FakeContext(private val dir: File) : ContextWrapper(null) {
    val preferences = HashMap<String, MutableMap<String, String>>()

    override fun getApplicationContext(): Context = this
    override fun getFilesDir(): File = dir
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = Preferences(preferences.getOrPut(name) { HashMap() })

    private class Preferences(private val map: MutableMap<String, String>) : SharedPreferences {
        override fun getString(key: String, other: String?) = map[key] ?: other
        override fun contains(key: String) = key in map
        override fun getAll() = map
        override fun edit() = Editor(map)
        override fun getStringSet(key: String, other: MutableSet<String>?) = TODO()
        override fun getInt(key: String, other: Int) = TODO()
        override fun getLong(key: String, other: Long) = TODO()
        override fun getFloat(key: String, other: Float) = TODO()
        override fun getBoolean(key: String, other: Boolean) = TODO()
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) = TODO()
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) = TODO()
    }

    private class Editor(private val map: MutableMap<String, String>) : SharedPreferences.Editor {
        private val changes = LinkedHashMap<String, String?>()

        override fun putString(key: String, value: String?) = apply { changes[key] = value } // null removes, as in Android
        override fun remove(key: String) = putString(key, null)
        override fun commit(): Boolean { apply(); return true }
        override fun apply() = changes.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
        override fun clear() = TODO()
        override fun putStringSet(key: String, value: MutableSet<String>?) = TODO()
        override fun putInt(key: String, value: Int) = TODO()
        override fun putLong(key: String, value: Long) = TODO()
        override fun putFloat(key: String, value: Float) = TODO()
        override fun putBoolean(key: String, value: Boolean) = TODO()
    }
}
