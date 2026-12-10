package com.offlinegpt.app.standalone.security

import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.offlinegpt.app.standalone.api.ApiTokenVault
import com.offlinegpt.app.standalone.api.WebSearchPrefs
import com.offlinegpt.app.standalone.utils.DeviceSecretCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * On-device runtime verification for security hardening:
 * - F-02: Local ML Kit OCR works cleanly with all Google datatransport / Firelog manifest components removed.
 * - F-03: Real AndroidKeyStore AES-256-GCM encryption + lossless migration of legacy plaintext secrets.
 * - F-05: Empirical verification of /proc/net/tcp SELinux isolation on this Android device.
 */
@RunWith(AndroidJUnit4::class)
class SecurityHardeningInstrumentedTest {

    companion object {
        private const val TAG = "SecurityHardeningTest"
    }

    @Test
    fun mlKitOcrWorksLocallyWithFirelogComponentsRemoved() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pm = context.packageManager
        val pkg = context.packageName

        // 1. Verify all 3 Google datatransport / Firelog manifest components are absent
        val removedServices = listOf(
            "com.google.android.datatransport.runtime.backends.TransportBackendDiscovery",
            "com.google.android.datatransport.runtime.scheduling.jobscheduling.JobInfoSchedulerService",
        )
        for (cls in removedServices) {
            val found = runCatching {
                pm.getServiceInfo(ComponentName(pkg, cls), PackageManager.GET_META_DATA)
            }.isSuccess
            assertFalse("Service $cls must be removed from merged manifest", found)
        }
        val alarmFound = runCatching {
            pm.getReceiverInfo(
                ComponentName(
                    pkg,
                    "com.google.android.datatransport.runtime.scheduling.jobscheduling.AlarmManagerSchedulerBroadcastReceiver",
                ),
                0,
            )
        }.isSuccess
        assertFalse("AlarmManagerSchedulerBroadcastReceiver must be removed from merged manifest", alarmFound)

        // 2. Render synthetic high-contrast text bitmap and run bundled on-device OCR
        val bitmap = Bitmap.createBitmap(900, 260, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 72f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("OFFLINEGPT OCR 2026", 40f, 150f, paint)

        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val recognizedText = try {
            val result = Tasks.await(
                recognizer.process(InputImage.fromBitmap(bitmap, 0)),
                30,
                TimeUnit.SECONDS,
            )
            result.text
        } finally {
            recognizer.close()
            bitmap.recycle()
        }

        Log.i(TAG, "F-02 On-device OCR recognized: '$recognizedText'")
        assertTrue(
            "Expected OCR to recognize 'OFFLINEGPT' and '2026', got: '$recognizedText'",
            recognizedText.contains("OFFLINEGPT", ignoreCase = true) && recognizedText.contains("2026"),
        )

        // 3. Verify ZERO datatransport jobs were scheduled with Android JobScheduler
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        val datatransportJobs = scheduler.allPendingJobs.filter { job ->
            job.service.className.contains("datatransport", ignoreCase = true)
        }
        Log.i(TAG, "F-02 Pending datatransport jobs after OCR: ${datatransportJobs.size}")
        assertTrue("No datatransport JobScheduler jobs may be pending", datatransportJobs.isEmpty())
    }

    @Test
    fun androidKeyStoreEncryptsAndMigratesLegacySecretsOnDevice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val wsPrefs = context.getSharedPreferences(WebSearchPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        val tokenPrefs = context.getSharedPreferences("ApiTokenVault", Context.MODE_PRIVATE)

        val prevBrave = wsPrefs.getString("brave_api_key", null)
        val prevTokens = tokenPrefs.getString("tokens_json", null)
        try {
            // Seed legacy plaintext directly
            wsPrefs.edit().putString("brave_api_key", "BSA_real_device_migration_test").commit()
            tokenPrefs.edit().putString("tokens_json", """{"demo_tok":"tok_real_device_999"}""").commit()

            // Trigger transparent migration on read using real hardware-backed AndroidKeyStore
            assertEquals("BSA_real_device_migration_test", WebSearchPrefs.getBraveApiKey(context))
            assertEquals(
                "tok_real_device_999",
                ApiTokenVault.resolvePlaceholders(context, "{{demo_tok}}").first,
            )

            // Verify raw SharedPreferences now hold ONLY encrypted blobs
            val rawBrave = wsPrefs.getString("brave_api_key", null).orEmpty()
            val rawTokens = tokenPrefs.getString("tokens_json", null).orEmpty()
            assertTrue(DeviceSecretCipher.isEncrypted(rawBrave))
            assertTrue(DeviceSecretCipher.isEncrypted(rawTokens))
            assertFalse(rawBrave.contains("BSA_real_device"))
            assertFalse(rawTokens.contains("tok_real_device"))

            // Verify second read decrypts cleanly
            assertEquals("BSA_real_device_migration_test", WebSearchPrefs.getBraveApiKey(context))
            assertEquals(
                "tok_real_device_999",
                ApiTokenVault.resolvePlaceholders(context, "{{demo_tok}}").first,
            )
            Log.i(TAG, "F-03 Real AndroidKeyStore migration & round-trip PASSED")
        } finally {
            wsPrefs.edit().apply {
                if (prevBrave == null) remove("brave_api_key") else putString("brave_api_key", prevBrave)
            }.commit()
            tokenPrefs.edit().apply {
                if (prevTokens == null) remove("tokens_json") else putString("tokens_json", prevTokens)
            }.commit()
        }
    }

    @Test
    fun verifyProcNetTcpBlockedBySeLinuxOnModernAndroid() {
        val readable = runCatching { File("/proc/net/tcp").readText() }.isSuccess
        Log.i(TAG, "F-05 /proc/net/tcp readable by app process: $readable (SDK=${android.os.Build.VERSION.SDK_INT})")
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            assertFalse("Android 10+ SELinux should block /proc/net/tcp for untrusted apps", readable)
        }
    }
}
