package com.meatproxy.quickdocuments.core.database

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.meatproxy.quickdocuments.core.model.AppThemeMode
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DatabaseAndPreferencesTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: QuickDocumentsDatabase
    private lateinit var repository: LibraryRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, QuickDocumentsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = LibraryRepository(db.documentDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun libraryRepositoryTracksFavoritesTagsScansAndSearch() = runTest {
        val id1 = repository.registerDocument(
            uri = "file:///doc1.odt",
            localPath = "/tmp/doc1.odt",
            displayName = "Linux_Guide.odt",
            format = DocumentFormat.ODT,
            fileSizeBytes = 2048L,
            isScanned = false
        )
        val id2 = repository.registerDocument(
            uri = "file:///scan1.pdf",
            localPath = "/tmp/scan1.pdf",
            displayName = "Receipt_Scan.pdf",
            format = DocumentFormat.PDF,
            fileSizeBytes = 4096L,
            isScanned = true,
            ocrSnippet = "Prague Coffee Roasters Total 125 CZK"
        )

        repository.toggleFavorite(id1, true)
        val tagId = repository.createTag("Work", 0xFF3B82F6)
        repository.toggleDocumentTag(id2, tagId, true)

        assertEquals(2, repository.observeAll().first().size)
        assertEquals(listOf(id1), repository.observeFavorites().first().map { it.id })
        assertEquals(listOf(id2), repository.observeScans().first().map { it.id })
        assertEquals(listOf(id2), repository.observeByTag(tagId).first().map { it.id })

        val ocrSearchHits = repository.search("Roasters").first()
        assertEquals(listOf(id2), ocrSearchHits.map { it.id })
        assertTrue(ocrSearchHits.single().tags.any { it.name == "Work" })

        // Verify rename and tag document counting
        assertEquals(1, repository.countDocumentsWithTag(tagId))
        repository.toggleDocumentTag(id1, tagId, true)
        assertEquals(2, repository.countDocumentsWithTag(tagId))

        repository.renameDocument(id1, "Updated_Guide.odt")
        assertEquals("Updated_Guide.odt", repository.getById(id1)?.displayName)
    }

    @Test
    fun preferencesDefaultToBlackThemeAndPersistWhiteAndAmoled() = runTest {
        val dsFile = File(tempFolder.root, "test_prefs.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) { dsFile }
        val prefsRepo = PreferencesRepository(dataStore)

        // Default app theme MUST be BLACK, deleteFileOnRemove MUST default to false
        val initial = prefsRepo.preferences.first()
        assertEquals(AppThemeMode.BLACK, initial.appTheme)
        assertEquals(com.meatproxy.quickdocuments.core.model.DeviceAccessMode.ALL_FILES, initial.deviceAccessMode)
        assertEquals(150, initial.deviceSearchMaxFiles)
        assertEquals(true, initial.deviceSearchShowPreviews)
        assertEquals(false, initial.deleteFileOnRemove)

        prefsRepo.setAppTheme(AppThemeMode.AMOLED)
        assertEquals(AppThemeMode.AMOLED, prefsRepo.preferences.first().appTheme)

        prefsRepo.setAppTheme(AppThemeMode.WHITE)
        assertEquals(AppThemeMode.WHITE, prefsRepo.preferences.first().appTheme)

        prefsRepo.setDeviceAccessMode(com.meatproxy.quickdocuments.core.model.DeviceAccessMode.FOLDER_BASED)
        prefsRepo.setDeviceSearchMaxFiles(300)
        prefsRepo.setDeviceSearchShowPreviews(false)
        prefsRepo.setDeleteFileOnRemove(true)
        prefsRepo.setDeviceSearchFolderUri("content://com.android.externalstorage.documents/tree/primary%3ADownload")
        val updated = prefsRepo.preferences.first()
        assertEquals(com.meatproxy.quickdocuments.core.model.DeviceAccessMode.FOLDER_BASED, updated.deviceAccessMode)
        assertEquals(300, updated.deviceSearchMaxFiles)
        assertEquals(false, updated.deviceSearchShowPreviews)
        assertEquals(true, updated.deleteFileOnRemove)
        assertTrue(updated.deviceSearchFolderUri!!.contains("Download"))
    }
}
