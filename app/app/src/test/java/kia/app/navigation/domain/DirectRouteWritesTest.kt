package kia.app.navigation.domain

import kia.app.protocol.adapter.AdapterTxOutcome
import org.junit.Assert.assertEquals
import org.junit.Test

class DirectRouteWritesTest {
    @Test fun confirmedDirectKeepsDistanceTimeAndTextRetryableAfterRefusedWrite() {
        for (value in listOf("4.5 km", "14:50", "street")) {
            var sent = ""
            var attempts = 0
            for (result in listOf(AdapterTxOutcome.BLOCKED, AdapterTxOutcome.WRITTEN, AdapterTxOutcome.WRITTEN)) {
                if (value != sent) rememberRouteWrite(true, { sent = value }) { attempts++; result }
            }
            assertEquals(value, sent)
            assertEquals(2, attempts)
        }
    }

    @Test fun otherProfilesKeepTheirPreviouslyQueuedValueBeforeCallingTheTransport() {
        val sequence = mutableListOf<String>()
        rememberRouteWrite(false, { sequence += "remember" }) {
            sequence += "write"
            AdapterTxOutcome.QUEUED
        }
        assertEquals(listOf("remember", "write"), sequence)
    }
}
