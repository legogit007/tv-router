package io.github.legogit007.tvrouter

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * A single background thread whose tasks can't crash the app.
 *
 * An exception thrown by a task passed to a plain executor's execute() goes
 * to the thread's uncaught-exception handler, and on Android that ends the
 * process. TV Router's VPN runs in that process, so a crash closes the VPN
 * interface and routed apps use the normal connection until GuardService
 * restarts routing. Here every task runs inside a catch
 * and an exception is reported to [onError] instead; the thread lives on for
 * the next task. Errors (OutOfMemoryError and the like) are not caught: the
 * process can't be trusted to carry on after those.
 */
class SafeExecutor(private val onError: (Exception) -> Unit) :
    ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue()) {

    override fun execute(command: Runnable) {
        super.execute {
            try {
                command.run()
            } catch (e: Exception) {
                try {
                    onError(e)
                } catch (_: Exception) {}
            }
        }
    }
}
