package io.github.legogit007.tvrouter

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeExecutorTest {
    private val errors = AtomicReference<Exception?>()
    private val ex = SafeExecutor { errors.set(it) }

    @After fun tearDown() {
        ex.shutdownNow()
    }

    @Test fun exceptionIsReportedAndTheThreadCarriesOn() {
        val ran = CountDownLatch(1)
        ex.execute { error("could not save routes") }
        ex.execute { ran.countDown() }
        assertTrue("the task after a failing one didn't run", ran.await(5, TimeUnit.SECONDS))
        assertEquals("could not save routes", errors.get()?.message)
    }

    @Test fun failingErrorHandlerIsContained() {
        val bad = SafeExecutor { throw IllegalStateException("handler broke") }
        val ran = CountDownLatch(1)
        bad.execute { error("first") }
        bad.execute { ran.countDown() }
        assertTrue(ran.await(5, TimeUnit.SECONDS))
        bad.shutdownNow()
    }

    @Test fun tasksRunInOrderOnOneThread() {
        val order = mutableListOf<Int>()
        val done = CountDownLatch(1)
        for (i in 1..50) ex.execute { order += i }
        ex.execute { done.countDown() }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals((1..50).toList(), order)
    }
}
