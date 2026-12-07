package io.github.ppigazzini.r47zen

import android.net.Uri
import io.github.ppigazzini.r47zen.storage.NamedDocumentOpener
import io.github.ppigazzini.r47zen.storage.WorkDirectory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// A running program's READP and IMPORTr reach the work directory here, with no picker:
// whatever goes wrong, native gets -1, which the core reports as a file it cannot read.
//
// The file a running program names answers its copy's descriptor, and -1 when the folder lacks the
// name, when the work directory cannot be read, and when the copy fails, copying nothing in the
// first two.
@RunWith(RobolectricTestRunner::class)
class NamedDocumentOpenerTest {
    private companion object {
        const val PRIVATE_FD = 42

        // hal/io.c's FILE_CATEGORY_PROGRAMS, the folder WorkDirectory names PROGRAMS.
        const val PROGRAMS = 1
    }

    private val document =
        Uri.parse("content://io.github.ppigazzini.r47zen.documents/document/root%2FPROGRAMS%2FPRIME.p47")
    private val asked = mutableListOf<Pair<Int, String>>()
    private val loaded = mutableListOf<Uri>()

    private fun opener(found: Uri?, copy: Int? = PRIVATE_FD) = NamedDocumentOpener(
        find = { fileType, name ->
            asked += fileType to name
            found
        },
        load = { uri ->
            loaded += uri
            copy
        },
    )

    @Test
    fun aDocumentTheFolderHolds_isCopiedAndItsDescriptorReturned() {
        val fd = opener(found = document).open("PRIME.p47", PROGRAMS)

        assertEquals(PRIVATE_FD, fd)
        assertEquals(listOf(PROGRAMS to "PRIME.p47"), asked)
        assertEquals(listOf(document), loaded)
    }

    @Test
    fun aNameTheFolderLacks_answersNoDescriptorAndCopiesNothing() {
        val fd = opener(found = null).open("MISSING.d47", WorkDirectory.FILE_TYPE_DATA)

        assertEquals(NamedDocumentOpener.NO_DESCRIPTOR, fd)
        assertEquals(emptyList<Uri>(), loaded)
    }

    @Test
    fun aCopyThatFails_answersNoDescriptor() {
        val fd = opener(found = document, copy = null).open("PRIME.p47", PROGRAMS)

        assertEquals(NamedDocumentOpener.NO_DESCRIPTOR, fd)
        assertEquals(listOf(document), loaded)
    }

    // A provider may fail the listing as Binder carries it back, or the grant may be gone.
    @Test
    fun aWorkDirectoryThatCannotBeRead_answersNoDescriptorAndCopiesNothing() {
        val failures = listOf<Throwable>(
            SecurityException("the grant is gone"),
            IllegalArgumentException("no such document"),
        )

        failures.forEach { failure ->
            val fd = NamedDocumentOpener(
                find = { _, _ -> throw failure },
                load = { uri ->
                    loaded += uri
                    PRIVATE_FD
                },
            ).open("PRIME.p47", PROGRAMS)

            assertEquals(NamedDocumentOpener.NO_DESCRIPTOR, fd)
        }
        assertEquals(emptyList<Uri>(), loaded)
    }
}
