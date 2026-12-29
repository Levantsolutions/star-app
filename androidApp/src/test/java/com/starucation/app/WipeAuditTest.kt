package com.starucation.app

import android.app.Application
import android.content.Context
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.starucation.app.platform.AndroidScratchFiles
import com.starucation.app.platform.SecureStore
import com.starucation.app.platform.SignView
import com.starucation.app.platform.SoftKeys
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.SchoolSession
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * D-218, the end-to-end wipe audit (child safety; MASVS-GAP-6): every store the app writes is filled for one account
 * through the real [AppGraph], with made-up demo data, then each wipe that ends an account runs and the whole app data
 * folder is scanned. After a wipe only these may stay, by design: the pending sign-out (D-030; the token sealed, sent
 * to end the sessions, then dropped) and the demo's progress (none written here), in no_backup/secure/, and the
 * language choice in the ui preferences; and files/config, the app's config bundles (the nightly update: the same for
 * everyone, nothing of an account). Nothing else at all: any other file or folder fails the audit, so a store
 * added later (a database, a DataStore, a WebView's data, a temp file) must be wiped or named here with its reason.
 * The made-up name, school, child, token and text are then looked for in every byte left.
 *
 * The secure stores use a software key, as Robolectric has no Keystore; on a phone their keysets are kept wrapped in
 * star_keyset_prefs, which holds no account data. The app has no WebView (Onboarding uses the browser), so a WebView
 * folder never appears. A session sealed under the app lock is wiped the same way (LockedAccountWipeTest).
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class WipeAuditTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }

    // Made-up, in Arabic as a school here would write them (the liaison's low on D-218): found by their bytes.
    private val name = "سارة التدقيق"
    private val school = "مدرسة التدقيق"
    private val child = "طفل-التدقيق-41"
    private val token = "audit-token-7c2f"
    private val text = "audit-text-9b1d"

    @Before
    fun clean() { app.dataDir.listFiles()?.forEach { it.deleteRecursively() } }

    private fun graph() = AppGraph(app, SoftKeys()) { store, exposed ->
        SecureStore(app, store, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) }
    }

    private fun put(dir: File, path: String) = File(dir, path).apply { parentFile?.mkdirs(); writeText(text) }

    /** Every store the app writes for an account, filled through the graph where it has a way in. */
    private fun signedIn(g: AppGraph): SchoolSession {
        val s = SchoolSession(g.host, token, FAR_FUTURE, Me("audit-person", name, Role.TEACHER, school, null))
        g.saveSession(s)
        g.offlineStore(s).write("inbox", text)
        g.checkoutMemory(s).save(text)
        g.childMemory(s).remember(child)
        AndroidScratchFiles(app).create() // a photo being taken
        put(app.cacheDir, SignView.DIR + "/doc") // a document to sign, API 26 to 29
        put(app.cacheDir, "other") // anything else in the cache
        put(File(app.noBackupFilesDir, "downloads"), "slip.pdf")
        app.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putString("language", "ar").commit()
        val left = files()
        assertTrue(left.any { it.startsWith("no_backup/secure/session-") }, "the session was saved: $left")
        assertTrue(left.any { it.startsWith("no_backup/secure/offline-") }, "the offline copy was saved: $left")
        assertTrue(left.any { it.startsWith("no_backup/secure/checkout-") }, "the checkouts were saved: $left")
        assertTrue(left.any { it.startsWith("files/" + AndroidScratchFiles.DIR + "/") }, "a photo is being taken: $left")
        assertTrue(app.getSharedPreferences("ui", Context.MODE_PRIVATE).all.keys.any { it.endsWith(".child") }, "a child is remembered")
        return s
    }

    /** Every file left in the app's data folder, relative to it. */
    private fun files(): List<String> {
        for (dir in listOf(app.filesDir, app.cacheDir, app.noBackupFilesDir)) {
            assertTrue(dir.canonicalPath.startsWith(app.dataDir.canonicalPath), "$dir is scanned")
        }
        return app.dataDir.walkTopDown().filter { it.isFile }.map { it.relativeTo(app.dataDir).path }.sorted().toList()
    }

    private fun assertNothingOfTheAccountLeft() {
        val left = files()
        val allowed = Regex("""no_backup/secure/(pending|demo)-[0-9a-f]+|shared_prefs/ui\.xml|files/config/.+""")
        assertEquals(emptyList(), left.filterNot(allowed::matches), "only the pending sign-out, the demo and the ui choices stay")
        val folders = app.dataDir.walkTopDown().filter { it.isDirectory && it != app.dataDir }.map { it.relativeTo(app.dataDir).path }
        val allowedFolders = setOf("files", "files/config", "cache", "no_backup", "no_backup/secure", "shared_prefs", "code_cache")
        assertEquals(emptyList(), folders.filterNot(allowedFolders::contains).toList(), "no other folder stays (photos, downloads, sign-view)")
        assertEquals(mapOf<String, Any?>("language" to "ar"), app.getSharedPreferences("ui", Context.MODE_PRIVATE).all, "only the language stays")
        for (path in left) {
            val found = readable(File(app.dataDir, path).readBytes())
            assertTrue(found.isEmpty(), "still readable in $path: $found")
        }
    }

    /** Each made-up mark found in [bytes], in UTF-8 or in UTF-16 either way round: the encodings a store could write. */
    private fun readable(bytes: ByteArray): List<String> =
        listOf(name, school, child, token, text, "audit-person").filter { mark ->
            listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16BE).any { bytes.has(mark.toByteArray(it)) }
        }

    private fun ByteArray.has(part: ByteArray): Boolean =
        (0..size - part.size).any { at -> part.indices.all { this[at + it] == part[it] } }

    @Test
    fun theScanFindsEachMarkInEveryEncodingAStoreCouldWrite() {
        // The scan itself (D-218's low): an Arabic name is found by its UTF-8 and UTF-16 bytes, which a scan of
        // ASCII text alone would never meet.
        for (charset in listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16BE)) {
            val bytes = byteArrayOf(1, 2) + name.toByteArray(charset) + byteArrayOf(3)
            assertEquals(listOf(name), readable(bytes), charset.name())
        }
        assertEquals(emptyList(), readable("nothing of the account".toByteArray()))
    }

    @Test
    fun signOutLeavesNothingOfTheAccount() {
        val g = graph()
        g.signOut(signedIn(g))
        assertNothingOfTheAccountLeft()
        assertTrue(files().any { it.startsWith("no_backup/secure/pending-") }, "the sign-out waits, sealed, to end the sessions")
    }

    @Test
    fun aRefusedSessionLeavesNothingOfTheAccount() {
        val g = graph()
        g.dropRefusedSession(signedIn(g).me.id)
        assertNothingOfTheAccountLeft()
    }

    @Test
    fun signInAgainInsteadAtTheLockLeavesNothingOfTheAccount() {
        // Also the key gone for good: whose the sealed session was is unknown, so what sign-out wipes goes (D-153).
        val g = graph()
        signedIn(g)
        g.sessionLock.forgetLockedAccount(com.starucation.core.session.Refusals.tokenKey(token)) // the lock's own key (re-check HIGH 1 (ii))
        assertNothingOfTheAccountLeft()
    }

    private companion object {
        const val FAR_FUTURE = 4_102_444_800_000L
    }
}
