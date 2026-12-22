package com.starucation.app

import android.app.Application
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.starucation.app.platform.AndroidScratchFiles
import com.starucation.app.platform.SecureStore
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * D-155: a photo being taken (photos-in-progress/, where the camera app writes) can show a child or their work, so every
 * wipe removes it: sign-out and a refused session (they share one wipe), a 401 or an expired session, an expired sealed
 * session at a start, the lock's key gone and "Sign in again instead". A folder left by a stopped app is emptied at the
 * next start. The real graph, with a software store key (Robolectric has no Keystore).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PhotosWipeTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }
    private fun graph() = AppGraph(app) { name, exposed ->
        SecureStore(app, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) }
    }
    private val photos get() = File(app.filesDir, AndroidScratchFiles.DIR)

    @Before
    fun setUp() {
        File(app.noBackupFilesDir, "secure").deleteRecursively()
        photos.mkdirs()
        File(photos, "capture-1.jpg").writeText("made-up")
        File(photos, "capture-2.jpg").writeText("made-up")
    }

    private fun assertNoPhotos() = assertFalse(photos.exists(), "no photo being taken outlives the wipe")

    @Test
    fun signOutsWipeAndARefusedSession() { graph().dropRefusedSession("person-1"); assertNoPhotos() }

    @Test
    fun a401OrAnExpiredSession() { graph().clearSession(); assertNoPhotos() }

    @Test
    fun anExpiredSealedSessionAtAStart() { graph().sessionLock.forgetLockedSession(); assertNoPhotos() }

    @Test
    fun theLockKeyGoneOrSignInAgainInstead() { graph().sessionLock.forgetLockedAccount(); assertNoPhotos() }

    @Test
    fun aFolderLeftByAStoppedAppIsEmptiedAtTheNextStart() {
        // StarApplication.onCreate runs this sweep first, before any screen opens.
        assertEquals(2, AndroidScratchFiles.scratch(app).sweep())
        assertTrue(photos.list().isNullOrEmpty())
        val start = listOf("src/main/java/com/starucation/app/StarApplication.kt", "androidApp/src/main/java/com/starucation/app/StarApplication.kt")
            .map(::File).first { it.exists() }.readText()
        assertTrue("AndroidScratchFiles.scratch(this).sweep()" in start, "the start still runs the sweep")
    }

    @Test
    fun aPhotoScreenClosingAfterAWipeDoesNotMakeTheFolderAgain() {
        graph().clearSession()
        // The photo screen's close sweep: before, it made the folder again, so a camera app still open could write into it.
        AndroidScratchFiles.scratch(app).sweep()
        AndroidScratchFiles(app).delete("capture-1.jpg")
        assertNoPhotos()
    }

    @Test
    fun theFolderIsMadeAgainForTheNextPhoto() {
        AndroidScratchFiles.wipe(app)
        assertTrue(AndroidScratchFiles(app).create().startsWith("capture-"))
        assertTrue(photos.exists())
    }
}
