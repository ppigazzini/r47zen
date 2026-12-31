package io.github.ppigazzini.r47zen

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import io.github.ppigazzini.r47zen.storage.TreeDocumentFolder
import io.github.ppigazzini.r47zen.storage.WorkDirectory
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Runs `WorkDirectory` through the document calls the app makes on a device against a provider that
 * answers as a tree provider does: a tree is accessible only with a write grant and children it can
 * list, a file type's folder is found by its name, and a missing one is created, unless the caller
 * makes none, as a load does; a print reaches the DATA folder as a new `application/octet-stream`
 * document written whole, replaces one already there, and with no writable work directory has no
 * folder at all; the file a running program names is found by its whole name whatever its case, the
 * one of exactly that case first, a name two documents match finds neither, a folder it names first
 * is the one searched, and no PROGRAMS folder is made to look for it.
 */
private const val TREE_AUTHORITY = "io.github.ppigazzini.r47zen.test.tree"

/** A tree document provider: lists the children it holds and creates a document on request. */
class FakeTreeDocuments : ContentProvider() {
    val children = mutableListOf<Pair<String, String>>()

    /** What a folder of this document ID holds, for the ones that hold other than [children]. */
    val childrenOf = mutableMapOf<String, List<Pair<String, String>>>()
    val created = mutableListOf<String>()
    val createdTypes = mutableListOf<String?>()

    override fun onCreate() = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val cursor = MatrixCursor(
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_DOCUMENT_ID),
        )
        val parent = if (DocumentsContract.isTreeUri(uri)) DocumentsContract.getDocumentId(uri) else null
        (childrenOf[parent] ?: children).forEach { (name, id) -> cursor.addRow(arrayOf(name, id)) }
        return cursor
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val name = extras?.getString(DocumentsContract.Document.COLUMN_DISPLAY_NAME).orEmpty()
        created += name
        createdTypes += extras?.getString(DocumentsContract.Document.COLUMN_MIME_TYPE)
        val treeUri = "content://$TREE_AUTHORITY/tree/root".toUri()
        // "uri" is DocumentsContract.EXTRA_URI, the key createDocument reads, which the SDK hides.
        return Bundle().apply {
            putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(treeUri, "root/$name"))
        }
    }

    override fun getType(uri: Uri): String = DocumentsContract.Document.MIME_TYPE_DIR
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ) = 0
}

// WorkDirectory through its real document access, the calls the app makes on a device,
// against a provider that answers as a tree provider does.
@RunWith(RobolectricTestRunner::class)
class WorkDirectoryProviderTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val resolver = context.contentResolver
    private val documents = Robolectric.setupContentProvider(FakeTreeDocuments::class.java, TREE_AUTHORITY)
    private val treeUri = "content://$TREE_AUTHORITY/tree/root".toUri()

    @get:Rule
    val temp = TemporaryFolder()

    private fun grantTree() {
        resolver.takePersistableUriPermission(
            treeUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    }

    private fun printFile(text: String) = temp.newFile().apply { writeText(text) }

    private fun dataFolder() = TreeDocumentFolder.open(resolver, treeUri.toString(), WorkDirectory.FILE_TYPE_DATA)

    @Test
    fun aTreeIsAccessibleOnlyWithAWriteGrantAndChildrenItCanList() {
        assertFalse(WorkDirectory.isAccessible(resolver, treeUri.toString()))

        resolver.takePersistableUriPermission(
            treeUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )

        assertTrue(WorkDirectory.isAccessible(resolver, treeUri.toString()))
    }

    @Test
    fun aFileTypesFolderIsFoundByItsName() {
        documents.children += "STATE" to "root/STATE"
        documents.children += "PROGRAMS" to "root/PROGRAMS"

        val folder = WorkDirectory.resolveSubfolder(resolver, treeUri.toString(), fileType = 1)

        assertEquals(DocumentsContract.buildDocumentUriUsingTree(treeUri, "root/PROGRAMS"), folder)
        assertTrue(documents.created.isEmpty())
    }

    // A load picker starts in its folder only if the folder is there: one the user
    // cancels must leave none behind.
    @Test
    fun aMissingFileTypesFolderIsNotMade_whenTheCallerMakesNone() {
        documents.children += "STATE" to "root/STATE"

        val folder = WorkDirectory.resolveSubfolder(resolver, treeUri.toString(), fileType = 1, create = false)

        assertNull(folder)
        assertTrue(documents.created.isEmpty())
    }

    @Test
    fun aMissingFileTypesFolderIsCreated() {
        documents.children += "STATE" to "root/STATE"

        val folder = WorkDirectory.resolveSubfolder(resolver, treeUri.toString(), fileType = 3)

        assertEquals(listOf("SCREENS"), documents.created)
        assertEquals(DocumentsContract.buildDocumentUriUsingTree(treeUri, "root/SCREENS"), folder)
    }

    // A print reaches the DATA folder as a new document, made as octet-stream so a
    // provider keeps its .TSV name, and holds the whole file.
    @Test
    fun aPrintIsMadeInTheDataFolderAndWrittenWhole() {
        grantTree()
        documents.children += "DATA" to "root/DATA"
        val output = ByteArrayOutputStream()
        shadowOf(resolver).registerOutputStream(
            DocumentsContract.buildDocumentUriUsingTree(treeUri, "root/20261108-10000000.REGS.TSV"),
            output,
        )

        val folder = checkNotNull(dataFolder())
        folder.write("20261108-10000000.REGS.TSV", printFile("1\t2\n"))

        assertEquals(listOf("20261108-10000000.REGS.TSV"), documents.created)
        assertEquals(listOf<String?>("application/octet-stream"), documents.createdTypes)
        assertEquals("1\t2\n", output.toString())
    }

    @Test
    fun aPrintAlreadyThereIsReplacedNotMadeAgain() {
        grantTree()
        documents.children += "DATA" to "root/DATA"
        documents.children += "20261108-10000000.REGS.TSV" to "root/DATA/old"
        val output = ByteArrayOutputStream()
        shadowOf(resolver).registerOutputStream(
            DocumentsContract.buildDocumentUriUsingTree(treeUri, "root/DATA/old"),
            output,
        )

        checkNotNull(dataFolder())
            .write("20261108-10000000.REGS.TSV", printFile("3\n"))

        assertTrue(documents.created.isEmpty())
        assertEquals("3\n", output.toString())
    }

    @Test
    fun aMissingDataFolderIsMade() {
        grantTree()

        assertTrue(dataFolder() != null)

        assertEquals(listOf("DATA"), documents.created)
    }

    private fun programsFolder() = TreeDocumentFolder.open(resolver, treeUri.toString(), fileType = 1, create = false)

    private fun document(id: String) = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)

    // A running program's READP names its file in X: the document is the one whose whole
    // name the provider shows, whatever its case, as the firmware's FAT disk finds it.
    @Test
    fun aRunningProgramsFileIsFoundByItsWholeName_whateverItsCase() {
        grantTree()
        documents.children += "PROGRAMS" to "root/PROGRAMS"
        documents.children += "PRIME.p47" to "root/PROGRAMS/prime"

        val folder = checkNotNull(programsFolder())

        assertEquals(document("root/PROGRAMS/prime"), folder.find("PRIME.p47"))
        assertEquals(document("root/PROGRAMS/prime"), folder.find("prime.P47"))
        assertNull(folder.find("PRIME"))
        assertTrue(documents.created.isEmpty())
    }

    // A provider that tells case apart may hold both: the name of exactly that case wins,
    // and a third case, which both match, finds neither rather than a guess.
    @Test
    fun aNameOfExactlyThatCase_isFoundBeforeOneOfAnotherCase() {
        grantTree()
        documents.children += "PROGRAMS" to "root/PROGRAMS"
        documents.children += "PRIME.p47" to "root/PROGRAMS/upper"
        documents.children += "prime.p47" to "root/PROGRAMS/lower"

        val folder = checkNotNull(programsFolder())

        assertEquals(document("root/PROGRAMS/upper"), folder.find("PRIME.p47"))
        assertEquals(document("root/PROGRAMS/lower"), folder.find("prime.p47"))
        assertNull(folder.find("Prime.p47"))
    }

    // A cloud provider may hold two documents of one name, which FAT never does: READP
    // reads neither, since either could be the wrong program.
    @Test
    fun aNameTwoDocumentsShare_findsNeither() {
        grantTree()
        documents.children += "PROGRAMS" to "root/PROGRAMS"
        documents.children += "PRIME.p47" to "root/PROGRAMS/first"
        documents.children += "PRIME.p47" to "root/PROGRAMS/second"

        assertNull(checkNotNull(programsFolder()).find("PRIME.p47"))
    }

    // Upstream's INST47 reads "ALMA47/NAVINIT": each name but the last is a folder in the one
    // before it, found as a document is, and the file is the one that folder holds. The document
    // IDs here do not spell the path, as a provider's need not.
    @Test
    fun aNameBehindAFolder_isTheDocumentThatFolderHolds() {
        grantTree()
        documents.children += "PROGRAMS" to "p"
        documents.childrenOf["p"] = listOf("NAVINIT.p47" to "outside", "ALMA47" to "a")
        documents.childrenOf["a"] = listOf("NAVINIT.p47" to "inside", "SKY" to "s")
        documents.childrenOf["s"] = listOf("ALC.p47" to "deep")

        val folder = checkNotNull(programsFolder())

        assertEquals(document("inside"), folder.find("ALMA47/NAVINIT.p47"))
        assertEquals(document("inside"), folder.find("alma47/navinit.p47"))
        assertEquals(document("outside"), folder.find("NAVINIT.p47"))
        assertEquals(document("deep"), folder.find("ALMA47/SKY/ALC.p47"))
    }

    // A folder the name leads through and the work directory lacks, or holds twice, finds no
    // document, not the one of that name beside it, and none is made.
    @Test
    fun aNameBehindAFolderThatIsNotThere_findsNothingAndMakesNone() {
        grantTree()
        documents.children += "PROGRAMS" to "p"
        documents.childrenOf["p"] = listOf("NAVINIT.p47" to "outside", "TWICE" to "t1", "TWICE" to "t2")
        documents.childrenOf["t1"] = listOf("NAVINIT.p47" to "first")
        documents.childrenOf["t2"] = listOf("NAVINIT.p47" to "second")

        val folder = checkNotNull(programsFolder())

        assertNull(folder.find("ALMA47/NAVINIT.p47"))
        assertNull(folder.find("TWICE/NAVINIT.p47"))
        assertTrue(documents.created.isEmpty())
    }

    // A read finds nothing to read in a folder that is not there, so it makes none.
    @Test
    fun aMissingProgramsFolderIsNotMade_forARunningProgramsRead() {
        grantTree()
        documents.children += "STATE" to "root/STATE"

        assertNull(programsFolder())
        assertTrue(documents.created.isEmpty())
    }

    @Test
    fun noDataFolderWithoutAWorkDirectoryTheAppCanWrite() {
        assertNull(dataFolder())
        assertNull(TreeDocumentFolder.open(resolver, null, WorkDirectory.FILE_TYPE_DATA))
        assertTrue(documents.created.isEmpty())
    }
}
