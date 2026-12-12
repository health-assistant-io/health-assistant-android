package io.healthassistant.shared.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put

/** The two passcode lengths the server accepts (no "off" this wave). */
enum class SharePasscodeLength(val digits: Int) {
    SIX(6),
    EIGHT(8),
    ;

    fun toggled(): SharePasscodeLength = if (this == SIX) EIGHT else SIX

    companion object {
        fun fromDigits(digits: Int): SharePasscodeLength = if (digits == 8) EIGHT else SIX
    }
}

/** The expiry choices: 7 is the default, 30 the maximum. */
data class ShareExpiryOption(
    val days: Int,
    val maximum: Boolean = false,
)

val SHARE_EXPIRY_OPTIONS: List<ShareExpiryOption> =
    listOf(
        ShareExpiryOption(days = 7),
        ShareExpiryOption(days = 14),
        ShareExpiryOption(days = 30, maximum = true),
    )

const val SHARE_DEFAULT_EXPIRY_DAYS: Int = 7

enum class ShareLinkStatus {
    ACTIVE,
    EXPIRED,
    REVOKED,
    LOCKED,
    ;

    companion object {
        fun fromWire(raw: String?): ShareLinkStatus =
            when (raw?.lowercase()) {
                "expired" -> EXPIRED
                "revoked" -> REVOKED
                "locked" -> LOCKED
                else -> ACTIVE
            }
    }
}

/**
 * Local wire DTOs for the bridge's share routes. The passcode is plaintext in
 * the creation answer only; no list row ever carries a token or its prefix.
 */
@Serializable
data class ShareLinkCreateRequest(
    @SerialName("expiry_days") val expiryDays: Int = SHARE_DEFAULT_EXPIRY_DAYS,
    @SerialName("passcode_length") val passcodeLength: Int = 6,
)

@Serializable
data class ShareLinkCreated(
    val id: String,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
    val status: String = "active",
    @SerialName("max_attempts") val maxAttempts: Int? = null,
    @SerialName("lockout_minutes") val lockoutMinutes: Int? = null,
    val url: String,
    val passcode: String,
    val since: String? = null,
    val locale: String? = null,
)

@Serializable
data class ShareLinkRow(
    val id: String,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
    val status: String = "active",
    @SerialName("max_attempts") val maxAttempts: Int? = null,
    @SerialName("lockout_minutes") val lockoutMinutes: Int? = null,
) {
    val statusWord: ShareLinkStatus get() = ShareLinkStatus.fromWire(status)
}

@Serializable
data class ShareLinksEnvelope(
    val data: List<ShareLinkRow> = emptyList(),
)

sealed interface ShareCreateResult {
    data class Created(val link: ShareLinkCreated) : ShareCreateResult

    data object FeatureDisabled : ShareCreateResult

    data object NotPermitted : ShareCreateResult

    data class Unavailable(val code: String? = null) : ShareCreateResult
}

sealed interface ShareListResult {
    data class Rows(val rows: List<ShareLinkRow>) : ShareListResult

    data object FeatureDisabled : ShareListResult

    data object NotPermitted : ShareListResult

    data class Unavailable(val code: String? = null) : ShareListResult
}

sealed interface ShareRevokeResult {
    data object Revoked : ShareRevokeResult

    data object NotFound : ShareRevokeResult

    data object FeatureDisabled : ShareRevokeResult

    data object NotPermitted : ShareRevokeResult

    data class Unavailable(val code: String? = null) : ShareRevokeResult
}

sealed interface SummaryPdfResult {
    data class Pdf(val bytes: ByteArray) : SummaryPdfResult

    data object FeatureDisabled : SummaryPdfResult

    data object NotPermitted : SummaryPdfResult

    data class Unavailable(val code: String? = null) : SummaryPdfResult
}

interface ShareGateway {
    suspend fun create(
        expiryDays: Int,
        passcodeLength: SharePasscodeLength,
        since: String?,
        locale: String?,
    ): ShareCreateResult

    suspend fun list(): ShareListResult

    suspend fun revoke(id: String): ShareRevokeResult
}

fun shareCreateRequest(
    expiryDays: Int,
    passcodeLength: SharePasscodeLength,
    since: String?,
    locale: String?,
): JsonObject =
    kotlinx.serialization.json.buildJsonObject {
        put("expiry_days", expiryDays)
        put("passcode_length", passcodeLength.digits)
        since?.takeIf { it.isNotBlank() }?.let { put("since", it) }
        locale?.takeIf { it.isNotBlank() }?.let { put("locale", it) }
    }

/** The visible code, grouped with a plain space: `482 913`, `4829 1301`. */
fun groupedPasscode(digits: String): String {
    val clean = digits.filter(Char::isDigit)
    if (clean.length <= 6) return clean.chunked(3).joinToString(" ")
    return clean.chunked(4).joinToString(" ")
}

/** TalkBack reads one digit at a time: `4 8 2 9 1 3`. */
fun spokenPasscode(digits: String): String = digits.filter(Char::isDigit).toList().joinToString(" ")

/** Only the digits leave the app when the patient shares the code. */
fun shareableCode(digits: String): String = digits.filter(Char::isDigit)

