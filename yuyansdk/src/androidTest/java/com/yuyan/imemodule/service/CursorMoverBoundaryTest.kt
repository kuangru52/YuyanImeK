package com.yuyan.imemodule.service

import android.os.Build
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.lang.reflect.Proxy

/** 基础光标边界测试：验证普通文本框中不能越过文本首尾。 */
class CursorMoverBoundaryTest {
    private lateinit var host: FakeHost
    private lateinit var cache: EditorTextCache
    private lateinit var mover: CursorMover

    @Before
    fun setUp() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        onMain {
            host = FakeHost("abc", 1)
            cache = EditorTextCache { host.connection }
            val info = EditorInfo().apply {
                inputType = InputType.TYPE_CLASS_TEXT
                initialSelStart = host.cursor
                initialSelEnd = host.cursor
                setInitialSurroundingText(host.text)
            }
            cache.onStartInput(info)
            mover = CursorMover({ host.connection }, cache).apply { onStartInput(info) }
        }
    }

    @Test
    fun movesLeftByOneCharacter() = onMain {
        mover.move(KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals(0, host.cursor)
    }

    @Test
    fun movesRightByOneCharacter() = onMain {
        mover.move(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(2, host.cursor)
    }

    @Test
    fun doesNotMoveBeforeTextStart() = onMain {
        host.cursor = 0
        cache.onUpdateSelection(0, 0)
        mover.onSelectionReported(0, 0)
        mover.move(KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals(0, host.cursor)
    }

    @Test
    fun doesNotMovePastTextEnd() = onMain {
        host.cursor = host.text.length
        cache.onUpdateSelection(host.cursor, host.cursor)
        mover.onSelectionReported(host.cursor, host.cursor)
        mover.move(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(host.text.length, host.cursor)
    }

    private fun onMain(block: () -> Unit) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
    }

    private class FakeHost(val text: String, var cursor: Int) {
        val connection: InputConnection = Proxy.newProxyInstance(
            InputConnection::class.java.classLoader,
            arrayOf(InputConnection::class.java)
        ) { _, method, args ->
            when (method.name) {
                "setSelection" -> {
                    cursor = args!![0] as Int
                    true
                }
                "getTextAfterCursor" -> {
                    val length = args!![0] as Int
                    text.substring(cursor, (cursor + length).coerceAtMost(text.length))
                }
                "getTextBeforeCursor" -> {
                    val length = args!![0] as Int
                    text.substring((cursor - length).coerceAtLeast(0), cursor)
                }
                "toString" -> "CursorMoverFakeHost"
                "hashCode" -> System.identityHashCode(this)
                "equals" -> false
                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    Integer.TYPE -> 0
                    else -> null
                }
            }
        } as InputConnection
    }
}
