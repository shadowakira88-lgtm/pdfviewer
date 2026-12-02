package com.elena.pdfviewer

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class RecentFile(
    val uri: String,
    val name: String,
    val time: Long,
    val page: Int,
    val pages: Int
)

/** Senarai fail terkini + halaman terakhir dibaca, disimpan dalam SharedPreferences. */
class RecentStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("recent", Context.MODE_PRIVATE)

    fun all(): List<RecentFile> {
        return try {
            val arr = JSONArray(prefs.getString("list", "[]"))
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                RecentFile(
                    o.getString("uri"),
                    o.getString("name"),
                    o.getLong("time"),
                    o.optInt("page", 0),
                    o.optInt("pages", 0)
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun save(list: List<RecentFile>) {
        val arr = JSONArray()
        list.take(30).forEach {
            arr.put(
                JSONObject()
                    .put("uri", it.uri)
                    .put("name", it.name)
                    .put("time", it.time)
                    .put("page", it.page)
                    .put("pages", it.pages)
            )
        }
        prefs.edit().putString("list", arr.toString()).apply()
    }

    fun find(uri: String): RecentFile? = all().firstOrNull { it.uri == uri }

    fun touch(uri: String, name: String, pages: Int) {
        val old = find(uri)
        val rest = all().filter { it.uri != uri }
        save(listOf(RecentFile(uri, name, System.currentTimeMillis(), old?.page ?: 0, pages)) + rest)
    }

    fun setPage(uri: String, page: Int) {
        save(all().map { if (it.uri == uri) it.copy(page = page) else it })
    }

    fun replace(oldUri: String, newUri: String, name: String) {
        save(all().map { if (it.uri == oldUri) it.copy(uri = newUri, name = name) else it })
    }

    fun remove(uri: String) {
        save(all().filter { it.uri != uri })
    }
}
