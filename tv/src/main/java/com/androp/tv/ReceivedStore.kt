package com.androp.tv

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ReceivedFile(
    val name: String,
    val uri: String,
    val mime: String,
    val size: Long,
    val time: Long,
)

/** The list of received files, newest first, kept in a small JSON file. */
class ReceivedStore private constructor(context: Context) {
    private val file = File(context.filesDir, "received.json")
    private val _files = MutableStateFlow(load())
    val files: StateFlow<List<ReceivedFile>> = _files

    @Synchronized
    fun add(f: ReceivedFile) {
        _files.value = listOf(f) + _files.value
        save()
    }

    @Synchronized
    fun remove(f: ReceivedFile) {
        _files.value = _files.value - f
        save()
    }

    private fun load(): List<ReceivedFile> = try {
        val arr = JSONArray(file.readText())
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            ReceivedFile(o.getString("name"), o.getString("uri"), o.getString("mime"), o.getLong("size"), o.getLong("time"))
        }
    } catch (e: Exception) {
        emptyList()
    }

    private fun save() {
        val arr = JSONArray()
        for (f in _files.value) {
            arr.put(
                JSONObject().put("name", f.name).put("uri", f.uri).put("mime", f.mime)
                    .put("size", f.size).put("time", f.time)
            )
        }
        val tmp = File(file.path + ".tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file)
    }

    companion object {
        @Volatile private var instance: ReceivedStore? = null

        fun get(context: Context): ReceivedStore =
            instance ?: synchronized(this) {
                instance ?: ReceivedStore(context.applicationContext).also { instance = it }
            }
    }
}
