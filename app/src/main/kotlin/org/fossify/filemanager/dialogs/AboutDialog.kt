package org.fossify.filemanager.dialogs

import android.app.Activity
import android.content.Intent
import org.fossify.commons.activities.LicenseActivity
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.launchViewIntent
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.helpers.APP_LICENSES
import org.fossify.commons.helpers.LICENSE_AUTOFITTEXTVIEW
import org.fossify.commons.helpers.LICENSE_GESTURE_VIEWS
import org.fossify.commons.helpers.LICENSE_GLIDE
import org.fossify.commons.helpers.LICENSE_PATTERN
import org.fossify.commons.helpers.LICENSE_REPRINT
import org.fossify.commons.helpers.LICENSE_ZIP4J
import org.fossify.filemanager.BuildConfig
import org.fossify.filemanager.R
import org.fossify.filemanager.databinding.DialogAboutBinding

/**
 * Replaces the About screen of the commons library, whose links lead to Fossify. Fossify has nothing to do with this
 * modified version and must not get questions or bug reports because of it.
 */
class AboutDialog(private val activity: Activity) {
    companion object {
        private const val SOURCE_CODE_URL = "https://github.com/kassandramat/Kass-File-Manager"
        private const val LICENSES = LICENSE_GLIDE or LICENSE_PATTERN or LICENSE_REPRINT or LICENSE_GESTURE_VIEWS or
            LICENSE_AUTOFITTEXTVIEW or LICENSE_ZIP4J
    }

    init {
        val binding = DialogAboutBinding.inflate(activity.layoutInflater)
        binding.aboutVersion.text = activity.getString(
            R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.FOSSIFY_VERSION
        )

        activity.getAlertDialogBuilder()
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.about_licenses) { _, _ -> showLicenses() }
            .setNeutralButton(R.string.about_source_code) { _, _ -> activity.launchViewIntent(SOURCE_CODE_URL) }
            .apply {
                activity.setupDialogStuff(binding.root, this, R.string.kass_app_name)
            }
    }

    private fun showLicenses() {
        Intent(activity, LicenseActivity::class.java).apply {
            putExtra(APP_LICENSES, LICENSES)
            activity.startActivity(this)
        }
    }
}
