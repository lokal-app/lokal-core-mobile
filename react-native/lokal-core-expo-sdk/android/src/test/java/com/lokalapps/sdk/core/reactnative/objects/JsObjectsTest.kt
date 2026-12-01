package com.lokalapps.sdk.core.reactnative.objects

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class JsObjectsTest {
    private data class Call(val name: String)
    private val objects = JsObjects<Call>()

    @Test fun anObjectKeepsItsIdAndIsFoundByIt() {
        val call = Call("a")
        val news = mutableListOf<String>()
        val id = objects.id(call) { news += it }
        assertEquals(id, objects.id(call) { news += it })
        assertEquals("Only the first sight is new", listOf(id), news)
        assertSame(call, objects.get(id))
    }

    @Test fun equalObjectsGetTheirOwnIds() {
        val first = Call("same")
        val second = Call("same")
        assertNotEquals(objects.id(first), objects.id(second))
    }

    @Test fun aReleasedObjectIsForgotten() {
        val call = Call("a")
        val id = objects.id(call)
        assertTrue(objects.release(id))
        assertNull(objects.get(id))
        assertFalse(objects.release(id))
        assertNotEquals("It comes back with a new ID", id, objects.id(call))
    }
}
