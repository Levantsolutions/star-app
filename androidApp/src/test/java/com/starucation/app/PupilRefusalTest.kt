package com.starucation.app

import com.starucation.app.ui.screens.Load
import com.starucation.app.ui.screens.ShellModel
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.Refusal
import com.starucation.core.data.PupilProgress
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A pupil refused mid-session (403 `student_web_only`, contract step pupil) ends the session on the refusal's own
 * screen, once, and nothing is retried. Any other refusal leaves the session alone.
 */
class PupilRefusalTest {
    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    private object Memory : DemoProgressStore {
        override fun load(): String? = null
        override fun save(json: String) = Unit
        override fun clear() = Unit
    }

    private fun gradesRefusedWith(error: ApiError): Pair<List<Refusal?>, Int> {
        val demo = DemoSource(data, DemoProgress(Memory), "river-student", today = { CalendarDate(2026, 12, 7) }, nowIso = { "" })
        var calls = 0
        val source = object : SchoolDataSource by demo {
            override suspend fun progress(): ApiResult<PupilProgress> {
                calls++
                return ApiResult.Failed(error)
            }
        }
        val ended = mutableListOf<Refusal?>()
        val model = ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { com.starucation.core.capability.KillSwitches.NONE }, { ended += it }, {})
        model.grades.refresh()
        assertEquals(Load.Failed(error), model.grades.state.value)
        return ended to calls
    }

    @Test
    fun studentWebOnlyEndsTheSessionOnItsScreenWithoutRetrying() =
        assertEquals(listOf<Refusal?>(Refusal.STUDENT_WEB_ONLY) to 1, gradesRefusedWith(ApiError.Forbidden("student_web_only")))

    @Test
    fun signedOutAsksToSignInAgain() = assertEquals(listOf<Refusal?>(null) to 1, gradesRefusedWith(ApiError.SignInAgain))

    @Test
    fun anotherRefusalKeepsTheSession() = assertEquals(emptyList<Refusal?>() to 1, gradesRefusedWith(ApiError.Forbidden("forbidden")))
}
