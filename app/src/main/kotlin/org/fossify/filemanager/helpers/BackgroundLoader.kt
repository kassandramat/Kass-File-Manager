package org.fossify.filemanager.helpers

import android.app.Activity
import org.fossify.commons.helpers.ensureBackgroundThread

/**
 * Loads something in the background, but never more than once at the same time.
 *
 * @param load called in the background
 * @param onLoaded called on the main thread
 */
class BackgroundLoader<T>(
    private val activity: Activity,
    private val load: () -> T,
    private val onLoaded: (T) -> Unit,
) {
    private var isLoading = false
    private var isReloadNeeded = false

    /** Has to be called on the main thread after something changed. */
    fun start() {
        if (isLoading) {
            isReloadNeeded = true
            return
        }

        isLoading = true
        isReloadNeeded = false
        ensureBackgroundThread {
            val result = load()
            activity.runOnUiThread {
                isLoading = false
                if (!activity.isDestroyed) {
                    onLoaded(result)
                    if (isReloadNeeded) {
                        start()
                    }
                }
            }
        }
    }

    /** For regular checks. */
    fun startIfIdle() {
        if (!isLoading) {
            start()
        }
    }
}
