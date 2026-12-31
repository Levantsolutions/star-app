package com.starucation.core.ios

import com.starucation.core.runSuspend
import com.starucation.core.update.AppConfig
import com.starucation.core.update.ConfigChecker
import com.starucation.core.update.ConfigFetcher
import com.starucation.core.update.ConfigUpdater
import com.starucation.core.update.ConfigVersion
import com.starucation.core.update.FetchResult
import com.starucation.core.update.PinnedKey
import com.starucation.core.update.PinnedKeys
import com.starucation.core.update.SignatureVerifier
import com.starucation.core.update.StoredConfig
import com.starucation.core.update.UpdateOutcome
import com.starucation.core.update.UpdaterState
import com.starucation.core.update.isoInstantMillis
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** I6 (D-325): the signed config's store on the simulator, as Android's FileConfigStore behaves. */
class IosConfigStoreTest {
    private companion object {
        val SLOTS = setOf("a", "b", "c")
    }

    private fun freshRoot() = Path(SystemTemporaryDirectory, "config-test-" + Random.nextLong().toULong())

    private fun stored(epoch: Long, seq: Long, demo: String? = null) = StoredConfig(ConfigVersion(epoch, seq), "{\"seq\":$seq}", demo)

    @Test
    fun aCommitReadsBackAndOutlivesTheInstance() {
        val root = freshRoot()
        val store = IosConfigStore(root)
        assertNull(store.current())
        store.commit(stored(1, 1, demo = "{\"demo\":1}"))
        assertEquals(stored(1, 1, demo = "{\"demo\":1}"), store.current())
        assertEquals(stored(1, 1, demo = "{\"demo\":1}"), IosConfigStore(root).current())  // read from the files
    }

    @Test
    fun aRollbackRestoresThePreviousGenerationAndKeepsNoOther() {
        val root = freshRoot()
        val store = IosConfigStore(root)
        store.commit(stored(1, 1))
        store.commit(stored(1, 2))
        store.commit(stored(1, 3))
        assertEquals(2, SystemFileSystem.list(root).count { it.name in SLOTS })  // the current and the previous
        assertEquals(ConfigVersion(1, 3), store.rollback())
        assertEquals(stored(1, 2), store.current())
        assertEquals(stored(1, 2), IosConfigStore(root).current())
        assertEquals(ConfigVersion(1, 2), store.rollback())
        assertNull(store.current())
        assertNull(store.rollback())
    }

    @Test
    fun aDamagedGenerationReadsAsNone() {
        val root = freshRoot()
        IosConfigStore(root).commit(stored(1, 1))
        val generation = SystemFileSystem.list(root).single { it.name in SLOTS }
        SystemFileSystem.delete(Path(generation, "meta"))
        assertNull(IosConfigStore(root).current())
        SystemFileSystem.delete(Path(root, "current"))
        assertNull(IosConfigStore(root).current())
    }

    @Test
    fun theStateReadsBackAndADamagedOneIsTheDefault() {
        val root = freshRoot()
        val state = UpdaterState(lastSuccessMillis = 7, etag = "W/\"1\"", awaitingCleanStart = true, failedStarts = 1,
            blocked = setOf(ConfigVersion(1, 2), ConfigVersion(2, 1)), highest = ConfigVersion(2, 3))
        IosConfigStore(root).updateState { state }
        assertEquals(state, IosConfigStore(root).state)
        IosConfigStore(root).updateState { it.copy(failedStarts = 0) }
        assertEquals(state.copy(failedStarts = 0), IosConfigStore(root).state)
        val damaged = freshRoot()
        IosConfigStore(damaged)
        assertEquals(UpdaterState(), IosConfigStore(damaged).state)
    }

    @Test
    fun theFolderIsExcludedFromBackup() {
        assertTrue(IosConfigStore(freshRoot()).excludedFromBackup())
    }

    /** The liaison's term for I6: a config whose signature is refused leaves the previous generation in place. */
    @OptIn(ExperimentalEncodingApi::class)
    @Test
    fun aRefusedConfigLeavesThePreviousGenerationInPlace() = runSuspend {
        val root = freshRoot()
        val store = IosConfigStore(root)
        val keys = PinnedKeys("dev", mapOf("k1" to PinnedKey(1, ByteArray(32) { 1 })))
        fun signed(seq: Long): String {
            // the shape ConfigUpdaterTest signs with the JDK; here the verifier stands in for the signature
            val payload = ("""{"v":1,"typ":"${AppConfig.TYP}","env":"dev","kid":"k1","epoch":1,"seq":$seq,""" +
                """"issuedAt":"2026-12-01T00:00:00Z","expiresAt":"2026-12-30T00:00:00Z",""" +
                """"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"contractVersion":"1",""" +
                """"strings":{"en":{"today.title":"Today"},"ar":{"today.title":"اليوم"}},""" +
                """"brand":{"--star-brand-blue":"#1E3A8A"},"notices":[],"kill":{}}""").encodeToByteArray()
            return """{"payload":"${Base64.UrlSafe.encode(payload)}","sig":"${Base64.UrlSafe.encode(ByteArray(64))}","kid":"k1"}"""
        }
        var answer = signed(1)
        val fetcher = object : ConfigFetcher {
            override suspend fun fetchConfig(etag: String?): FetchResult = FetchResult.Body(answer, null)
            override suspend fun fetchDemo(path: String): String? = null
        }
        fun updater(verifier: SignatureVerifier) = ConfigUpdater(fetcher, ConfigChecker(keys, verifier), store,
            sha256Hex = { "" }, nowMillis = { isoInstantMillis("2026-12-04T00:00:00Z") })
        assertEquals(UpdateOutcome.UPDATED, updater { _, _, _ -> true }.run(metered = false).outcome)
        val held = store.current()
        assertEquals(ConfigVersion(1, 1), held?.version)
        val generations = SystemFileSystem.list(root).filter { it.name in SLOTS }.map { it.name }.toSet()
        answer = signed(2)
        assertEquals(UpdateOutcome.REJECTED, updater { _, _, _ -> false }.run(metered = false).outcome)
        assertEquals(held, store.current())
        assertEquals(held, IosConfigStore(root).current())
        assertEquals(generations, SystemFileSystem.list(root).filter { it.name in SLOTS }.map { it.name }.toSet())
    }
}
