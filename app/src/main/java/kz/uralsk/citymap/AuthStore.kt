package kz.uralsk.citymap

import android.content.Context
import android.util.Base64
import android.util.Patterns
import java.util.UUID
import kz.uralsk.citymap.data.CityGuideDatabase
import kz.uralsk.citymap.data.UserRecord
import kz.uralsk.citymap.security.SecurityVault
import org.json.JSONArray

internal data class UserAccount(
    val id: String,
    val name: String,
    val email: String,
    val createdAt: Long = 0L,
)

internal sealed interface AuthResult {
    data class Success(val account: UserAccount) : AuthResult
    data class Error(val errorRes: Int) : AuthResult
}

/**
 * Хранилище аутентификации и зарегистрированных пользователей:
 * - база зарегистрированных аккаунтов и сессий в SQLite (`users`, `sessions`);
 * - стойкое хеширование паролей PBKDF2WithHmacSHA256 (100 000 итераций, 256-бит соль);
 * - шифрование токена активной сессии через Android Keystore AES-256-GCM;
 * - подпись целостности записей HMAC-SHA256 (обнаружение подмены БД);
 * - защита от перебора паролей (блокировка на 5 минут после 5 неверных попыток).
 */
internal class AuthStore(
    context: Context,
    private val database: CityGuideDatabase,
) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        migrateLegacySharedPrefsAccounts()
    }

    fun registeredUsersCount(): Int = database.countUsers()

    fun currentAccount(): UserAccount? {
        val encryptedToken = prefs.getString(KEY_SESSION_TOKEN_ENC, null)?.ifBlank { null } ?: return null
        val rawToken = SecurityVault.decrypt(encryptedToken) ?: run {
            clearLocalSessionToken()
            return null
        }
        val tokenHash = SecurityVault.sha256Base64(rawToken)
        val userId = database.findValidSessionUserId(tokenHash, System.currentTimeMillis()) ?: run {
            clearLocalSessionToken()
            return null
        }
        val record = database.findUserById(userId) ?: run {
            clearLocalSessionToken()
            return null
        }
        if (!verifyRecordIntegrity(record)) {
            logout()
            return null
        }
        return UserAccount(record.id, record.name, record.email, record.createdAt)
    }

    fun register(name: String, email: String, password: String, confirmPassword: String): AuthResult {
        val cleanName = SecurityVault.sanitizeText(name, maxLength = 40)
        val cleanEmail = email.trim().lowercase()

        if (cleanName.length < 2) return AuthResult.Error(R.string.auth_error_name)
        if (cleanEmail.length > 120 || !Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches()) {
            return AuthResult.Error(R.string.auth_error_email)
        }
        if (!SecurityVault.isStrongPassword(password)) {
            return AuthResult.Error(R.string.auth_error_password_weak)
        }
        if (password != confirmPassword) {
            return AuthResult.Error(R.string.auth_error_password_mismatch)
        }
        if (database.findUserByEmail(cleanEmail) != null) {
            return AuthResult.Error(R.string.auth_error_exists)
        }

        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val salt = SecurityVault.generateSalt()
        val hash = SecurityVault.hashPassword(password, salt)
        val saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP)
        val hashB64 = Base64.encodeToString(hash, Base64.NO_WRAP)
        val mac = computeRecordIntegrity(id, cleanName, cleanEmail, hashB64, saltB64)

        val record = UserRecord(
            id = id,
            name = cleanName,
            email = cleanEmail,
            passwordHash = hashB64,
            passwordSalt = saltB64,
            integrityMac = mac,
            failedAttempts = 0,
            lockedUntil = 0L,
            createdAt = now,
            lastLoginAt = now,
        )
        if (!database.insertUser(record)) {
            return AuthResult.Error(R.string.auth_error_exists)
        }

        issueSession(record.id, now)
        return AuthResult.Success(UserAccount(record.id, record.name, record.email, record.createdAt))
    }

    fun login(email: String, password: String): AuthResult {
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail.length > 120 || !Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches()) {
            return AuthResult.Error(R.string.auth_error_email)
        }
        if (password.isEmpty() || password.length > 128) {
            return AuthResult.Error(R.string.auth_error_credentials)
        }

        val record = database.findUserByEmail(cleanEmail)
            ?: return AuthResult.Error(R.string.auth_error_credentials)

        val now = System.currentTimeMillis()
        if (record.lockedUntil > now) {
            return AuthResult.Error(R.string.auth_error_locked)
        }
        if (!verifyRecordIntegrity(record)) {
            return AuthResult.Error(R.string.auth_error_integrity)
        }

        val valid = SecurityVault.verifyPassword(
            password = password,
            saltBase64 = record.passwordSalt,
            expectedHashBase64 = record.passwordHash,
        ) || SecurityVault.verifyPassword(
            // Поддержка старых аккаунтов, перенесённых с 10 000 итерациями
            password = password,
            saltBase64 = record.passwordSalt,
            expectedHashBase64 = record.passwordHash,
            iterations = LEGACY_PBKDF2_ITERATIONS,
        )

        if (!valid) {
            val attempts = record.failedAttempts + 1
            val lockedUntil = if (attempts >= MAX_FAILED_ATTEMPTS) now + LOCKOUT_DURATION_MS else 0L
            database.recordLoginFailure(record.id, attempts, lockedUntil)
            return AuthResult.Error(
                if (lockedUntil > now) R.string.auth_error_locked else R.string.auth_error_credentials,
            )
        }

        database.recordLoginSuccess(record.id, now)
        issueSession(record.id, now)
        return AuthResult.Success(UserAccount(record.id, record.name, record.email, record.createdAt))
    }

    fun updateCurrentName(newName: String): UserAccount? {
        val cleanName = SecurityVault.sanitizeText(newName, maxLength = 40)
        val current = currentAccount() ?: return null
        if (cleanName.length < 2) return current
        val record = database.findUserById(current.id) ?: return null
        val newMac = computeRecordIntegrity(
            record.id,
            cleanName,
            record.email,
            record.passwordHash,
            record.passwordSalt,
        )
        database.updateUserName(record.id, cleanName, newMac)
        return current.copy(name = cleanName)
    }

    fun logout() {
        val encryptedToken = prefs.getString(KEY_SESSION_TOKEN_ENC, null)
        if (!encryptedToken.isNullOrBlank()) {
            val rawToken = SecurityVault.decrypt(encryptedToken)
            if (rawToken != null) {
                database.deleteSession(SecurityVault.sha256Base64(rawToken))
            }
        }
        clearLocalSessionToken()
    }

    private fun issueSession(userId: String, now: Long) {
        val rawToken = SecurityVault.generateSessionToken()
        val tokenHash = SecurityVault.sha256Base64(rawToken)
        database.createSession(
            tokenHash = tokenHash,
            userId = userId,
            createdAt = now,
            expiresAt = now + SESSION_TTL_MS,
        )
        val encrypted = SecurityVault.encrypt(rawToken)
        if (encrypted != null) {
            prefs.edit().putString(KEY_SESSION_TOKEN_ENC, encrypted).apply()
        }
    }

    private fun clearLocalSessionToken() {
        prefs.edit().remove(KEY_SESSION_TOKEN_ENC).apply()
    }

    private fun computeRecordIntegrity(
        id: String,
        name: String,
        email: String,
        passwordHash: String,
        passwordSalt: String,
    ): String {
        return SecurityVault.signRecord("$id|$name|$email|$passwordHash|$passwordSalt")
    }

    private fun verifyRecordIntegrity(record: UserRecord): Boolean {
        val canonical = "${record.id}|${record.name}|${record.email}|${record.passwordHash}|${record.passwordSalt}"
        return SecurityVault.verifyRecord(canonical, record.integrityMac)
    }

    /**
     * Однократный перенос аккаунтов из старого JSON в SharedPreferences в защищённую таблицу SQLite
     * с последующей очисткой открытых данных из SharedPreferences.
     */
    private fun migrateLegacySharedPrefsAccounts() {
        val raw = prefs.getString(LEGACY_KEY_ACCOUNTS, null)
        val legacyCurrentEmail = prefs.getString(LEGACY_KEY_CURRENT_EMAIL, null)?.trim()?.lowercase()
        if (raw.isNullOrBlank() && legacyCurrentEmail.isNullOrBlank()) return

        var migratedCurrentUserId: String? = null
        if (!raw.isNullOrBlank()) {
            try {
                val array = JSONArray(raw)
                val now = System.currentTimeMillis()
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val email = obj.optString("email").trim().lowercase().ifBlank { continue }
                    val name = SecurityVault.sanitizeText(obj.optString("name"), 40).ifBlank { continue }
                    val salt = obj.optString("salt").ifBlank { continue }
                    val hash = obj.optString("hash").ifBlank { continue }
                    val existing = database.findUserByEmail(email)
                    val userId = existing?.id ?: UUID.randomUUID().toString()
                    if (existing == null) {
                        val mac = computeRecordIntegrity(userId, name, email, hash, salt)
                        database.insertUser(
                            UserRecord(
                                id = userId,
                                name = name,
                                email = email,
                                passwordHash = hash,
                                passwordSalt = salt,
                                integrityMac = mac,
                                failedAttempts = 0,
                                lockedUntil = 0L,
                                createdAt = now,
                                lastLoginAt = now,
                            ),
                        )
                    }
                    if (email == legacyCurrentEmail) {
                        migratedCurrentUserId = userId
                    }
                }
            } catch (_: Exception) {
                // Игнорируем повреждённые устаревшие записи
            }
        }

        prefs.edit()
            .remove(LEGACY_KEY_ACCOUNTS)
            .remove(LEGACY_KEY_CURRENT_EMAIL)
            .apply()

        if (migratedCurrentUserId != null && prefs.getString(KEY_SESSION_TOKEN_ENC, null).isNullOrBlank()) {
            issueSession(migratedCurrentUserId, System.currentTimeMillis())
        }
    }

    private companion object {
        const val PREFS_NAME = "city_guide_auth"
        const val KEY_SESSION_TOKEN_ENC = "session_token_enc"
        const val LEGACY_KEY_ACCOUNTS = "accounts_json"
        const val LEGACY_KEY_CURRENT_EMAIL = "current_email"

        const val LEGACY_PBKDF2_ITERATIONS = 10_000
        const val MAX_FAILED_ATTEMPTS = 5
        const val LOCKOUT_DURATION_MS = 5L * 60L * 1000L // 5 минут
        const val SESSION_TTL_MS = 30L * 24L * 60L * 60L * 1000L // 30 дней
    }
}
