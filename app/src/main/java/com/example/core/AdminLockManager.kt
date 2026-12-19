package com.example.core

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

private val Context.adminPrefsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "pindaiktp_admin_lock"
)

data class AdminLockStatus(
    val isConfigured: Boolean = false,
    val isLockEnabled: Boolean = false,
    val username: String = ""
)

/**
 * Manages optional local admin username & password dashboard lock using PBKDF2WithHmacSHA256
 * with per-user random salt. Never stores plaintext passwords or hardcoded credentials.
 */
class AdminLockManager(private val context: Context) {

    private object Keys {
        val USERNAME = stringPreferencesKey("admin_username")
        val PASSWORD_HASH = stringPreferencesKey("admin_password_hash")
        val PASSWORD_SALT = stringPreferencesKey("admin_password_salt")
        val LOCK_ENABLED = booleanPreferencesKey("admin_lock_enabled")
    }

    val lockStatusFlow: Flow<AdminLockStatus> = context.adminPrefsDataStore.data.map { prefs ->
        val username = prefs[Keys.USERNAME].orEmpty()
        val hasHash = !prefs[Keys.PASSWORD_HASH].isNullOrBlank() &&
            !prefs[Keys.PASSWORD_SALT].isNullOrBlank()
        val configured = username.isNotBlank() && hasHash
        AdminLockStatus(
            isConfigured = configured,
            isLockEnabled = configured && (prefs[Keys.LOCK_ENABLED] ?: true),
            username = username
        )
    }

    suspend fun saveCredentials(username: String, password: String): Result<Unit> {
        val cleanUser = username.trim()
        val cleanPass = password
        if (cleanUser.length < 3) {
            return Result.failure(IllegalArgumentException("Username minimal 3 karakter."))
        }
        if (cleanPass.length < 6) {
            return Result.failure(IllegalArgumentException("Password minimal 6 karakter."))
        }
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val hash = deriveHash(cleanPass, salt)
        context.adminPrefsDataStore.edit { prefs ->
            prefs[Keys.USERNAME] = cleanUser
            prefs[Keys.PASSWORD_SALT] = Base64.encodeToString(salt, Base64.NO_WRAP)
            prefs[Keys.PASSWORD_HASH] = Base64.encodeToString(hash, Base64.NO_WRAP)
            prefs[Keys.LOCK_ENABLED] = true
        }
        return Result.success(Unit)
    }

    suspend fun verifyCredentials(username: String, password: String): Boolean {
        val prefs = context.adminPrefsDataStore.data.first()
        val storedUser = prefs[Keys.USERNAME] ?: return false
        val storedSaltB64 = prefs[Keys.PASSWORD_SALT] ?: return false
        val storedHashB64 = prefs[Keys.PASSWORD_HASH] ?: return false
        if (!storedUser.equals(username.trim(), ignoreCase = true)) return false
        val salt = Base64.decode(storedSaltB64, Base64.NO_WRAP)
        val expected = Base64.decode(storedHashB64, Base64.NO_WRAP)
        val actual = deriveHash(password, salt)
        return MessageDigest.isEqual(expected, actual)
    }

    suspend fun setLockEnabled(enabled: Boolean) {
        context.adminPrefsDataStore.edit { prefs ->
            prefs[Keys.LOCK_ENABLED] = enabled
        }
    }

    suspend fun clearCredentials() {
        context.adminPrefsDataStore.edit { prefs ->
            prefs.clear()
        }
    }

    private suspend fun deriveHash(password: String, salt: ByteArray): ByteArray =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_LENGTH_BITS)
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            factory.generateSecret(spec).encoded
        }

    private companion object {
        const val SALT_BYTES = 16
        const val ITERATIONS = 120_000
        const val KEY_LENGTH_BITS = 256
    }
}
