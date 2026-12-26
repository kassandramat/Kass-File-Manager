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
import androidx.recyclerview.widget.LinearLayoutManager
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
import org.fossify.commons.extensions.normalizeString
import org.fossify.commons.helpers.AlphanumericComparator
import org.fossify.commons.helpers.TAB_FILES
import org.fossify.filemanager.R
import org.fossify.filemanager.activities.FavoritesActivity
import org.fossify.filemanager.activities.SimpleActivity
import org.fossify.filemanager.adapters.SidePanelAdapter
import org.fossify.filemanager.databinding.ActivityMainBinding
import org.fossify.filemanager.extensions.config
import org.fossify.filemanager.extensions.openStorageLocation
import org.fossify.filemanager.interfaces.SidePanelListener
import org.fossify.filemanager.models.SidePanelContent
import org.fossify.filemanager.models.StorageLocation
import org.fossify.filemanager.models.StorageType
import org.fossify.filemanager.models.Subfolder
import org.fossify.filemanager.models.TrashSummary

/**
 * The panel on the left with the favorites, all storage devices with their folders and the recycle bin. It has a fixed
 * place on big screens like those of tablets, on smaller ones it is a drawer. The button in the search bar shows and
 * hides it.
 *
 * @param trashScreen null if there should be no recycle bin
 * @param getCurrentPath path of the folder that is shown at the moment, empty if there is none
 * @param openPath opens a folder
 */
class SidePanel(
    private val activity: SimpleActivity,
    private val binding: ActivityMainBinding,
    private val trashScreen: TrashScreen?,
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

    // the same order as in the list of files
    private val folderTree = FolderTree { first, second ->
        AlphanumericComparator().compare(first.normalizeString().lowercase(), second.normalizeString().lowercase())
    }
    private val trashHelper = TrashHelper(activity)
    private var locations = emptyList<StorageLocation>()
    private var subfolders = emptyMap<String, List<Subfolder>>()
    private var trashSummary: TrashSummary? = null
    private var expandedPath = ""

    private val locationsLoader = BackgroundLoader(activity, ::loadLocations, ::onLocationsLoaded)

    // separate, because it can take a while to find out the size of the recycle bin
    private val trashLoader = BackgroundLoader(activity, ::loadTrashSummary, ::onTrashSummaryLoaded)

    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (isShown()) {
                locationsLoader.startIfIdle()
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
                refreshWhenDrawerOpens()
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

    /** Has to be called when another folder or the recycle bin is shown, or when favorites or files changed. */
    fun refresh() {
        if (isAvailable) {
            showItems()
            locationsLoader.start()
            trashLoader.start()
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

    override fun folderClicked(path: String) {
        closeDrawer()
        openPath(path)
    }

    override fun storageClicked(location: StorageLocation) {
        closeDrawer()
        activity.openStorageLocation(location) {
            openPath(it)
        }
    }

    override fun folderToggled(path: String) {
        val expandedFolders = config.expandedFolders
        config.expandedFolders = if (path in expandedFolders) {
            // the folders in it should be collapsed too when it is expanded the next time
            expandedFolders.filterNot { it == path || it.startsWith("${path.trimEnd('/')}/") }.toSet()
        } else {
            expandedPath = path
            expandedFolders + path
        }
        showItems()
        locationsLoader.start()
    }

    override fun trashClicked() {
        closeDrawer()
        trashScreen?.open()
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

    private fun refreshWhenDrawerOpens() {
        drawer.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerOpened(drawerView: View) = refresh()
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
        val content = SidePanelContent(
            favorites = config.favorites,
            areFavoritesExpanded = config.expandSidePanelFavorites,
            locations = locations,
            expandedPaths = config.expandedFolders,
            subfolders = subfolders,
            trash = trashSummary,
            isTrashOpen = trashScreen?.isOpen == true,
            currentPath = getCurrentPath()
        )
        adapter.submitList(buildSidePanelItems(content)) {
            if (expandedPath in subfolders) {
                scrollToFolders(expandedPath)
                expandedPath = ""
            }
        }
    }

    /** The folders below the last visible row would appear out of sight. */
    private fun scrollToFolders(path: String) {
        val layoutManager = list.layoutManager as LinearLayoutManager
        val visibleRows = layoutManager.run { findLastCompletelyVisibleItemPosition() - findFirstVisibleItemPosition() }
        val rows = getRowsBelow(path, adapter.currentList)
        if (!rows.isEmpty() && visibleRows > 0) {
            list.smoothScrollToPosition(rows.last.coerceAtMost(rows.first + visibleRows - 1))
        }
    }

    private fun loadLocations(): Pair<List<StorageLocation>, Map<String, List<Subfolder>>> {
        val newLocations = locationsHelper.getLocations()
        val readablePaths = newLocations.filter { it.isReadable }.map { it.path }
        return newLocations to folderTree.load(readablePaths, config.expandedFolders, config.shouldShowHidden())
    }

    private fun onLocationsLoaded(result: Pair<List<StorageLocation>, Map<String, List<Subfolder>>>) {
        val (newLocations, newSubfolders) = result
        // the commons library only looks for SD cards when the app starts
        newLocations.firstOrNull { it.type == StorageType.SD_CARD }?.let { config.sdCardPath = it.path }

        val removedLocations = locations.filter { old -> newLocations.none { it.path == old.path } }
        if (removedLocations.isNotEmpty() || newLocations.size != locations.size) {
            // each SD card has a recycle bin of its own
            trashLoader.start()
        }

        locations = newLocations
        subfolders = newSubfolders
        showItems()
        leaveRemovedLocations(removedLocations)
    }

    private fun loadTrashSummary(): TrashSummary? {
        return if (trashScreen != null && trashHelper.isAvailable()) trashHelper.getSummary() else null
    }

    private fun onTrashSummaryLoaded(newSummary: TrashSummary?) {
        if (newSummary != trashSummary) {
            trashSummary = newSummary
            showItems()
            trashScreen?.refresh()
        }
    }

    private fun leaveRemovedLocations(removedLocations: List<StorageLocation>) {
        val currentPath = getCurrentPath()
        if (removedLocations.any { currentPath == it.path || currentPath.startsWith("${it.path}/") }) {
            openPath(activity.internalStoragePath)
        }
    }
}
