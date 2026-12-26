package org.fossify.filemanager.helpers

import android.content.Intent
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.drawerlayout.widget.DrawerLayout
import androidx.recyclerview.widget.SimpleItemAnimator
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beGoneIf
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getBottomNavigationBackgroundColor
import org.fossify.commons.extensions.getContrastColor
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.internalStoragePath
import org.fossify.commons.helpers.TAB_FILES
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.filemanager.R
import org.fossify.filemanager.activities.FavoritesActivity
import org.fossify.filemanager.activities.SimpleActivity
import org.fossify.filemanager.adapters.SidePanelAdapter
import org.fossify.filemanager.databinding.ActivityMainBinding
import org.fossify.filemanager.extensions.config
import org.fossify.filemanager.extensions.openStorageLocation
import org.fossify.filemanager.interfaces.SidePanelListener
import org.fossify.filemanager.models.StorageLocation

/**
 * The panel on the left with the favorites and all storage devices. It has a fixed place on big screens like those of
 * tablets, on smaller ones it is a drawer. The button in the search bar shows and hides it.
 *
 * @param getCurrentPath path of the folder that is shown at the moment, empty if there is none
 * @param openPath opens a folder
 */
class SidePanel(
    private val activity: SimpleActivity,
    private val binding: ActivityMainBinding,
    private val getCurrentPath: () -> String,
    private val openPath: (path: String) -> Unit,
) : SidePanelListener {
    companion object {
        private const val MIN_SMALLEST_WIDTH_DP = 600
        private const val MIN_WIDTH_DP = 700

        // USB drives come and go without Android telling the app about it
        private const val REFRESH_INTERVAL_MS = 4000L
    }

    // the panel needs the tab with the folders to open something
    val isAvailable = activity.config.showTabs and TAB_FILES != 0

    private val config = activity.config
    private val list = binding.sidePanelList
    private val drawer = binding.mainDrawer
    private val adapter = SidePanelAdapter(this)
    private val isFixed = activity.resources.configuration.isBigScreen()
    private val button = ImageView(activity)
    private val locationsHelper = StorageLocationsHelper(activity)
    private var locations = emptyList<StorageLocation>()
    private var isLoadingLocations = false

    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (isShown()) {
                loadLocations()
            }
            list.postDelayed(this, REFRESH_INTERVAL_MS)
        }
    }

    init {
        list.adapter = adapter
        (list.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false

        if (!isAvailable) {
            drawer.removeView(list)
        } else {
            if (isFixed) {
                moveListOutOfDrawer()
            } else {
                loadLocationsWhenDrawerOpens()
            }

            setupButton()
            showItems()
        }
    }

    fun onResume() {
        if (!isAvailable) {
            return
        }

        button.applyColorFilter(activity.getProperBackgroundColor().getContrastColor())
        list.setBackgroundColor(activity.getBottomNavigationBackgroundColor())
        adapter.notifyItemRangeChanged(0, adapter.itemCount)
        refresh()
        list.postDelayed(refreshRunnable, REFRESH_INTERVAL_MS)
    }

    fun onPause() {
        list.removeCallbacks(refreshRunnable)
    }

    /** Has to be called when another folder is shown, or when favorites or files changed. */
    fun refresh() {
        if (isAvailable) {
            showItems()
            loadLocations()
        }
    }

    fun onBackPressed(): Boolean {
        val isDrawerOpen = isAvailable && !isFixed && drawer.isDrawerOpen(list)
        if (isDrawerOpen) {
            drawer.closeDrawer(list)
        }
        return isDrawerOpen
    }

    override fun favoritesHeaderClicked() {
        config.expandSidePanelFavorites = !config.expandSidePanelFavorites
        showItems()
    }

    override fun editFavoritesClicked() {
        closeDrawer()
        activity.startActivity(Intent(activity, FavoritesActivity::class.java))
    }

    override fun favoriteClicked(path: String) {
        closeDrawer()
        openPath(path)
    }

    override fun storageClicked(location: StorageLocation) {
        closeDrawer()
        activity.openStorageLocation(location) {
            openPath(it)
        }
    }

    private fun Configuration.isBigScreen(): Boolean {
        return smallestScreenWidthDp >= MIN_SMALLEST_WIDTH_DP && screenWidthDp >= MIN_WIDTH_DP
    }

    private fun isShown() = if (isFixed) list.isVisible else drawer.isDrawerVisible(list)

    private fun moveListOutOfDrawer() {
        drawer.removeView(list)
        val width = activity.resources.getDimensionPixelSize(R.dimen.side_panel_width)
        binding.mainRow.addView(list, 0, LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT))
        list.beVisibleIf(config.showSidePanel)
    }

    private fun loadLocationsWhenDrawerOpens() {
        drawer.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerOpened(drawerView: View) = loadLocations()
        })
    }

    private fun setupButton() {
        button.apply {
            id = R.id.side_panel_button
            contentDescription = activity.getString(R.string.toggle_side_panel)
            setImageResource(R.drawable.ic_side_panel_vector)
            setPaddingRelative(resources.getDimensionPixelSize(R.dimen.activity_margin), 0, 0, 0)
            setOnClickListener { toggle() }
        }

        val width = ViewGroup.LayoutParams.WRAP_CONTENT
        val height = ViewGroup.LayoutParams.MATCH_PARENT
        val layoutParams = RelativeLayout.LayoutParams(width, height).apply {
            addRule(RelativeLayout.ALIGN_PARENT_START)
            addRule(RelativeLayout.CENTER_VERTICAL)
        }

        binding.mainMenu.binding.apply {
            toolbarContainer.addView(button, layoutParams)
            topToolbarSearchIcon.updateLayoutParams<RelativeLayout.LayoutParams> {
                addRule(RelativeLayout.END_OF, R.id.side_panel_button)
            }
        }

        // the search needs the space
        binding.mainMenu.apply {
            val oldSearchClosedListener = onSearchClosedListener
            onSearchOpenListener = { button.beGone() }
            onSearchClosedListener = {
                oldSearchClosedListener?.invoke()
                button.beVisible()
            }
        }
    }

    private fun toggle() {
        if (isFixed) {
            config.showSidePanel = !config.showSidePanel
            list.beGoneIf(!config.showSidePanel)
            refresh()
        } else {
            drawer.openDrawer(list)
        }
    }

    private fun closeDrawer() {
        if (!isFixed) {
            drawer.closeDrawer(list)
        }
    }

    private fun showItems() {
        val items = buildSidePanelItems(
            favorites = config.favorites,
            areFavoritesExpanded = config.expandSidePanelFavorites,
            locations = locations,
            currentPath = getCurrentPath()
        )
        adapter.submitList(items)
    }

    private fun loadLocations() {
        if (isLoadingLocations) {
            return
        }

        isLoadingLocations = true
        ensureBackgroundThread {
            val newLocations = locationsHelper.getLocations()
            activity.runOnUiThread {
                isLoadingLocations = false
                val removedLocations = locations.filter { old -> newLocations.none { it.path == old.path } }
                locations = newLocations
                showItems()
                leaveRemovedLocations(removedLocations)
            }
        }
    }

    private fun leaveRemovedLocations(removedLocations: List<StorageLocation>) {
        val currentPath = getCurrentPath()
        if (removedLocations.any { currentPath == it.path || currentPath.startsWith("${it.path}/") }) {
            openPath(activity.internalStoragePath)
        }
    }
}
