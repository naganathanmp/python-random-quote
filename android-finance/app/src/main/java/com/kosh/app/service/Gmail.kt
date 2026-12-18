package com.kosh.app.service

import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Gmail through Google sign-in: a read-only token from Google Play services, held by Play services, never stored by Kosh.
 * Google matches this app to the user's OAuth client by package name and signing-key SHA-1, so no client ID is in the code.
 */
object Gmail {
    const val MODE = "gmail"
    const val RENEW = "Gmail access needs renewing: Settings → Change e-mail account → Sign in with Google"
    private const val SCOPE = "https://www.googleapis.com/auth/gmail.readonly"
    private const val API = "https://gmail.googleapis.com/gmail/v1/users/me/"

    val request: AuthorizationRequest get() = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build()

    /** A token when access was granted before; null when the user must approve again on screen. */
    suspend fun token(ctx: Context): String? {
        val r = Identity.getAuthorizationClient(ctx).authorize(request).await()
        return if (r.hasResolution()) null else r.accessToken
    }

    suspend fun get(token: String, path: String): String = withContext(Dispatchers.IO) {
        (URL(API + path).openConnection() as HttpURLConnection).run {
            connectTimeout = 15_000; readTimeout = 60_000
            setRequestProperty("Authorization", "Bearer $token")
            try {
                if (responseCode == 401 || responseCode == 403) error(RENEW)
                if (responseCode != 200) error("Gmail HTTP $responseCode")
                inputStream.bufferedReader().readText()
            } finally { disconnect() }
        }
    }

    suspend fun email(token: String): String = JSONObject(get(token, "profile")).getString("emailAddress")

    /** Message ids matching a Gmail search, newest first. */
    suspend fun list(token: String, query: String, max: Int): List<String> {
        val ids = mutableListOf<String>()
        var page: String? = null
        do {
            val j = JSONObject(get(token, "messages?maxResults=500&q=" + URLEncoder.encode(query, "UTF-8") + (page?.let { "&pageToken=$it" } ?: "")))
            j.optJSONArray("messages")?.let { a -> for (i in 0 until a.length()) ids += a.getJSONObject(i).getString("id") }
            page = j.optString("nextPageToken").ifEmpty { null }
        } while (page != null && ids.size < max)
        return ids.take(max)
    }
}
