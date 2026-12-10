package com.offlinegpt.app.standalone.utils

import android.content.Context
import org.robolectric.RuntimeEnvironment
import com.offlinegpt.app.standalone.api.ApiProviderManager
import com.offlinegpt.app.standalone.api.ApiTokenVault
import com.offlinegpt.app.standalone.api.CustomApiConnection
import com.offlinegpt.app.standalone.api.CustomApiModelConfig
import com.offlinegpt.app.standalone.api.CustomApiStore
import com.offlinegpt.app.standalone.api.WebSearchPrefs
import com.offlinegpt.app.standalone.chat.codelab.AesGcmSecretCipher
import com.offlinegpt.app.standalone.sd.SdNpuZipExtractor
import com.offlinegpt.app.standalone.services.HfParallelDownloader
import okhttp3.Call
import okhttp3.Connection
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SecurityHardeningTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        val testKey = ByteArray(32) { (it * 7 + 13).toByte() }
        DeviceSecretCipher.setCipherForTesting(AesGcmSecretCipher(testKey))
    }

    @After
    fun tearDown() {
        DeviceSecretCipher.setCipherForTesting(null)
    }

    // ── F-01: NetworkTransportPolicy ──

    @Test
    fun privateLanHostDetectionAcceptsRfc1918AndRejectsSpoofedOrPublic() {
        assertTrue(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("127.0.0.1"))
        assertTrue(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("localhost"))
        assertTrue(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("::1"))
        assertTrue(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("10.0.0.5"))
        assertTrue(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("172.16.0.1"))
        assertTrue(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("172.31.255.254"))
        assertTrue(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("192.168.1.42"))
        assertTrue(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("ollama.local"))

        // Spoofed prefixes, metadata IP, unspecified, public IPs/domains MUST be rejected
        assertFalse(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("192.168.evil.com"))
        assertFalse(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("10.0.0.1.attacker.com"))
        assertFalse(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("172.32.0.1"))
        assertFalse(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("169.254.169.254"))
        assertFalse(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("0.0.0.0"))
        assertFalse(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("8.8.8.8"))
        assertFalse(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("api.openai.com"))
    }

    @Test
    fun httpsOrPrivateLanInterceptorBlocksPublicHttpAndAllowsLanHttp() {
        val interceptor = NetworkTransportPolicy.httpsOrPrivateLanInterceptor()

        // Public HTTPS passes
        val httpsResp = interceptor.intercept(FakeChain("https://api.openai.com/v1/models"))
        assertEquals(200, httpsResp.code)

        // Private LAN HTTP (Ollama / LM Studio) passes
        val lanResp = interceptor.intercept(FakeChain("http://192.168.1.42:11434/v1/models"))
        assertEquals(200, lanResp.code)
        val loopbackResp = interceptor.intercept(FakeChain("http://127.0.0.1:8080/v1/models"))
        assertEquals(200, loopbackResp.code)

        // Public HTTP MUST be blocked
        for (blocked in listOf(
            "http://api.openai.com/v1/chat/completions",
            "http://192.168.evil.com/v1/models",
            "http://169.254.169.254/latest/meta-data/",
            "http://8.8.8.8/",
        )) {
            try {
                interceptor.intercept(FakeChain(blocked))
                fail("Expected IOException for public HTTP URL: $blocked")
            } catch (_: IOException) {
                // expected
            }
        }
    }

    @Test
    fun httpsOnlyInterceptorBlocksAllHttpIncludingLoopback() {
        val interceptor = NetworkTransportPolicy.httpsOnlyInterceptor()
        assertEquals(200, interceptor.intercept(FakeChain("https://huggingface.co/model.gguf")).code)
        for (blocked in listOf("http://huggingface.co/model.gguf", "http://192.168.1.1/file", "http://127.0.0.1/file")) {
            try {
                interceptor.intercept(FakeChain(blocked))
                fail("Expected IOException for cleartext URL: $blocked")
            } catch (_: IOException) {
                // expected
            }
        }
    }

    // ── F-03: Secret Encryption & Lossless Migration ──

    @Test
    fun webSearchPrefsMigratesLegacyPlaintextKeysLosslessly() {
        val rawPrefs = context.getSharedPreferences(WebSearchPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        rawPrefs.edit()
            .putString("brave_api_key", "BSA_legacy_brave_secret_123")
            .putString("tavily_api_key", "tvly_legacy_tavily_secret_456")
            .commit()

        assertEquals("BSA_legacy_brave_secret_123", WebSearchPrefs.getBraveApiKey(context))
        assertEquals("tvly_legacy_tavily_secret_456", WebSearchPrefs.getTavilyApiKey(context))

        val storedBrave = rawPrefs.getString("brave_api_key", null)
        val storedTavily = rawPrefs.getString("tavily_api_key", null)
        assertTrue(DeviceSecretCipher.isEncrypted(storedBrave))
        assertTrue(DeviceSecretCipher.isEncrypted(storedTavily))
        assertFalse(storedBrave!!.contains("BSA_legacy"))
        assertFalse(storedTavily!!.contains("tvly_legacy"))

        // Second read after migration still returns exact original secrets
        assertEquals("BSA_legacy_brave_secret_123", WebSearchPrefs.getBraveApiKey(context))
        assertEquals("tvly_legacy_tavily_secret_456", WebSearchPrefs.getTavilyApiKey(context))
    }

    @Test
    fun apiTokenVaultMigratesLegacyPlaintextMapLosslessly() {
        val rawPrefs = context.getSharedPreferences("ApiTokenVault", Context.MODE_PRIVATE)
        rawPrefs.edit()
            .putString("tokens_json", """{"github":"ghp_legacy_secret_999"}""")
            .commit()

        val (resolved, missing) = ApiTokenVault.resolvePlaceholders(context, "Bearer {{github}}")
        assertEquals("Bearer ghp_legacy_secret_999", resolved)
        assertTrue(missing.isEmpty())

        val stored = rawPrefs.getString("tokens_json", null)
        assertTrue(DeviceSecretCipher.isEncrypted(stored))
        assertFalse(stored!!.contains("ghp_legacy_secret_999"))

        // Adding a new token keeps old token intact and encrypted
        ApiTokenVault.saveToken(context, "slack", "xoxb_new_secret_777")
        val storedAfter = rawPrefs.getString("tokens_json", null)
        assertTrue(DeviceSecretCipher.isEncrypted(storedAfter))
        assertFalse(storedAfter!!.contains("xoxb_new_secret_777"))
        assertEquals(
            "ghp_legacy_secret_999|xoxb_new_secret_777",
            ApiTokenVault.resolvePlaceholders(context, "{{github}}|{{slack}}").first,
        )
    }

    @Test
    fun apiProviderManagerMigratesLegacyCustomConnectionApiKeyLosslessly() {
        val rawPrefs = context.getSharedPreferences("api_provider_prefs", Context.MODE_PRIVATE)
        val legacyStore = CustomApiStore(
            version = 1,
            connections = listOf(
                CustomApiConnection(
                    id = "c_test1",
                    displayName = "My Server",
                    baseUrl = "https://api.example.com/v1",
                    apiKey = "sk-legacy-provider-secret-xyz",
                    models = listOf(
                        CustomApiModelConfig(
                            id = "m_1",
                            remoteModelId = "gpt-test",
                            displayName = "GPT Test",
                            visionEnabled = false,
                            thinkingEnabled = false,
                        ),
                    ),
                ),
            ),
        )
        rawPrefs.edit()
            .putString("custom_connections", com.google.gson.Gson().toJson(legacyStore))
            .commit()

        val loaded = ApiProviderManager.getCustomConnections(context)
        assertEquals(1, loaded.size)
        assertEquals("sk-legacy-provider-secret-xyz", loaded.first().apiKey)
        assertEquals("https://api.example.com/v1", loaded.first().baseUrl)

        val storedJson = rawPrefs.getString("custom_connections", null).orEmpty()
        assertFalse("Plaintext API key must not remain on disk", storedJson.contains("sk-legacy-provider-secret-xyz"))
        assertTrue("Encrypted prefix must be stored", storedJson.contains(DeviceSecretCipher.PREFIX))

        // Re-read returns exact original key and config
        val reloaded = ApiProviderManager.getApiConfig(context, "c_test1")
        assertNotNull(reloaded)
        assertEquals("sk-legacy-provider-secret-xyz", reloaded!!.apiKey)
        assertEquals("gpt-test", reloaded.selectedModelId)
    }

    // ── F-04: SHA-256 Normalization & File Digest ──

    @Test
    fun hfParallelDownloaderNormalizesAndComputesSha256() {
        val valid = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        assertEquals(valid, HfParallelDownloader.normalizeSha256("\"$valid\""))
        assertEquals(valid, HfParallelDownloader.normalizeSha256(valid.uppercase()))
        // 40-char git SHA-1 or multipart ETag must NOT be treated as SHA-256
        assertNull(HfParallelDownloader.normalizeSha256("\"da39a3ee5e6b4b0d3255bfef95601890afd80709\""))
        assertNull(HfParallelDownloader.normalizeSha256("\"d41d8cd98f00b204e9800998ecf8427e-4\""))

        val tmp = File.createTempFile("sha256_test", ".bin")
        try {
            tmp.writeBytes(ByteArray(0))
            assertEquals(valid, HfParallelDownloader.computeFileSha256(tmp))
        } finally {
            tmp.delete()
        }
    }

    // ── Zip-Slip Defense in SdNpuZipExtractor ──

    @Test
    fun sdNpuZipExtractorBlocksTraversalAndExtractsValidArchive() {
        val tempRoot = File(context.cacheDir, "zip_slip_test_${System.nanoTime()}").apply { mkdirs() }
        val targetDir = File(tempRoot, "target").apply { mkdirs() }
        val maliciousZip = File(tempRoot, "evil.zip")
        val validZip = File(tempRoot, "good.zip")
        try {
            ZipOutputStream(FileOutputStream(maliciousZip)).use { zos ->
                zos.putNextEntry(ZipEntry("../../escaped.txt"))
                zos.write("pwned".toByteArray())
                zos.closeEntry()
            }
            try {
                SdNpuZipExtractor.unzip(maliciousZip, targetDir)
                fail("Expected IOException for Zip Slip entry")
            } catch (_: IOException) {
                // expected
            }
            assertFalse(File(tempRoot, "escaped.txt").exists())

            ZipOutputStream(FileOutputStream(validZip)).use { zos ->
                zos.putNextEntry(ZipEntry("nested/weights.bin"))
                zos.write("hello-model".toByteArray())
                zos.closeEntry()
            }
            SdNpuZipExtractor.unzip(validZip, targetDir)
            val extracted = File(targetDir, "weights.bin")
            assertTrue(extracted.isFile)
            assertEquals("hello-model", extracted.readText())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private class FakeChain(url: String) : Interceptor.Chain {
        private val req = Request.Builder().url(url).build()
        override fun request(): Request = req
        override fun proceed(request: Request): Response = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body("ok".toResponseBody(null))
            .build()
        override fun connection(): Connection? = null
        override fun call(): Call = throw UnsupportedOperationException()
        override fun connectTimeoutMillis(): Int = 1000
        override fun withConnectTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        override fun readTimeoutMillis(): Int = 1000
        override fun withReadTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        override fun writeTimeoutMillis(): Int = 1000
        override fun withWriteTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
    }
}
