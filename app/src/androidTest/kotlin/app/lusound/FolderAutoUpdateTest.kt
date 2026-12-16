package app.lusound

import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lusound.library.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** End-to-end SAF auto-update, failure preservation and permission-expiry recovery on real ExternalStorageProvider. */
@RunWith(AndroidJUnit4::class)
class FolderAutoUpdateTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun continuousUpdatesFailurePreservationAndPermissionRecovery(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = context.applicationContext as LuSoundApplication
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.adoptShellPermissionIdentity("android.permission.MANAGE_DOCUMENTS")
        val resolver = context.contentResolver
        val parent = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Music")
        val root = checkNotNull(DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, "LuSoundAuto-${System.nanoTime()}"))
        val tree = DocumentsContract.buildTreeDocumentUri(root.authority, DocumentsContract.getDocumentId(root))

        try {
            val songOne = checkNotNull(DocumentsContract.createDocument(resolver, root, "audio/wav", "one.wav"))
            checkNotNull(resolver.openOutputStream(songOne)).use { it.write(testWav()) }
            context.grantUriPermission(
                context.packageName,
                tree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
            )
            resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            automation.dropShellPermissionIdentity()

            lateinit var library: LibraryViewModel
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                library = ViewModelProvider(compose.activity)[LibraryViewModel::class.java]
                library.importFolder(tree)
            }
            compose.waitUntil(10_000) { !library.folderScanning.value && library.folderStatus.value != null }
            assertEquals(1, app.database.library().getTracks().count { it.sourceRef == tree.toString() })

            // Add a second WAV and an unsupported .qmcflac file, then trigger foreground auto-update.
            automation.adoptShellPermissionIdentity("android.permission.MANAGE_DOCUMENTS")
            val songTwo = checkNotNull(DocumentsContract.createDocument(resolver, root, "audio/wav", "two.wav"))
            checkNotNull(resolver.openOutputStream(songTwo)).use { it.write(testWav()) }
            val songTwoUri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getDocumentId(songTwo)).toString()
            DocumentsContract.createDocument(resolver, root, "application/octet-stream", "locked.qmcflac")
            automation.dropShellPermissionIdentity()

            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                library.refreshAuthorizedFoldersIfDue(force = true)
            }
            compose.waitUntil(10_000) {
                !library.folderScanning.value &&
                    runBlocking(Dispatchers.IO) { app.database.library().getTracks().count { it.sourceRef == tree.toString() } } == 2
            }

            compose.onNodeWithTag("track_$songTwoUri").performScrollTo().assertTextContains("可离线", substring = true)

            compose.onNodeWithTag("nav_settings").performClick()
            compose.onNodeWithTag("folder_summary_$tree").performScrollTo().assertTextContains("2 首音频", substring = true)
            compose.onNodeWithTag("folder_summary_$tree").assertTextContains("不支持的加密文件 1 个", substring = true)
            compose.onNodeWithTag("folder_summary_$tree").assertTextContains("locked.qmcflac", substring = true)

            // Delete one WAV and rescan; only the surviving WAV remains.
            automation.adoptShellPermissionIdentity("android.permission.MANAGE_DOCUMENTS")
            DocumentsContract.deleteDocument(resolver, songOne)
            automation.dropShellPermissionIdentity()
            InstrumentationRegistry.getInstrumentation().runOnMainSync { library.rescanFolder(tree.toString()) }
            compose.waitUntil(10_000) {
                !library.folderScanning.value &&
                    runBlocking(Dispatchers.IO) { app.database.library().getTracks().count { it.sourceRef == tree.toString() } } == 1
            }

            // Introduce an unreadable WAV; scan failure keeps existing tracks and surfaces SCAN_FAILED.
            automation.adoptShellPermissionIdentity("android.permission.MANAGE_DOCUMENTS")
            val broken = checkNotNull(DocumentsContract.createDocument(resolver, root, "audio/wav", "broken.wav"))
            automation.dropShellPermissionIdentity()
            InstrumentationRegistry.getInstrumentation().runOnMainSync { library.rescanFolder(tree.toString()) }
            compose.waitUntil(10_000) {
                !library.folderScanning.value &&
                    library.folderStates.value.firstOrNull { it.treeUri == tree.toString() }?.health == FolderHealth.SCAN_FAILED
            }
            assertEquals(1, app.database.library().getTracks().count { it.sourceRef == tree.toString() })
            compose.onNodeWithTag("folder_error_$tree").performScrollTo().assertIsDisplayed()

            // Remove the broken file, revoke persistable permission, and verify PERMISSION_EXPIRED + recovery UI.
            automation.adoptShellPermissionIdentity("android.permission.MANAGE_DOCUMENTS")
            DocumentsContract.deleteDocument(resolver, broken)
            if (resolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission }) {
                resolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            automation.dropShellPermissionIdentity()
            InstrumentationRegistry.getInstrumentation().runOnMainSync { library.refreshFolderStates() }
            compose.waitUntil(10_000) {
                library.folderStates.value.firstOrNull { it.treeUri == tree.toString() }?.health == FolderHealth.PERMISSION_EXPIRED
            }
            assertEquals(1, app.database.library().getTracks().count { it.sourceRef == tree.toString() })
            compose.onNodeWithTag("folder_expired_$tree").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("reauthorize_$tree").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("folder_source_guide").performScrollTo().assertIsDisplayed()

            Espresso.pressBack()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("library_list").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("library_list").performScrollToNode(hasTestTag("track_$songTwoUri"))
            compose.onNodeWithTag("track_$songTwoUri").assertTextContains("需重新授权", substring = true)

            // Re-grant permission and rescan -> returns cleanly to ACTIVE.
            automation.adoptShellPermissionIdentity("android.permission.MANAGE_DOCUMENTS")
            context.grantUriPermission(
                context.packageName,
                tree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
            )
            resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            automation.dropShellPermissionIdentity()
            InstrumentationRegistry.getInstrumentation().runOnMainSync { library.rescanFolder(tree.toString()) }
            compose.waitUntil(10_000) {
                !library.folderScanning.value &&
                    library.folderStates.value.firstOrNull { it.treeUri == tree.toString() }?.health == FolderHealth.ACTIVE
            }
            assertTrue(app.database.library().getTracks().any { it.sourceRef == tree.toString() })
            compose.onNodeWithTag("library_list").performScrollToNode(hasTestTag("track_$songTwoUri"))
            compose.onNodeWithTag("track_$songTwoUri").assertTextContains("可离线", substring = true)
        } finally {
            app.database.library().getTracks()
                .filter { it.sourceKind == TrackSource.DOCUMENT_TREE && it.sourceRef == tree.toString() }
                .map { it.uri }
                .chunked(500)
                .forEach { app.database.library().deleteTracks(it) }
            FolderStateStore(folderStateFile(app)).remove(tree.toString())
            automation.adoptShellPermissionIdentity("android.permission.MANAGE_DOCUMENTS")
            if (resolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission }) {
                resolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            DocumentsContract.deleteDocument(resolver, root)
            automation.dropShellPermissionIdentity()
        }
    }
}
