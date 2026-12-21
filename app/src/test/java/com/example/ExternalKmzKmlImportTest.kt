package com.example

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.RouteEntity
import com.example.parser.ExternalImportFileStatus
import com.example.parser.ExternalKmzKmlImportHandler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExternalKmzKmlImportTest {

    private lateinit var context: Context
    private lateinit var sourceDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        sourceDir = File(context.cacheDir, "test_external_sources").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    private fun createValidKmlFile(name: String, coordOffset: Double = 0.0): File {
        val file = File(sourceDir, name)
        val kml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <name>Test Alignment</name>
                <Placemark>
                  <name>141+500</name>
                  <Point><coordinates>${77.0 + coordOffset},28.0,0</coordinates></Point>
                </Placemark>
              </Document>
            </kml>
        """.trimIndent()
        file.writeText(kml, Charsets.UTF_8)
        return file
    }

    private fun createValidKmzFile(name: String, entryName: String = "doc.kml", coordOffset: Double = 0.0): File {
        val file = File(sourceDir, name)
        val kml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <name>KMZ Alignment</name>
                <Placemark>
                  <name>142+000</name>
                  <Point><coordinates>${77.1 + coordOffset},28.1,0</coordinates></Point>
                </Placemark>
              </Document>
            </kml>
        """.trimIndent()
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            zos.putNextEntry(ZipEntry(entryName))
            zos.write(kml.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return file
    }

    @Test
    fun intentDetectionAndExtraction_handlesViewSendAndSendMultiple() {
        val uri1 = Uri.parse("file://${File(sourceDir, "a.kmz").absolutePath}")
        val uri2 = Uri.parse("file://${File(sourceDir, "b.kml").absolutePath}")

        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri1, "application/vnd.google-earth.kmz")
        }
        assertTrue(ExternalKmzKmlImportHandler.isExternalImportIntent(viewIntent))
        assertEquals(listOf(uri1), ExternalKmzKmlImportHandler.extractIncomingUris(viewIntent))

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri1)
            clipData = ClipData.newRawUri("kmz", uri1)
        }
        assertTrue(ExternalKmzKmlImportHandler.isExternalImportIntent(sendIntent))
        // Deduplicated
        assertEquals(listOf(uri1), ExternalKmzKmlImportHandler.extractIncomingUris(sendIntent))

        val sendMultipleIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "application/vnd.google-earth.kmz"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(uri1, uri2))
        }
        assertTrue(ExternalKmzKmlImportHandler.isExternalImportIntent(sendMultipleIntent))
        assertEquals(listOf(uri1, uri2), ExternalKmzKmlImportHandler.extractIncomingUris(sendMultipleIntent))

        // Ignored non-import intents
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        assertFalse(ExternalKmzKmlImportHandler.isExternalImportIntent(launcherIntent))
        val webViewIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/map.kmz"))
        assertFalse(ExternalKmzKmlImportHandler.isExternalImportIntent(webViewIntent))

        // Clearing handled intent prevents re-trigger on recreation
        ExternalKmzKmlImportHandler.clearHandledIntent(sendMultipleIntent)
        assertNull(sendMultipleIntent.action)
        assertNull(sendMultipleIntent.data)
        assertTrue(ExternalKmzKmlImportHandler.extractIncomingUris(sendMultipleIntent).isEmpty())
    }

    @Test
    fun stageAndValidateUris_validatesFormatsSignaturesAndZipSlip() {
        val validKmz = createValidKmzFile("NH58_Chainage.kmz")
        val validKml = createValidKmlFile("NH58_Centreline.kml")
        val misnamedKml = createValidKmlFile("shared_attachment.bin", coordOffset = 0.02)
        val corruptKmz = File(sourceDir, "broken.kmz").apply { writeBytes(byteArrayOf(1, 2, 3, 4, 5)) }
        val emptyKml = File(sourceDir, "empty.kml").apply { writeBytes(ByteArray(0)) }
        val zipSlipKmz = createValidKmzFile("evil.kmz", entryName = "../evil.kml")
        val htmlFile = File(sourceDir, "error.txt").apply { writeText("<!DOCTYPE html><html><body>404</body></html>") }

        val staged = ExternalKmzKmlImportHandler.stageAndValidateUris(
            context = context,
            uris = listOf(
                Uri.fromFile(validKmz),
                Uri.fromFile(validKml),
                Uri.fromFile(misnamedKml),
                Uri.fromFile(corruptKmz),
                Uri.fromFile(emptyKml),
                Uri.fromFile(zipSlipKmz),
                Uri.fromFile(htmlFile)
            ),
            intentMimeType = "application/octet-stream"
        )

        assertEquals(7, staged.size)
        assertEquals(ExternalImportFileStatus.VALID, staged[0].status)
        assertEquals("kmz", staged[0].extension)
        assertEquals(ExternalImportFileStatus.VALID, staged[1].status)
        assertEquals("kml", staged[1].extension)
        assertEquals(ExternalImportFileStatus.VALID, staged[2].status)
        assertEquals("kml", staged[2].extension)
        assertEquals(ExternalImportFileStatus.INVALID_OR_CORRUPTED, staged[3].status)
        assertEquals(ExternalImportFileStatus.EMPTY, staged[4].status)
        assertEquals(ExternalImportFileStatus.INVALID_OR_CORRUPTED, staged[5].status)
        assertEquals(ExternalImportFileStatus.UNSUPPORTED, staged[6].status)

        // Ensure cleanup deletes only staged temp copies, never original external source files
        ExternalKmzKmlImportHandler.cleanupStagedFiles(staged)
        assertTrue(validKmz.exists())
        assertTrue(validKml.exists())
        staged.forEach { item ->
            item.stagedFile?.let { assertFalse("Staged temp file should be cleaned up", it.exists()) }
        }
    }

    @Test
    fun duplicateDetectionAndProjectNameSuggestion_workCorrectly() {
        val fileA = createValidKmzFile("NH58_Main_Alignment.kmz", coordOffset = 0.0)
        val fileADupCopy = File(sourceDir, "NH58_Copy.kmz").apply { fileA.copyTo(this, overwrite = true) }
        val fileB = createValidKmzFile("NH58_Service_Road.kmz", coordOffset = 0.05)

        val staged = ExternalKmzKmlImportHandler.stageAndValidateUris(
            context = context,
            uris = listOf(Uri.fromFile(fileA), Uri.fromFile(fileADupCopy), Uri.fromFile(fileB))
        )

        assertEquals(ExternalImportFileStatus.VALID, staged[0].status)
        assertEquals(ExternalImportFileStatus.DUPLICATE_IN_BATCH, staged[1].status)
        assertEquals(ExternalImportFileStatus.VALID, staged[2].status)

        assertEquals("NH58 Main Alignment", ExternalKmzKmlImportHandler.suggestProjectName(staged))

        val existingRouteEntity = RouteEntity(
            id = "r1",
            name = "Existing",
            fileName = fileA.name,
            markerCount = 1,
            localFilePath = fileA.absolutePath
        )
        assertTrue(ExternalKmzKmlImportHandler.detectDuplicateInProject(staged[0], listOf(existingRouteEntity)))
        assertFalse(ExternalKmzKmlImportHandler.detectDuplicateInProject(staged[2], listOf(existingRouteEntity)))

        ExternalKmzKmlImportHandler.cleanupStagedFiles(staged)
    }

    @Test
    fun manifestRegistersExpectedKmzKmlIntentFilters() {
        val pm: PackageManager = context.packageManager

        val viewKmz = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse("content://com.whatsapp.provider.media/item/NH58.kmz"), "application/vnd.google-earth.kmz")
        }
        val viewKmzMatches = pm.queryIntentActivities(viewKmz, PackageManager.MATCH_DEFAULT_ONLY)
        assertNotNull(viewKmzMatches.firstOrNull { it.activityInfo.packageName == context.packageName })

        val viewKml = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse("content://com.google.android.apps.docs/file/route.kml"), "application/vnd.google-earth.kml+xml")
        }
        val viewKmlMatches = pm.queryIntentActivities(viewKml, PackageManager.MATCH_DEFAULT_ONLY)
        assertNotNull(viewKmlMatches.firstOrNull { it.activityInfo.packageName == context.packageName })

        val sendKmz = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
        }
        val sendMatches = pm.queryIntentActivities(sendKmz, PackageManager.MATCH_DEFAULT_ONLY)
        assertNotNull(sendMatches.firstOrNull { it.activityInfo.packageName == context.packageName })

        val sendMultiple = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "application/vnd.google-earth.kmz"
        }
        val sendMultiMatches = pm.queryIntentActivities(sendMultiple, PackageManager.MATCH_DEFAULT_ONLY)
        assertNotNull(sendMultiMatches.firstOrNull { it.activityInfo.packageName == context.packageName })
    }
}
