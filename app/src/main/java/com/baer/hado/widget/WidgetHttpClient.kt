package com.baer.hado.widget

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.baer.hado.data.local.TokenManager
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import com.google.gson.Gson
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Shared OkHttp client for widget code that handles token refresh on 401.
 * Talks to [accountId]'s server, or to the active server when it is null.
 * [timeLimitMs] is the time for everything this client sends, token refresh and retry included.
 */
class WidgetHttpClient(context: Context, accountId: String? = null, timeLimitMs: Long? = null) {

    data class CurrentUserInfo(
        val id: String,
        val isAdmin: Boolean
    )

    private val tokenManager = TokenManager(context)
    private val account: TokenManager.Account? = tokenManager.account(accountId)
    private val client get() = sharedClient.also { dropStaleConnections() }
    private val deadline = timeLimitMs?.let { SystemClock.elapsedRealtime() + it }
    private val gson = Gson()

    /** Resolved account, or null when the requested account no longer exists. */
    val accountId: String? get() = account?.id
    val serverUrl: String? get() = account?.serverUrl
    val accessToken: String? get() = account?.accessToken
    val isLoggedIn: Boolean get() = tokenManager.isDemoMode || account?.isLoggedIn == true

    fun hasRemoteSession(): Boolean = account?.isLoggedIn == true

    fun get(path: String): Response? {
        val url = buildUrl(path) ?: return null
        val request = buildRequest(url).get().build()
        return executeWithRefresh(request)
    }

    fun post(path: String, jsonBody: String): Response? {
        val url = buildUrl(path) ?: return null
        val body = jsonBody.toRequestBody("application/json".toMediaType())
        val request = buildRequest(url).post(body).build()
        return executeWithRefresh(request)
    }

    private fun newCall(request: Request): Call = client.newCall(request).also { call ->
        // At least 1 ms, because OkHttp reads 0 as "no limit".
        deadline?.let { call.timeout().timeout((it - SystemClock.elapsedRealtime()).coerceAtLeast(1), TimeUnit.MILLISECONDS) }
    }

    private fun buildUrl(path: String): String? {
        val base = account?.serverUrl ?: return null
        return "${base.trimEnd('/')}/$path"
    }

    private fun buildRequest(url: String): Request.Builder {
        return Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer ${account?.accessToken}")
    }

    /**
     * Proactively refresh token if it expires within the next 60 seconds,
     * avoiding 401 responses that trigger HA "invalid authentication" warnings.
     */
    private fun ensureFreshToken() {
        val account = account ?: return
        val expiresIn = account.tokenExpiry - System.currentTimeMillis()
        if (expiresIn < 60_000 && account.refreshToken != null) {
            Log.d("HAdo", "Token expires in ${expiresIn / 1000}s, proactively refreshing")
            refreshAccessToken()
        }
    }

    private fun executeWithRefresh(request: Request): Response? {
        return try {
            ensureFreshToken()
            // Rebuild request with (possibly refreshed) token
            val currentRequest = request.newBuilder()
                .removeHeader("Authorization")
                .addHeader("Authorization", "Bearer ${account?.accessToken}")
                .build()
            val response = newCall(currentRequest).execute()
            if (response.code == 401 && account?.refreshToken != null) {
                Log.w("HAdo", "Got 401 for ${request.url}, attempting token refresh")
                response.close()
                if (refreshAccessToken()) {
                    Log.d("HAdo", "Token refresh succeeded, retrying request")
                    // Retry with new token
                    val retryRequest = request.newBuilder()
                        .removeHeader("Authorization")
                        .addHeader("Authorization", "Bearer ${account.accessToken}")
                        .build()
                    newCall(retryRequest).execute()
                } else {
                    Log.w("HAdo", "Token refresh failed, returning null")
                    null
                }
            } else {
                response
            }
        } catch (e: Exception) {
            Log.e("HAdo", "Request failed: ${request.url}", e)
            null
        }
    }

    private fun refreshAccessToken(): Boolean {
        val account = account ?: return false
        val serverUrl = account.serverUrl ?: return false
        val refreshToken = account.refreshToken ?: return false

        return try {
            val formBody = okhttp3.FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", refreshToken)
                .add("client_id", "https://home-assistant.io/android")
                .build()

            val request = Request.Builder()
                .url("${serverUrl.trimEnd('/')}/auth/token")
                .post(formBody)
                .build()

            val response = newCall(request).execute()
            if (!response.isSuccessful) {
                val errorBody = response.body?.string()
                Log.w("HAdo", "Token refresh failed: ${response.code} — $errorBody")
                response.close()
                return false
            }

            val body = response.body?.string() ?: return false
            response.close()

            val tokenResponse = gson.fromJson(body, RefreshTokenResponse::class.java)
            account.setTokens(
                accessToken = tokenResponse.accessToken,
                refreshToken = tokenResponse.refreshToken ?: refreshToken,
                expiresAtMillis = System.currentTimeMillis() + (tokenResponse.expiresIn * 1000)
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    private data class RefreshTokenResponse(
        @SerializedName("access_token") val accessToken: String,
        @SerializedName("refresh_token") val refreshToken: String?,
        @SerializedName("expires_in") val expiresIn: Long
    )

    /**
     * Move a todo item via HA WebSocket API (todo/item/move).
     * Blocks the calling thread until complete or timeout.
     * @param entityId The todo list entity (e.g. "todo.shopping_list")
     * @param uid The UID of the item to move
     * @param previousUid The UID of the item to place after, or null for first position
     * @return true if the move succeeded
     */
    fun moveTodoItem(entityId: String, uid: String, previousUid: String?): Boolean {
        return executeAuthenticatedWebSocketCommand("todo/item/move") { id ->
            mutableMapOf<String, Any>(
                "id" to id,
                "type" to "todo/item/move",
                "entity_id" to entityId,
                "uid" to uid
            ).apply {
                if (previousUid != null) {
                    this["previous_uid"] = previousUid
                }
            }
        }
    }

    fun updateTodoListIcon(entityId: String, icon: String?): Boolean {
        return executeAuthenticatedWebSocketCommand("config/entity_registry/update") { id ->
            JsonObject().apply {
                addProperty("id", id)
                addProperty("type", "config/entity_registry/update")
                addProperty("entity_id", entityId)
                if (icon != null) {
                    addProperty("icon", icon)
                } else {
                    add("icon", JsonNull.INSTANCE)
                }
            }
        }
    }

    fun getCurrentUserInfo(): CurrentUserInfo? {
        val account = account ?: return null
        val base = account.serverUrl ?: return null
        ensureFreshToken()
        val token = account.accessToken ?: return null
        val wsUrl = base.trimEnd('/')
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://") + "/api/websocket"

        val currentUser = AtomicReference<CurrentUserInfo?>(null)
        val latch = CountDownLatch(1)

        val request = Request.Builder().url(wsUrl).build()
        client.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val msg = gson.fromJson(text, Map::class.java)
                    when (msg["type"]) {
                        "auth_required" -> {
                            val authMsg = gson.toJson(
                                mapOf(
                                    "type" to "auth",
                                    "access_token" to token
                                )
                            )
                            webSocket.send(authMsg)
                        }
                        "auth_ok" -> {
                            webSocket.send(
                                gson.toJson(
                                    mapOf(
                                        "id" to 1,
                                        "type" to "auth/current_user"
                                    )
                                )
                            )
                        }
                        "auth_invalid" -> {
                            Log.e("HAdo", "WebSocket auth failed: ${msg["message"]}")
                            webSocket.close(1000, null)
                            latch.countDown()
                        }
                        "result" -> {
                            if ((msg["success"] as? Boolean) == true) {
                                val result = msg["result"] as? Map<*, *>
                                val userId = result?.get("id") as? String
                                val isAdmin = result?.get("is_admin") as? Boolean
                                if (userId != null && isAdmin != null) {
                                    currentUser.set(CurrentUserInfo(userId, isAdmin))
                                }
                            } else {
                                Log.e("HAdo", "auth/current_user failed: $text")
                            }
                            webSocket.close(1000, null)
                            latch.countDown()
                        }
                    }
                } catch (e: Exception) {
                    Log.e("HAdo", "WebSocket message error", e)
                    webSocket.close(1000, null)
                    latch.countDown()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e("HAdo", "WebSocket connection failed", t)
                latch.countDown()
            }
        })

        latch.await(10, TimeUnit.SECONDS)
        return currentUser.get()
    }

    private fun executeAuthenticatedWebSocketCommand(
        commandName: String,
        commandBuilder: (Int) -> Any
    ): Boolean {
        val account = account ?: return false
        val base = account.serverUrl ?: return false
        ensureFreshToken()
        val token = account.accessToken ?: return false
        val wsUrl = base.trimEnd('/')
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://") + "/api/websocket"

        val msgId = AtomicInteger(1)
        val success = AtomicBoolean(false)
        val latch = CountDownLatch(1)

        val request = Request.Builder().url(wsUrl).build()
        client.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val msg = gson.fromJson(text, Map::class.java)
                    when (msg["type"]) {
                        "auth_required" -> {
                            val authMsg = gson.toJson(
                                mapOf(
                                    "type" to "auth",
                                    "access_token" to token
                                )
                            )
                            webSocket.send(authMsg)
                        }
                        "auth_ok" -> {
                            val id = msgId.getAndIncrement()
                            webSocket.send(gson.toJson(commandBuilder(id)))
                        }
                        "auth_invalid" -> {
                            Log.e("HAdo", "WebSocket auth failed: ${msg["message"]}")
                            webSocket.close(1000, null)
                            latch.countDown()
                        }
                        "result" -> {
                            val ok = msg["success"] as? Boolean ?: false
                            success.set(ok)
                            if (!ok) {
                                Log.e("HAdo", "$commandName failed: $text")
                            }
                            webSocket.close(1000, null)
                            latch.countDown()
                        }
                    }
                } catch (e: Exception) {
                    Log.e("HAdo", "WebSocket message error", e)
                    webSocket.close(1000, null)
                    latch.countDown()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e("HAdo", "WebSocket connection failed", t)
                latch.countDown()
            }
        })

        latch.await(10, TimeUnit.SECONDS)
        return success.get()
    }

    private companion object {
        /** One connection pool for all clients, so a widget action can reuse the open connection. */
        val sharedClient: OkHttpClient = OkHttpClient.Builder()
            .connectionPool(ConnectionPool(5, MAX_IDLE_MS, TimeUnit.MILLISECONDS))
            .build()

        /** A network can drop an idle connection without telling the phone, and a request on it only times out. */
        const val MAX_IDLE_MS = 30_000L
        var lastUsedAt = 0L

        /** The pool's idle limit stands still while the phone sleeps, elapsedRealtime() does not. */
        @Synchronized
        fun dropStaleConnections() {
            val now = SystemClock.elapsedRealtime()
            if (now - lastUsedAt > MAX_IDLE_MS) sharedClient.connectionPool.evictAll()
            lastUsedAt = now
        }
    }
}
