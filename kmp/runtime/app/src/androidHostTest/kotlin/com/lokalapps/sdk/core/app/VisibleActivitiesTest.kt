package com.lokalapps.sdk.core.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class VisibleActivitiesTest {
    @Test fun theOneBeforeTakesOverWhenTheNewestStops() {
        val visible = VisibleActivities<Any>()
        val first = Any()
        val second = Any()
        visible.shown(first)
        visible.shown(second)
        assertSame(second, visible.current)
        visible.hidden(second)
        assertSame(first, visible.current)
        visible.hidden(first)
        assertNull(visible.current)
    }

    @Test fun equalActivitiesRemainIndependentByIdentity() {
        data class Host(val value: Int)
        val first = Host(1)
        val second = Host(1)
        assertEquals(first, second)
        val visible = VisibleActivities<Host>()
        visible.shown(first)
        visible.shown(second)
        visible.hidden(second)
        assertSame(first, visible.current)
    }
}
