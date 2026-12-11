package com.example.security

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import org.json.JSONObject

private const val TAG = "RuntimeFirebase"
private const val PREFS_NAME = "dark_gpt_runtime_firebase"
private const val KEY_JSON = "google_services_json"
private const val KEY_WEB_CLIENT_ID = "default_web_client_id"

data class ParsedFirebaseConfig(
    val apiKey: String,
    val applicationId: String,
    val projectId: String,
    val gcmSenderId: String?,
    val storageBucket: String?,
    val webClientId: String?
)

object RuntimeFirebaseConfig {

    fun ensureInitialized(context: Context): Boolean {
        val appCtx = context.applicationContext
        if (FirebaseApp.getApps(appCtx).isNotEmpty()) {
            return true
        }
        runCatching { FirebaseApp.initializeApp(appCtx) }.getOrNull()?.let {
            return true
        }

        val savedJson = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_JSON, null)
            ?.trim()
            .orEmpty()
        if (savedJson.isBlank()) return false

        return runCatching {
            val parsed = parseGoogleServicesJson(savedJson, appCtx.packageName)
            initializeWithParsed(appCtx, parsed)
            true
        }.onFailure { e ->
            Log.e(TAG, "Failed runtime Firebase initialization from saved config", e)
        }.getOrDefault(false)
    }

    fun applyFromJsonString(context: Context, rawJson: String): Result<Unit> {
        return try {
            val appCtx = context.applicationContext
            val clean = rawJson.trim()
            require(clean.isNotBlank()) { "Please paste valid google-services.json content." }
            val parsed = parseGoogleServicesJson(clean, appCtx.packageName)
            initializeWithParsed(appCtx, parsed)

            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_JSON, clean)
                .putString(KEY_WEB_CLIENT_ID, parsed.webClientId.orEmpty())
                .commit()

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun readJsonFromUri(context: Context, uri: Uri): Result<String> {
        return try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Unable to read selected file.")
            require(bytes.size <= 512_000) { "Selected file is too large for google-services.json." }
            Result.success(bytes.toString(Charsets.UTF_8))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun getSavedWebClientId(context: Context): String? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cached = prefs.getString(KEY_WEB_CLIENT_ID, null)?.takeIf { it.isNotBlank() }
        if (cached != null) return cached
        val raw = prefs.getString(KEY_JSON, null)?.takeIf { it.isNotBlank() } ?: return null
        return runCatching {
            parseGoogleServicesJson(raw, context.packageName).webClientId
        }.getOrNull()
    }

    private fun initializeWithParsed(context: Context, parsed: ParsedFirebaseConfig) {
        if (FirebaseApp.getApps(context).isNotEmpty()) return
        val builder = FirebaseOptions.Builder()
            .setApiKey(parsed.apiKey)
            .setApplicationId(parsed.applicationId)
            .setProjectId(parsed.projectId)
        if (!parsed.gcmSenderId.isNullOrBlank()) {
            builder.setGcmSenderId(parsed.gcmSenderId)
        }
        if (!parsed.storageBucket.isNullOrBlank()) {
            builder.setStorageBucket(parsed.storageBucket)
        }
        FirebaseApp.initializeApp(context, builder.build())
    }

    private fun parseGoogleServicesJson(rawJson: String, packageName: String): ParsedFirebaseConfig {
        val root = JSONObject(rawJson)
        val projectInfo = root.optJSONObject("project_info")
            ?: throw IllegalArgumentException("Missing project_info in google-services.json.")

        val projectId = projectInfo.optString("project_id").trim()
        require(projectId.isNotBlank()) { "Missing project_id in google-services.json." }
        val projectNumber = projectInfo.optString("project_number").trim().ifBlank { null }
        val storageBucket = projectInfo.optString("storage_bucket").trim().ifBlank { null }

        val clients = root.optJSONArray("client")
            ?: throw IllegalArgumentException("Missing client array in google-services.json.")
        require(clients.length() > 0) { "No Android client found in google-services.json." }

        var selectedClient = clients.getJSONObject(0)
        for (i in 0 until clients.length()) {
            val candidate = clients.getJSONObject(i)
            val pkg = candidate.optJSONObject("client_info")
                ?.optJSONObject("android_client_info")
                ?.optString("package_name")
            if (pkg == packageName) {
                selectedClient = candidate
                break
            }
        }

        val appId = selectedClient.optJSONObject("client_info")
            ?.optString("mobilesdk_app_id")
            ?.trim()
            .orEmpty()
        require(appId.isNotBlank()) { "Missing mobilesdk_app_id in google-services.json." }

        val apiKeys = selectedClient.optJSONArray("api_key")
        val apiKey = if (apiKeys != null && apiKeys.length() > 0) {
            apiKeys.getJSONObject(0).optString("current_key").trim()
        } else {
            ""
        }
        require(apiKey.isNotBlank()) { "Missing api_key.current_key in google-services.json." }

        var webClientId: String? = null
        val oauthClients = selectedClient.optJSONArray("oauth_client")
        if (oauthClients != null) {
            for (i in 0 until oauthClients.length()) {
                val entry = oauthClients.getJSONObject(i)
                if (entry.optInt("client_type") == 3) {
                    webClientId = entry.optString("client_id").trim().ifBlank { null }
                    if (webClientId != null) break
                }
            }
        }
        if (webClientId == null) {
            val inviteClients = selectedClient.optJSONObject("services")
                ?.optJSONObject("appinvite_service")
                ?.optJSONArray("other_platform_oauth_client")
            if (inviteClients != null) {
                for (i in 0 until inviteClients.length()) {
                    val entry = inviteClients.getJSONObject(i)
                    if (entry.optInt("client_type") == 3) {
                        webClientId = entry.optString("client_id").trim().ifBlank { null }
                        if (webClientId != null) break
                    }
                }
            }
        }

        return ParsedFirebaseConfig(
            apiKey = apiKey,
            applicationId = appId,
            projectId = projectId,
            gcmSenderId = projectNumber,
            storageBucket = storageBucket,
            webClientId = webClientId
        )
    }
}
