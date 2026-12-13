package io.healthassistant.android.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.SecureRandom

/**
 * Thrown when the Keystore-backed passphrase store is unusable and no legacy
 * plaintext key exists to recover from. Callers must fail closed rather than
 * inventing a new plaintext key.
 */
class SecureStorageUnavailableException(
    message: String = "secure storage unavailable",
) : IllegalStateException(message)

/**
 * Phase C — the SQLCipher passphrase for the on-device Room databases
 * (observation cache + outbox). Generated once (32 random bytes), persisted in
 * `EncryptedSharedPreferences` whose values are sealed by a Keystore-backed
 * [MasterKey] (AES-256-GCM, no user-auth requirement — the app-lock gates app
 * entry, not each DB query). The same passphrase encrypts both DBs.
 *
 * **Measured:** the Keystore read + preference decode costs ~0–1 ms; SQLCipher's
 * PBKDF2 stretch inside the first open costs ~620 ms on a POCO X3. The key
 * design is unchanged — the measured cost is the KDF inside `PRAGMA key`, not
 * the Keystore.
 *
 * **Legacy key migration (BUG-012).** Earlier builds fell back to a plaintext
 * `ha_db_key_plain` store when the Keystore was unavailable. That fallback is
 * removed: an existing legacy passphrase is copied into the encrypted store and
 * deleted from plaintext before it is used. If the encrypted store cannot be
 * opened and no legacy key exists, resolution fails closed
 * ([SecureStorageUnavailableException]) instead of creating a new plaintext key.
 * See [LegacyKeyMigration] for the JVM-tested decision.
 */
object DatabaseKeyProvider {
    private const val TAG = "DatabaseKeyProvider"
    private const val PREFS = "ha_db_key"
    private const val LEGACY_PREFS = "${PREFS}_plain"
    private const val KEY = "sqlcipher_passphrase"

    /**
     * True when the last resolution served a legacy plaintext key because the
     * Keystore-backed store was unavailable. The key is left on disk so the
     * data stays readable; a later launch retries the migration. The app can
     * surface this degraded state (BUG-012). Never exposes key material.
     */
    @Volatile
    var secureStorageDegraded: Boolean = false
        private set

    /** The raw SQLCipher passphrase, migrated from the legacy store if needed,
     *  generating + persisting it on first (fresh-install) call. [mark] receives
     *  the phase boundaries of the Keystore read so the startup breakdown can
     *  attribute the cost without logging key material. */
    fun passphrase(
        context: Context,
        mark: (String) -> Unit = {},
    ): ByteArray {
        val prefs = encryptedPrefs(context, mark)
        val stores =
            LegacyKeyMigration.Stores(
                readEncrypted = {
                    val stored = (prefs ?: throw SecureStorageUnavailableException()).getString(KEY, null)
                    mark("prefs-read")
                    stored
                },
                readPlain = { plainPrefs(context).getString(KEY, null) },
                writeEncrypted = { value ->
                    (prefs ?: throw SecureStorageUnavailableException())
                        .edit()
                        .putString(KEY, value)
                        .commit()
                },
                deletePlain = { context.deleteSharedPreferences(LEGACY_PREFS) },
            )
        return when (val outcome = LegacyKeyMigration.resolve(stores)) {
            is LegacyKeyMigration.Outcome.Use -> {
                secureStorageDegraded = outcome.degraded
                if (outcome.degraded) {
                    Log.w(
                        TAG,
                        "secure storage unavailable; serving the legacy database key; " +
                            "migration retries on the next launch (no key material logged)",
                    )
                }
                Base64.decode(outcome.key, Base64.NO_WRAP).also { mark("decode") }
            }
            LegacyKeyMigration.Outcome.Generate -> {
                secureStorageDegraded = false
                val generated = ByteArray(32).also { SecureRandom().nextBytes(it) }
                (prefs ?: throw SecureStorageUnavailableException())
                    .edit()
                    .putString(KEY, Base64.encodeToString(generated, Base64.NO_WRAP))
                    .commit()
                generated.also { mark("decode") }
            }
            LegacyKeyMigration.Outcome.SecureStorageUnavailable ->
                throw SecureStorageUnavailableException()
        }
    }

    /** Null when the Keystore-backed store cannot be created (e.g. a corrupted
     *  Keystore); callers then recover a legacy key or fail closed. */
    private fun encryptedPrefs(
        context: Context,
        mark: (String) -> Unit = {},
    ): SharedPreferences? =
        runCatching {
            val masterKey =
                MasterKey
                    .Builder(context, "ha_db_master_key")
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
            mark("keystore")
            EncryptedSharedPreferences
                .create(
                    context,
                    PREFS,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                ).also { mark("prefs") }
        }.getOrNull()

    private fun plainPrefs(context: Context): SharedPreferences = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
}

/**
 * The pure legacy-key decision, over four tiny seams so it is JVM-testable with
 * fakes ([Stores.readEncrypted] is allowed to throw when secure storage is
 * unavailable):
 *
 * 1. encrypted key present → use it (no-op; a stale legacy key is left alone);
 * 2. encrypted store open but empty + legacy key present → copy it into the
 *    encrypted store, delete the plaintext entry, use it;
 * 3. encrypted store open but empty + no legacy key → [Outcome.Generate]
 *    (fresh install);
 * 4. encrypted store unavailable + legacy key present → [Outcome.Use] with
 *    `degraded = true`: serve the legacy key but leave it on disk so migration
 *    can retry on the next launch (the caller logs + surfaces the degraded
 *    state);
 * 5. encrypted store unavailable + no legacy key → [Outcome.SecureStorageUnavailable]
 *    (fail closed — never create a new plaintext key).
 */
internal object LegacyKeyMigration {
    class Stores(
        val readEncrypted: () -> String?,
        val readPlain: () -> String?,
        val writeEncrypted: (String) -> Unit,
        val deletePlain: () -> Unit,
    )

    sealed interface Outcome {
        data class Use(
            val key: String,
            val migrated: Boolean,
            /** True when the secure store is unavailable and this legacy key is
             *  being served temporarily (migration retries on the next launch). */
            val degraded: Boolean = false,
        ) : Outcome

        data object Generate : Outcome

        data object SecureStorageUnavailable : Outcome
    }

    fun resolve(stores: Stores): Outcome {
        val encrypted = runCatching { stores.readEncrypted() }
        if (encrypted.isSuccess) {
            val key = encrypted.getOrNull()
            if (key != null) return Outcome.Use(key, migrated = false)
            val legacy = stores.readPlain()
            if (legacy != null) {
                stores.writeEncrypted(legacy)
                stores.deletePlain()
                return Outcome.Use(legacy, migrated = true)
            }
            return Outcome.Generate
        }
        val legacy = stores.readPlain()
        if (legacy != null) return Outcome.Use(legacy, migrated = false, degraded = true)
        return Outcome.SecureStorageUnavailable
    }
}
