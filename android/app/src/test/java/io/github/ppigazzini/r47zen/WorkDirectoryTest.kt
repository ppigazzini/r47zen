package io.github.ppigazzini.r47zen

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.ppigazzini.r47zen.core.model.AppPreferences
import io.github.ppigazzini.r47zen.storage.WorkDirectory
import io.github.ppigazzini.r47zen.storage.WorkDirectoryDocumentAccess
import io.github.ppigazzini.r47zen.storage.WorkDirectoryDocumentEntry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Locks the work directory: its accessibility check, which needs a tree that parses and a persisted
 * write permission; its stored tree and display path; and its subfolder rules, an existing folder
 * reused, a missing one created, register data kept in a folder of its own, and no folder for an
 * unknown file type or a create that fails.
 */
@RunWith(RobolectricTestRunner::class)
class WorkDirectoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val contentResolver = context.contentResolver
    private val treeUri = Uri.parse("content://io.github.ppigazzini.r47zen.documents/tree/root")

    @Before
    @After
    fun clearPreferences() {
        context.getSharedPreferences(WorkDirectory.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun isAccessible_returnsFalseWhenTreeUriCannotBeParsed() {
        val documents = FakeWorkDirectoryDocuments(parsedUri = null)

        assertFalse(WorkDirectory.isAccessible(contentResolver, "not-a-tree", documents))
    }

    @Test
    fun isAccessible_requiresPersistedWritePermission() {
        val documents = FakeWorkDirectoryDocuments(
            parsedUri = treeUri,
            hasWritePermission = false,
            canQueryChildren = true,
        )

        assertFalse(WorkDirectory.isAccessible(contentResolver, treeUri.toString(), documents))
    }

    @Test
    fun resolveSubfolder_returnsExistingDirectoryWhenPresent() {
        val existingProgramsUri = Uri.parse("content://io.github.ppigazzini.r47zen.documents/document/programs")
        val documents = FakeWorkDirectoryDocuments(
            parsedUri = treeUri,
            children = listOf(WorkDirectoryDocumentEntry("PROGRAMS", "programs")),
            builtDocumentUris = mapOf("programs" to existingProgramsUri),
        )

        val resolvedUri = WorkDirectory.resolveSubfolder(
            contentResolver = contentResolver,
            treeUriString = treeUri.toString(),
            fileType = 1,
            documentAccess = documents,
        )

        assertEquals(existingProgramsUri, resolvedUri)
        assertNull(documents.createdDirectoryName)
    }

    @Test
    fun resolveSubfolder_createsMissingDirectory() {
        val createdUri = Uri.parse("content://io.github.ppigazzini.r47zen.documents/document/state")
        val documents = FakeWorkDirectoryDocuments(
            parsedUri = treeUri,
            createdDirectoryUri = createdUri,
        )

        val resolvedUri = WorkDirectory.resolveSubfolder(
            contentResolver = contentResolver,
            treeUriString = treeUri.toString(),
            fileType = 0,
            documentAccess = documents,
        )

        assertEquals(createdUri, resolvedUri)
        assertEquals("STATE", documents.createdDirectoryName)
    }

    @Test
    fun readTreeUriString_migratesLegacyPreference() {
        val legacyPrefs = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        legacyPrefs.edit().putString(WorkDirectory.KEY_TREE_URI, treeUri.toString()).commit()

        val migratedValue = WorkDirectory.readTreeUriString(context)

        assertEquals(treeUri.toString(), migratedValue)
        assertEquals(
            treeUri.toString(),
            context.getSharedPreferences(WorkDirectory.PREFS_NAME, Context.MODE_PRIVATE)
                .getString(WorkDirectory.KEY_TREE_URI, null),
        )
        assertNull(legacyPrefs.getString(WorkDirectory.KEY_TREE_URI, null))
    }

    @Test
    fun clearTreeUriString_removesStoredValue() {
        context.getSharedPreferences(WorkDirectory.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(WorkDirectory.KEY_TREE_URI, treeUri.toString())
            .commit()

        WorkDirectory.clearTreeUriString(context)

        assertNull(WorkDirectory.readTreeUriString(context))
    }

    @Test
    fun formatDisplayPath_stripsTreePrefix() {
        assertEquals("/R47/PROGRAMS", WorkDirectory.formatDisplayPath("/tree/primary:R47/PROGRAMS", "unknown"))
    }

    @Test
    fun formatDisplayPath_namesTheUnknownFolderWhenTheUriHasNoPath() {
        assertEquals("the saved folder", WorkDirectory.formatDisplayPath(null, "the saved folder"))
    }

    @Test
    fun resolveSubfolder_returnsNoFolderForUnknownFileType() {
        val documents = FakeWorkDirectoryDocuments(parsedUri = treeUri)

        val resolvedUri = WorkDirectory.resolveSubfolder(
            contentResolver = contentResolver,
            treeUriString = treeUri.toString(),
            fileType = 99,
            documentAccess = documents,
        )

        assertNull(resolvedUri)
        assertNull(documents.createdDirectoryName)
    }

    @Test
    fun resolveSubfolder_returnsNoFolderWhenCreateDirectoryReturnsNull() {
        val documents = FakeWorkDirectoryDocuments(
            parsedUri = treeUri,
            createdDirectoryUri = null,
        )

        val resolvedUri = WorkDirectory.resolveSubfolder(
            contentResolver = contentResolver,
            treeUriString = treeUri.toString(),
            fileType = 2,
            documentAccess = documents,
        )

        assertNull(resolvedUri)
        assertEquals("SAVFILES", documents.createdDirectoryName)
    }

    @Test
    fun resolveSubfolder_keepsRegisterDataInItsOwnFolder() {
        val documents = FakeWorkDirectoryDocuments(
            parsedUri = treeUri,
            createdDirectoryUri = null,
        )

        WorkDirectory.resolveSubfolder(
            contentResolver = contentResolver,
            treeUriString = treeUri.toString(),
            fileType = 4,
            documentAccess = documents,
        )

        assertEquals("DATA", documents.createdDirectoryName)
    }

    private class FakeWorkDirectoryDocuments(
        private val parsedUri: Uri?,
        private val hasWritePermission: Boolean = true,
        private val canQueryChildren: Boolean = false,
        private val children: List<WorkDirectoryDocumentEntry> = emptyList(),
        private val builtDocumentUris: Map<String, Uri> = emptyMap(),
        private val createdDirectoryUri: Uri? = null,
    ) : WorkDirectoryDocumentAccess {
        var createdDirectoryName: String? = null

        override fun parseTreeUri(treeUriString: String): Uri? = parsedUri

        override fun hasPersistedWritePermission(
            contentResolver: ContentResolver,
            treeUri: Uri,
        ): Boolean = hasWritePermission

        override fun canQueryChildren(contentResolver: ContentResolver, treeUri: Uri): Boolean {
            return canQueryChildren
        }

        override fun listChildren(
            contentResolver: ContentResolver,
            treeUri: Uri,
        ): List<WorkDirectoryDocumentEntry> = children

        override fun buildDocumentUri(treeUri: Uri, documentId: String): Uri {
            return builtDocumentUris.getValue(documentId)
        }

        override fun createDirectory(
            contentResolver: ContentResolver,
            treeUri: Uri,
            displayName: String,
        ): Uri? {
            createdDirectoryName = displayName
            return createdDirectoryUri
        }
    }
}
