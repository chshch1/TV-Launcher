package com.csc.mitv.apps

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * The layout built into the APK (`assets/layout.json`): Home's order, its folders, the hidden apps,
 * and the names typed for apps and inputs. A fresh install starts from it instead of the first-run
 * order, so a TV wiped or a copy installed on a second set comes back the way it was arranged.
 *
 * The file has the same shape the phone page exports (`/api/layout/export`), so a layout arranged
 * on one TV can be dropped into `app/src/main/assets/layout.json` and shipped in the next APK.
 * Keys that are not installed are kept in `order`, as they are on Home: they return in place once
 * their app is back.
 */
internal object SeededLayout {
    private const val ASSET = "layout.json"

    class Data(
        val order: List<String>?,
        val hidden: Set<String>?,
        val folders: Map<String, Folder>?,
        val names: Map<String, String>,
        val looks: JSONObject?,
    )

    fun load(context: Context): Data? = runCatching {
        val json = JSONObject(context.assets.open(ASSET).bufferedReader().use { it.readText() })
        Data(
            order = json.optJSONArray("order")?.strings(),
            hidden = json.optJSONArray("hidden")?.strings()?.toSet(),
            folders = json.optJSONArray("folders")?.let { array ->
                (0 until array.length()).associate { i ->
                    val o = array.getJSONObject(i)
                    val id = o.getString("id")
                    id to Folder(id, o.optString("name"), o.optJSONArray("apps")?.strings() ?: emptyList())
                }
            },
            names = json.optJSONObject("app_names")?.let { o ->
                o.keys().asSequence().associateWith { o.optString(it) }.filterValues { it.isNotBlank() }
            } ?: emptyMap(),
            looks = json.optJSONObject("source_looks"),
        )
    }.getOrNull()

    private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }
}