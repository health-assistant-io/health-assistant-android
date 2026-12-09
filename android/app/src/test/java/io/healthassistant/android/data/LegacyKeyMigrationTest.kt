package io.healthassistant.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BUG-012 — the legacy plaintext passphrase store is migrated into the
 * Keystore-backed encrypted store and removed, and resolution fails closed only
 * when neither a secure store nor a legacy key exists.
 */
class LegacyKeyMigrationTest {
    private class Fakes(
        var encrypted: String? = null,
        var secureAvailable: Boolean = true,
        var plain: String? = null,
    ) {
        val encryptedWrites = mutableListOf<String>()
        var plainDeletes = 0

        val stores =
            LegacyKeyMigration.Stores(
                readEncrypted = {
                    if (!secureAvailable) throw SecureStorageUnavailableException()
                    encrypted
                },
                readPlain = { plain },
                writeEncrypted = { encryptedWrites += it },
                deletePlain = {
                    plainDeletes++
                    plain = null
                },
            )
    }

    @Test
    fun `legacy key is migrated into encrypted storage and removed from plaintext`() {
        val fakes = Fakes(encrypted = null, plain = "legacy-base64")

        val outcome = LegacyKeyMigration.resolve(fakes.stores)

        assertEquals(LegacyKeyMigration.Outcome.Use("legacy-base64", migrated = true), outcome)
        assertEquals(listOf("legacy-base64"), fakes.encryptedWrites)
        assertEquals(1, fakes.plainDeletes)
    }

    @Test
    fun `encrypted key present is a no-op`() {
        val fakes = Fakes(encrypted = "enc-base64", plain = null)

        val outcome = LegacyKeyMigration.resolve(fakes.stores)

        assertEquals(LegacyKeyMigration.Outcome.Use("enc-base64", migrated = false), outcome)
        assertTrue(fakes.encryptedWrites.isEmpty())
        assertEquals(0, fakes.plainDeletes)
    }

    @Test
    fun `no legacy key and no secure storage fails closed`() {
        val fakes = Fakes(secureAvailable = false, plain = null)

        val outcome = LegacyKeyMigration.resolve(fakes.stores)

        assertEquals(LegacyKeyMigration.Outcome.SecureStorageUnavailable, outcome)
        assertTrue(fakes.encryptedWrites.isEmpty())
    }

    @Test
    fun `legacy key without the secure store is degraded and left for the next launch`() {
        val fakes = Fakes(secureAvailable = false, plain = "legacy-base64")

        val outcome = LegacyKeyMigration.resolve(fakes.stores)

        assertEquals(
            LegacyKeyMigration.Outcome.Use("legacy-base64", migrated = false, degraded = true),
            outcome,
        )
        assertTrue(fakes.encryptedWrites.isEmpty())
        assertEquals("plaintext key must not be deleted before it can be migrated", 0, fakes.plainDeletes)
    }

    @Test
    fun `fresh install with an empty secure store generates a new key`() {
        val fakes = Fakes(encrypted = null, plain = null)

        val outcome = LegacyKeyMigration.resolve(fakes.stores)

        assertEquals(LegacyKeyMigration.Outcome.Generate, outcome)
        assertTrue(fakes.encryptedWrites.isEmpty())
    }
}
