package io.github.legogit007.tvrouter

import io.github.legogit007.tvrouter.ui.allowedParent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The allow list you set on the TV (Blocking.withAllowed, RouterScreen's allowedParent). */
class AllowListTest {
    @Test fun allowAppendsOnce() {
        val one = Blocking.withAllowed(emptyList(), "a.example", true)
        assertEquals(listOf("a.example"), one)
        assertEquals(listOf("a.example"), Blocking.withAllowed(one, "a.example", true))
    }

    @Test fun allowKeepsOrderAndNormalizes() = assertEquals(
        listOf("a.example", "b.example"),
        Blocking.withAllowed(listOf("a.example"), " B.Example. ", true)
    )

    @Test fun disallowRemovesOnlyThatName() =
        assertEquals(listOf("b.example"), Blocking.withAllowed(listOf("a.example", "b.example"), "a.example", false))

    @Test fun disallowUnknownChangesNothing() {
        val list = listOf("a.example")
        assertEquals(list, Blocking.withAllowed(list, "x.example", false))
    }

    @Test fun blankNameIgnored() = assertEquals(listOf("a.example"), Blocking.withAllowed(listOf("a.example"), "  ", true))

    @Test fun parentCoversSubdomain() = assertEquals("example.com", allowedParent("ads.example.com", listOf("example.com")))

    @Test fun exactNameIsNotItsOwnParent() = assertNull(allowedParent("example.com", listOf("example.com")))

    @Test fun suffixWithoutDotIsNotAParent() = assertNull(allowedParent("badexample.com", listOf("example.com")))
}
