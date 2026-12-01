package com.yuyan.inputmethod.core

import org.junit.Assert.assertEquals
import org.junit.Test

class RimeNotificationTest {
    @Test
    fun parsesSchemaNotification() {
        val event = RimeNotification.create("schema", "luna/pinyin") as RimeNotification.SchemaNotification
        assertEquals("luna", event.schemaId)
        assertEquals("pinyin", event.schemaName)
        assertEquals(RimeNotification.MessageType.Schema, event.messageType)
    }

    @Test
    fun parsesOptionNotification() {
        val enabled = RimeNotification.create("option", "ascii_mode") as RimeNotification.OptionNotification
        val disabled = RimeNotification.create("option", "!ascii_mode") as RimeNotification.OptionNotification
        assertEquals("ascii_mode", enabled.option)
        assertEquals(true, enabled.value)
        assertEquals(false, disabled.value)
    }

    @Test
    fun unknownTypesArePreserved() {
        val event = RimeNotification.create("future", "payload") as RimeNotification.UnknownNotification
        assertEquals("payload", event.messageValue)
        assertEquals(RimeNotification.MessageType.Unknown, event.messageType)
    }
}
