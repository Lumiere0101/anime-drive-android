package com.lumiere.animedrive.data.remote

import com.lumiere.animedrive.data.prefs.OAuthCredentials
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.OffsetDateTime

@Serializable
private data class SimpleOAuthJsonDto(
    @SerialName("client_id") val clientId: String? = null,
    @SerialName("client_secret") val clientSecret: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("access_token") val accessToken: String? = null,
    val expiry: String? = null,
    @SerialName("expires_at_epoch_ms") val expiresAtEpochMs: Long? = null,
)

@Serializable
private data class RcloneNestedTokenDto(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    val expiry: String? = null,
)

/**
 * Parses either:
 * 1) rclone.conf snippet (with or without [gdrive] section header):
 *      [gdrive]
 *      type = drive
 *      client_id = ...
 *      client_secret = ...
 *      token = {"access_token":"...","token_type":"Bearer","refresh_token":"...","expiry":"..."}
 * 2) Simple JSON object:
 *      {"client_id":"...","client_secret":"...","refresh_token":"..."}
 */
object OAuthConfigParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(rawInput: String): OAuthCredentials {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) {
            throw IllegalArgumentException("Input kosong. Tempelkan snippet rclone.conf atau JSON OAuth terlebih dahulu.")
        }

        return if (trimmed.startsWith("{")) {
            parseSimpleJson(trimmed)
        } else {
            parseRcloneSnippet(trimmed)
        }
    }

    private fun parseSimpleJson(rawJson: String): OAuthCredentials {
        val dto = try {
            json.decodeFromString<SimpleOAuthJsonDto>(rawJson)
        } catch (exc: Exception) {
            throw IllegalArgumentException("Format JSON OAuth tidak valid: ${exc.message}")
        }

        val clientId = dto.clientId?.trim().orEmpty()
        val clientSecret = dto.clientSecret?.trim().orEmpty()
        val refreshToken = dto.refreshToken?.trim().orEmpty()
        val accessToken = dto.accessToken?.trim().orEmpty()
        val expiresAt = dto.expiresAtEpochMs ?: parseExpiryToEpochMs(dto.expiry)

        validateParsed(clientId, refreshToken)
        return OAuthCredentials(
            clientId = clientId,
            clientSecret = clientSecret,
            refreshToken = refreshToken,
            accessToken = accessToken,
            expiresAtEpochMs = expiresAt,
        )
    }

    private fun parseRcloneSnippet(rawSnippet: String): OAuthCredentials {
        var clientId = ""
        var clientSecret = ""
        var refreshToken = ""
        var accessToken = ""
        var expiresAt = 0L

        val lines = rawSnippet.lines()
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";") || line.startsWith("[")) {
                continue
            }
            val eqIdx = line.indexOf('=')
            if (eqIdx <= 0) continue

            val key = line.substring(0, eqIdx).trim().lowercase()
            val value = line.substring(eqIdx + 1).trim()

            when (key) {
                "client_id" -> clientId = unquote(value)
                "client_secret" -> clientSecret = unquote(value)
                "refresh_token" -> refreshToken = unquote(value)
                "access_token" -> accessToken = unquote(value)
                "token" -> {
                    val tokenDto = try {
                        json.decodeFromString<RcloneNestedTokenDto>(value)
                    } catch (exc: Exception) {
                        throw IllegalArgumentException("Baris 'token = {...}' di rclone.conf bukan JSON valid: ${exc.message}")
                    }
                    if (!tokenDto.refreshToken.isNullOrBlank()) {
                        refreshToken = tokenDto.refreshToken.trim()
                    }
                    if (!tokenDto.accessToken.isNullOrBlank()) {
                        accessToken = tokenDto.accessToken.trim()
                    }
                    if (!tokenDto.expiry.isNullOrBlank()) {
                        expiresAt = parseExpiryToEpochMs(tokenDto.expiry)
                    }
                }
            }
        }

        validateParsed(clientId, refreshToken)
        return OAuthCredentials(
            clientId = clientId,
            clientSecret = clientSecret,
            refreshToken = refreshToken,
            accessToken = accessToken,
            expiresAtEpochMs = expiresAt,
        )
    }

    private fun validateParsed(clientId: String, refreshToken: String) {
        if (refreshToken.isBlank()) {
            throw IllegalArgumentException(
                "Field 'refresh_token' tidak ditemukan. Pastikan baris token={...} atau refresh_token disertakan."
            )
        }
        if (clientId.isBlank()) {
            throw IllegalArgumentException(
                "Field 'client_id' tidak ditemukan. Sertakan client_id dan client_secret dari rclone.conf atau Google OAuth Client."
            )
        }
    }

    private fun unquote(value: String): String {
        val trimmed = value.trim()
        return if (trimmed.length >= 2 &&
            ((trimmed.startsWith("\"") && trimmed.endsWith("\"")) ||
                (trimmed.startsWith("'") && trimmed.endsWith("'")))
        ) {
            trimmed.substring(1, trimmed.length - 1).trim()
        } else {
            trimmed
        }
    }

    internal fun parseExpiryToEpochMs(iso: String?): Long {
        if (iso.isNullOrBlank()) return 0L
        return runCatching { OffsetDateTime.parse(iso.trim()).toInstant().toEpochMilli() }
            .recoverCatching { Instant.parse(iso.trim()).toEpochMilli() }
            .getOrDefault(0L)
    }
}
