package org.fossify.filemanager

import com.github.ajalt.reprint.core.Reprint
import org.fossify.commons.FossifyApp
import org.fossify.commons.extensions.isExternalStorageManager

class App : FossifyApp() {
    companion object {
        /** Android decides when it starts an app whether the app may read USB drives directly. */
        var hadAllFilesAccessAtStart = false
            private set
    }

    override val isAppLockFeatureAvailable = true

    override fun onCreate() {
        super.onCreate()
        hadAllFilesAccessAtStart = isExternalStorageManager()
        Reprint.initialize(this)
    }
}
