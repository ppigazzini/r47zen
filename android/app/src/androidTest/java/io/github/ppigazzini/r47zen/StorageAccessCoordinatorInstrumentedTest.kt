package io.github.ppigazzini.r47zen

import android.app.Activity
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.ppigazzini.r47zen.storage.DocumentProvider
import io.github.ppigazzini.r47zen.storage.DocumentTransfer
import io.github.ppigazzini.r47zen.storage.StorageAccessCoordinator
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Locks a save through a real pipe with no name, a load through a private copy with the provider's
 * name, and cancellation, on the Android file-descriptor seam.
 */
@RunWith(AndroidJUnit4::class)
class StorageAccessCoordinatorInstrumentedTest {
    @Test
    fun deliverSaveResult_writesThePipeToTheDocumentOnARealPipe() {
        ActivityScenario.launch(StorageAccessTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val document = File(activity.cacheDir, "storage-access-save.txt")
                document.delete()
                val written = CountDownLatch(1)
                val transfer = DocumentTransfer(
                    provider = object : DocumentProvider {
                        override fun openInput(uri: Uri): InputStream? = null

                        override fun openOutput(uri: Uri): OutputStream = document.outputStream()

                        override fun displayName(uri: Uri): String? = null
                    },
                    tempDir = activity.cacheDir,
                    worker = Executors.newSingleThreadExecutor(),
                    reportFailure = {},
                )
                var selectedFd: Int? = null
                var selectedName: String? = "never answered"
                val coordinator = StorageAccessCoordinator(
                    activity = activity,
                    onNativeFileSelected = { fd, name ->
                        selectedFd = fd
                        selectedName = name
                    },
                    onNativeFileCanceled = {},
                    documentTransfer = transfer,
                )

                coordinator.deliverSaveResult(Activity.RESULT_OK, Uri.parse("content://test/save"))
                assertNull("a save hands native no name", selectedName)
                ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.adoptFd(selectedFd!!))
                    .use { it.write("r47".toByteArray()) }
                Executors.newSingleThreadExecutor().execute {
                    while (document.length() < 3) {
                        Thread.sleep(POLL_MILLIS)
                    }
                    written.countDown()
                }

                assertTrue(written.await(WAIT_SECONDS, TimeUnit.SECONDS))
                assertEquals("r47", document.readText())
            }
        }
    }

    @Test
    fun deliverLoadResult_forwardsAPrivateCopyOfTheDocument() {
        ActivityScenario.launch(StorageAccessTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val document = File(activity.cacheDir, "storage-access-load.txt").apply {
                    writeText("r47")
                }
                val transfer = DocumentTransfer(
                    provider = object : DocumentProvider {
                        override fun openInput(uri: Uri): InputStream = document.inputStream()

                        override fun openOutput(uri: Uri): OutputStream? = null

                        override fun displayName(uri: Uri): String = "load.s47"
                    },
                    tempDir = activity.cacheDir,
                    worker = Runnable::run,
                    reportFailure = {},
                )
                var selectedFd: Int? = null
                var selectedName: String? = null
                var cancelCount = 0
                val coordinator = StorageAccessCoordinator(
                    activity = activity,
                    onNativeFileSelected = { fd, name ->
                        selectedFd = fd
                        selectedName = name
                    },
                    onNativeFileCanceled = { cancelCount += 1 },
                    documentTransfer = transfer,
                )

                coordinator.deliverLoadResult(Activity.RESULT_OK, Uri.parse("content://test/load"))

                assertEquals(0, cancelCount)
                assertEquals("load.s47", selectedName)
                ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.adoptFd(selectedFd!!))
                    .use { assertEquals("r47", it.readBytes().decodeToString()) }
            }
        }
    }

    @Test
    fun deliverLoadResult_cancelsOnMissingSelection() {
        ActivityScenario.launch(StorageAccessTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                var selectedFd: Int? = null
                var cancelCount = 0
                val coordinator = StorageAccessCoordinator(
                    activity = activity,
                    onNativeFileSelected = { fd, _ -> selectedFd = fd },
                    onNativeFileCanceled = { cancelCount += 1 },
                )

                coordinator.deliverLoadResult(Activity.RESULT_CANCELED, null)

                assertNull(selectedFd)
                assertEquals(1, cancelCount)
            }
        }
    }

    private companion object {
        const val POLL_MILLIS = 10L
        const val WAIT_SECONDS = 10L
    }
}
