package com.starucation.core.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConfigPushTest {
    private val routing = mapOf("from" to "/topics/config-dev", "google.message_id" to "0:1", "google.sent_time" to "1")

    @Test
    fun theConfigDataMessageIsAccepted() {
        assertTrue(ConfigPush.accepts(mapOf("kind" to "config", "v" to "1")))
        assertTrue(ConfigPush.accepts(routing + mapOf("kind" to "config", "v" to "1")))
    }

    @Test
    fun anyOtherKindOrVersionIsIgnored() {
        listOf(
            mapOf("kind" to "config", "v" to "2"),
            mapOf("kind" to "Config", "v" to "1"),
            mapOf("kind" to "config ", "v" to "1"),
            mapOf("kind" to "message", "v" to "1"),
            mapOf("kind" to "config"),
            mapOf("v" to "1"),
            mapOf("kind" to null, "v" to "1"),
            emptyMap(),
        ).forEach { assertFalse(ConfigPush.accepts(routing + it), it.toString()) }
    }

    @Test
    fun aMessageWithANotificationBlockIsIgnored() {
        listOf("gcm.n.title", "gcm.n.e", "gcm.notification.body", "notification").forEach { key ->
            assertFalse(ConfigPush.accepts(mapOf("kind" to "config", "v" to "1", key to "x")), key)
        }
    }

    @Test
    fun theTopicNamesTheEnvironment() {
        listOf("local", "ci", "sandbox-1", "sandbox-2", "sandbox", "dev", "qa", "uat", "dr", "production").forEach {
            assertEquals("config-$it", ConfigPush.topic(it))
        }
    }

    @Test
    fun anEnvironmentThatIsNotATopicNameGivesNoTopic() {
        listOf("", " ", "dev/1", "prod uction", "a%2F", "x".repeat(65)).forEach { assertNull(ConfigPush.topic(it), it) }
    }

    @Test
    fun thePushDelayStaysWithinTenMinutes() {
        assertEquals(0L, UpdateSchedule.pushDelay(0.0))
        assertEquals(UpdateSchedule.MAX_PUSH_DELAY_MILLIS, UpdateSchedule.pushDelay(1.0))
        assertEquals(UpdateSchedule.MAX_PUSH_DELAY_MILLIS, UpdateSchedule.pushDelay(7.0))
        assertEquals(0L, UpdateSchedule.pushDelay(-1.0))
    }

    @Test
    fun anExpiredBundleIsRetriedAtMostEveryHalfHourAndAfterTheClockMovesBack() {
        val step = UpdateSchedule.EXPIRED_RETRY_MILLIS
        assertTrue(UpdateSchedule.expiredRetryDue(null, 1_000L))
        assertFalse(UpdateSchedule.expiredRetryDue(1_000L, 1_000L))
        assertFalse(UpdateSchedule.expiredRetryDue(1_000L, 1_000L + step - 1))
        assertTrue(UpdateSchedule.expiredRetryDue(1_000L, 1_000L + step))
        assertTrue(UpdateSchedule.expiredRetryDue(1_000L + step, 1_000L))
    }
}
