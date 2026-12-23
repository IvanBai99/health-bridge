package id.harness.hcbridge.logic

import kotlinx.coroutines.CancellationException

/** Keep structured cancellation intact instead of turning cancelled work into a sync failure. */
internal inline fun <T> syncCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}
