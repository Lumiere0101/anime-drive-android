package com.lumiere.animedrive.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OAuthConfigParserTest {

    @Test
    fun `parses rclone conf snippet with gdrive section and nested token json`() {
        val snippet = """
            [gdrive]
            type = drive
            client_id = sample-client-id.apps.googleusercontent.com
            client_secret = sample-client-secret
            scope = drive
            token = {"access_token":"ya29.sample_access","token_type":"Bearer","refresh_token":"1//0gSampleRefresh","expiry":"2026-12-29T12:00:00+07:00"}
            team_drive =
        """.trimIndent()

        val creds = OAuthConfigParser.parse(snippet)
        assertEquals("sample-client-id.apps.googleusercontent.com", creds.clientId)
        assertEquals("sample-client-secret", creds.clientSecret)
        assertEquals("1//0gSampleRefresh", creds.refreshToken)
        assertEquals("ya29.sample_access", creds.accessToken)
        assertTrue(creds.expiresAtEpochMs > 0L)
    }

    @Test
    fun `parses simple json format`() {
        val rawJson = """
            {
              "client_id": "json-client-id.apps.googleusercontent.com",
              "client_secret": "json-secret",
              "refresh_token": "1//0gJsonRefresh"
            }
        """.trimIndent()

        val creds = OAuthConfigParser.parse(rawJson)
        assertEquals("json-client-id.apps.googleusercontent.com", creds.clientId)
        assertEquals("json-secret", creds.clientSecret)
        assertEquals("1//0gJsonRefresh", creds.refreshToken)
        assertEquals("", creds.accessToken)
        assertEquals(0L, creds.expiresAtEpochMs)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `throws when refresh_token is missing`() {
        OAuthConfigParser.parse("""{"client_id":"only-id","client_secret":"only-secret"}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `throws when client_id is missing`() {
        OAuthConfigParser.parse("""token = {"refresh_token":"1//missing-client"}""")
    }
}
