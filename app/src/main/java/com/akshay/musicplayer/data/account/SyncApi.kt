package com.akshay.musicplayer.data.account

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class SyncException(val code: String, message: String, val details: JSONObject? = null) : Exception(message)

/** Talks to the Nuclear sync server. Every call blocks, so use it off the main thread. */
class SyncApi(serverUrl: String, private val token: String? = null) {
    private val baseUrl = normalizeUrl(serverUrl)

    fun get(path: String): JSONObject = request("GET", path, null)

    fun post(path: String, body: JSONObject = JSONObject()): JSONObject = request("POST", path, body)

    fun delete(path: String): JSONObject = request("DELETE", path, null)

    private fun request(method: String, path: String, body: JSONObject?): JSONObject {
        val request = try {
            Request.Builder()
                .url("$baseUrl/v1$path")
                .method(method, body?.toString()?.toRequestBody(JSON))
                .apply { if (token != null) header("Authorization", "Bearer $token") }
                .build()
        } catch (e: IllegalArgumentException) {
            throw SyncException("not_sync_server", e.message.orEmpty())
        }
        try {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                val json = try {
                    JSONObject(text)
                } catch (_: JSONException) {
                    throw SyncException("not_sync_server", "HTTP ${response.code}")
                }
                if (!response.isSuccessful) {
                    throw SyncException(json.optString("error", "other"), json.optString("message"), json)
                }
                return json
            }
        } catch (e: IOException) {
            throw SyncException("unreachable", e.message.orEmpty())
        }
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val client = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()

        fun normalizeUrl(value: String): String {
            val trimmed = value.trim().trimEnd('/')
            return if (trimmed.contains("://")) trimmed else "http://$trimmed"
        }
    }
}
