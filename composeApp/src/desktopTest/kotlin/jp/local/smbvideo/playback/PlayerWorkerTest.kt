package jp.local.smbvideo.playback

import kotlinx.coroutines.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.*

class PlayerWorkerTest {
    @Test fun blockingNativeCallDoesNotBlockCallerDispatcher() = runBlocking {
        val worker = PlayerWorker()
        val entered = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val caller = Thread.currentThread()
        val task = async {
            worker.call {
                assertNotSame(caller, Thread.currentThread())
                entered.countDown()
                check(finish.await(5, TimeUnit.SECONDS))
            }
        }
        try {
            withTimeout(3_000) { while (entered.count > 0) delay(10) }
            // This coroutine must remain runnable while the simulated native call is blocked.
            delay(20)
            assertFalse(task.isCompleted)
        } finally { finish.countDown(); task.await(); worker.close {} }
    }

    @Test fun releaseWaitsForRunningNativeCallAndRunsOnce() = runBlocking {
        val worker = PlayerWorker()
        val entered = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val released = CountDownLatch(1)
        val active = AtomicBoolean(false)
        val releasedWhileActive = AtomicBoolean(false)
        val task = async {
            worker.call {
                active.set(true); entered.countDown()
                try { check(finish.await(5, TimeUnit.SECONDS)) } finally { active.set(false) }
            }
        }
        try {
            withTimeout(3_000) { while (entered.count > 0) delay(10) }
            worker.close { releasedWhileActive.set(active.get()); released.countDown() }
            worker.close { error("Duplicate release") }
            assertEquals(1, released.count)
        } finally { finish.countDown(); task.await() }
        withTimeout(3_000) { while (released.count > 0) delay(10) }
        assertFalse(releasedWhileActive.get())
    }
}
