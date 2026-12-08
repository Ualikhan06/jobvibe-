package com.stackradar.app.data

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class AuthUser(
    val email: String,
    val fullName: String,
    val accessToken: String
)

sealed class AuthResult {
    data class Success(val user: AuthUser) : AuthResult()
    data class Info(val message: String) : AuthResult()
    data class Error(val message: String) : AuthResult()
}

class SupabaseAuthRepository(context: Context) {

    private val supabaseUrl = "https://tidgmaxrmkkdhxzkljno.supabase.co"
    private val supabaseKey = "sb_publishable_muZgzlRBFgGcvSRKUOBVQw_4GxoOewv"

    private val prefs = context.getSharedPreferences("jobvibe_auth", Context.MODE_PRIVATE)
    private val client = OkHttpClient.Builder().build()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    fun getSavedUser(): AuthUser? {
        val token = prefs.getString("token", null) ?: return null
        val email = prefs.getString("email", null) ?: return null
        val name = prefs.getString("name", "") ?: ""
        return AuthUser(email = email, fullName = name, accessToken = token)
    }

    fun saveUser(user: AuthUser) {
        prefs.edit()
            .putString("token", user.accessToken)
            .putString("email", user.email)
            .putString("name", user.fullName)
            .apply()
    }

    fun logout() {
        prefs.edit().clear().apply()
    }

    suspend fun signIn(email: String, password: String): AuthResult = withContext(Dispatchers.IO) {
        val payload = JsonObject().apply {
            addProperty("email", email.trim())
            addProperty("password", password)
        }
        val req = Request.Builder()
            .url("$supabaseUrl/auth/v1/token?grant_type=password")
            .header("apikey", supabaseKey)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        executeAuthRequest(req, email.trim(), fallbackName = "")
    }

    suspend fun signUp(email: String, password: String, fullName: String): AuthResult = withContext(Dispatchers.IO) {
        val meta = JsonObject().apply {
            addProperty("full_name", fullName.trim())
        }
        val payload = JsonObject().apply {
            addProperty("email", email.trim())
            addProperty("password", password)
            add("data", meta)
        }
        val req = Request.Builder()
            .url("$supabaseUrl/auth/v1/signup")
            .header("apikey", supabaseKey)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        executeAuthRequest(req, email.trim(), fallbackName = fullName.trim(), isSignUp = true)
    }

    private fun executeAuthRequest(
        req: Request,
        emailInput: String,
        fallbackName: String,
        isSignUp: Boolean = false
    ): AuthResult {
        return try {
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val json = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull()

                if (!resp.isSuccessful) {
                    val errMsg = json?.get("error_description")?.asString
                        ?: json?.get("msg")?.asString
                        ?: json?.get("message")?.asString
                        ?: "Ошибка авторизации (HTTP ${resp.code})"
                    return@use AuthResult.Error(errMsg)
                }

                val token = json?.get("access_token")?.asString
                if (!token.isNullOrBlank()) {
                    val userObj = json.getAsJsonObject("user")
                    val userEmail = userObj?.get("email")?.asString ?: emailInput
                    val metaName = userObj?.getAsJsonObject("user_metadata")?.get("full_name")?.asString
                    val finalName = metaName?.takeIf { it.isNotBlank() } ?: fallbackName
                    val user = AuthUser(email = userEmail, fullName = finalName, accessToken = token)
                    saveUser(user)
                    AuthResult.Success(user)
                } else if (isSignUp) {
                    AuthResult.Info("Аккаунт создан! Подтвердите email по ссылке в письме (или отключите Confirm email в Supabase) и войдите.")
                } else {
                    AuthResult.Error("Не удалось получить токен сессии")
                }
            }
        } catch (e: Exception) {
            AuthResult.Error("Ошибка сети: ${e.localizedMessage ?: "проверьте интернет"}")
        }
    }
}
