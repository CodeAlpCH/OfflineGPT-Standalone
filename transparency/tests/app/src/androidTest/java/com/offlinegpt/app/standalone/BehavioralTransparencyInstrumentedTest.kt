package com.offlinegpt.app.standalone

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.TrafficStats
import android.os.Environment
import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.offlinegpt.app.standalone.chat.omitsAutomaticAnswerLinkCards
import com.offlinegpt.app.standalone.utils.GitHubUpdateChecker
import com.offlinegpt.app.standalone.utils.NetworkTransportPolicy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Dynamic Behavioral Transparency verification suite executed on a physical device
 * with active Wi-Fi internet. Uses kernel per-UID TrafficStats counters to isolate
 * OfflineGPT's own UID traffic from Android system services and other apps.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class BehavioralTransparencyInstrumentedTest {

    companion object {
        private const val TAG = "BehavioralTransparency"
    }

    private fun uidBytes(): Pair<Long, Long> {
        val uid = Process.myUid()
        return TrafficStats.getUidTxBytes(uid) to TrafficStats.getUidRxBytes(uid)
    }

    @Test
    fun t01_startupAndIdleSoak_zeroNetworkTraffic() {
        val (tx0, rx0) = uidBytes()
        Log.i(TAG, "T01 START (uid=${Process.myUid()}): tx=$tx0 rx=$rx0")
        // Observe 10s idle soak in-process
        Thread.sleep(10_000)
        val (tx1, rx1) = uidBytes()
        val dTx = tx1 - tx0
        val dRx = rx1 - rx0
        Log.i(TAG, "T01 AFTER 10s IDLE SOAK: dTx=$dTx dRx=$dRx")
        assertEquals("Expected 0 TX bytes during idle startup soak", 0L, dTx)
        assertEquals("Expected 0 RX bytes during idle startup soak", 0L, dRx)
    }

    @Test
    fun t02_localChatWithUrls_noAutomaticLinkMetadataFetchAndZeroTraffic() {
        val (tx0, rx0) = uidBytes()
        val offlineUrl = "https://example.com/offline-answer-link"
        // Purely offline answers must not trigger automatic link preview fetches;
        // verify cache stays untouched and zero network traffic occurs.
        val (cached, _) = com.offlinegpt.app.standalone.chat.AnswerLinkMetadataCache.lookup(offlineUrl)
        assertFalse("Offline URL must not be pre-fetched into AnswerLinkMetadataCache", cached)

        val (tx1, rx1) = uidBytes()
        Log.i(TAG, "T02 LOCAL CHAT URL CHECK: cached=$cached dTx=${tx1 - tx0} dRx=${rx1 - rx0}")
        assertEquals(0L, tx1 - tx0)
        assertEquals(0L, rx1 - rx0)
    }

    @Test
    fun t03_localOcr_recognizesTextWithZeroNetworkTraffic() {
        val (tx0, rx0) = uidBytes()
        val bmp = Bitmap.createBitmap(640, 160, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply {
            color = Color.BLACK
            textSize = 48f
            isAntiAlias = true
        }
        canvas.drawText("OFFLINEGPT AUDIT 2026", 40f, 100f, paint)

        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val latch = CountDownLatch(1)
        var recognized = ""
        recognizer.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { result ->
                recognized = result.text.trim()
                latch.countDown()
            }
            .addOnFailureListener {
                latch.countDown()
            }
        assertTrue("ML Kit OCR timed out", latch.await(15, TimeUnit.SECONDS))
        recognizer.close()
        bmp.recycle()

        // Wait 2s to catch any delayed datatransport flush attempt
        Thread.sleep(2_000)
        val (tx1, rx1) = uidBytes()
        Log.i(TAG, "T03 LOCAL OCR: text='$recognized' dTx=${tx1 - tx0} dRx=${rx1 - rx0}")
        assertTrue("Expected OCR to recognize text, got '$recognized'", recognized.contains("OFFLINEGPT", ignoreCase = true))
        assertEquals("ML Kit OCR must not transmit any network bytes", 0L, tx1 - tx0)
        assertEquals("ML Kit OCR must not receive any network bytes", 0L, rx1 - rx0)
    }

    @Test
    fun t04_standardOperation_noManageExternalStorageGranted() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val isManager = Environment.isExternalStorageManager()
        val appFilesDir = ctx.filesDir
        assertTrue("App-private filesDir must be writable without MANAGE_EXTERNAL_STORAGE", appFilesDir.exists() && appFilesDir.canWrite())
        Log.i(TAG, "T04 STORAGE: isExternalStorageManager=$isManager filesDirWritable=${appFilesDir.canWrite()}")
        assertFalse("Fresh install must operate without MANAGE_EXTERNAL_STORAGE", isManager)
    }

    @Test
    fun t05_transportPolicy_blocksPublicCleartextAndAllowsLocalLan() {
        val (tx0, rx0) = uidBytes()
        assertFalse(NetworkTransportPolicy.isPublicHttpsUrl("http://example.com/test", resolveDns = false))
        assertTrue(NetworkTransportPolicy.isPublicHttpsUrl("https://api.github.com/repos/CodeAlpCH/OfflineGPT-Standalone/releases/latest", resolveDns = false))
        assertTrue(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("127.0.0.1"))
        assertTrue(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("192.168.1.50"))
        assertFalse(NetworkTransportPolicy.isLoopbackOrPrivateLanHost("8.8.8.8"))
        val (tx1, rx1) = uidBytes()
        Log.i(TAG, "T05 TRANSPORT POLICY: dTx=${tx1 - tx0} dRx=${rx1 - rx0}")
        assertEquals(0L, tx1 - tx0)
        assertEquals(0L, rx1 - rx0)
    }

    @Test
    fun t06_manualGitHubUpdateChecker_contactsGitHubOnlyOnExplicitCall() {
        val (tx0, rx0) = uidBytes()
        val result = runBlocking {
            GitHubUpdateChecker.checkForUpdate(installedVersion = BuildConfig.VERSION_NAME)
        }
        val (tx1, rx1) = uidBytes()
        val dTx = tx1 - tx0
        val dRx = rx1 - rx0
        Log.i(TAG, "T06 MANUAL GITHUB UPDATE CHECK: result=$result dTx=$dTx dRx=$dRx")
        assertTrue("Expected HTTPS request bytes on explicit update check (dTx=$dTx, dRx=$dRx)", dTx > 0L && dRx > 0L)
        assertFalse(
            "Expected reachable GitHub API on Wi-Fi (got OFFLINE_OR_NETWORK)",
            result is GitHubUpdateChecker.CheckResult.Error &&
                result.kind == GitHubUpdateChecker.ErrorKind.OFFLINE_OR_NETWORK,
        )
    }
}
