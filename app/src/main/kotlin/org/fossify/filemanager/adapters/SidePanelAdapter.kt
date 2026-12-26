package org.fossify.filemanager.adapters

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.LayoutRes
import androidx.core.content.ContextCompat
import androidx.core.view.updatePaddingRelative
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beInvisibleIf
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.formatSize
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.getTextSize
import org.fossify.commons.helpers.LOWER_ALPHA
import org.fossify.filemanager.R
import org.fossify.filemanager.databinding.ItemSidePanelEntryBinding
import org.fossify.filemanager.databinding.ItemSidePanelFavoritesHeaderBinding
import org.fossify.filemanager.databinding.ItemSidePanelFolderBinding
import org.fossify.filemanager.interfaces.SidePanelListener
import org.fossify.filemanager.models.SidePanelItem
import org.fossify.filemanager.models.StorageLocation
import org.fossify.filemanager.models.StorageType

class SidePanelAdapter(
    private val listener: SidePanelListener,
) : ListAdapter<SidePanelItem, SidePanelAdapter.ViewHolder>(ItemCallback()) {
    companion object {
        private const val EXPANDED_ROTATION = 180f
        private const val SMALLER_TEXT_FACTOR = 0.85f
        private const val FOLDER_TEXT_FACTOR = 0.95f
        private const val DIVIDER_ALPHA = 0.2f
        private const val SUBTITLE_ALPHA = 0.8f
        private const val UNAVAILABLE_ALPHA = 0.5f
        private const val ALMOST_FULL_PERCENTAGE = 90

        // deeper folders are not indented any further, otherwise there would be no space for their names
        private const val MAX_INDENTED_LEVEL = 7
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view)

    @LayoutRes
    override fun getItemViewType(position: Int) = when (getItem(position)) {
        is SidePanelItem.FavoritesHeader -> R.layout.item_side_panel_favorites_header
        is SidePanelItem.FavoritesHint -> R.layout.item_side_panel_favorites_hint
        is SidePanelItem.Favorite, is SidePanelItem.Storage, is SidePanelItem.Trash -> R.layout.item_side_panel_entry
        is SidePanelItem.Folder -> R.layout.item_side_panel_folder
        is SidePanelItem.Divider -> R.layout.item_side_panel_divider
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        return ViewHolder(LayoutInflater.from(parent.context).inflate(viewType, parent, false))
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val view = holder.itemView
        when (val item = getItem(position)) {
            is SidePanelItem.FavoritesHeader -> bindFavoritesHeader(ItemSidePanelFavoritesHeaderBinding.bind(view), item)
            is SidePanelItem.FavoritesHint -> (view as TextView).apply {
                setTextColor(context.getProperTextColor())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, context.getTextSize() * SMALLER_TEXT_FACTOR)
            }

            is SidePanelItem.Favorite -> bindFavorite(ItemSidePanelEntryBinding.bind(view), item)
            is SidePanelItem.Storage -> bindStorage(ItemSidePanelEntryBinding.bind(view), item)
            is SidePanelItem.Folder -> bindFolder(ItemSidePanelFolderBinding.bind(view), item)
            is SidePanelItem.Trash -> bindTrash(ItemSidePanelEntryBinding.bind(view), item)
            is SidePanelItem.Divider -> {
                view.setBackgroundColor(view.context.getProperTextColor().adjustAlpha(DIVIDER_ALPHA))
            }
        }
    }

    private fun bindFavoritesHeader(binding: ItemSidePanelFavoritesHeaderBinding, item: SidePanelItem.FavoritesHeader) {
        val context = binding.root.context
        val textColor = context.getProperTextColor()
        binding.apply {
            arrayOf(sidePanelFavoritesIcon, sidePanelFavoritesEdit, sidePanelFavoritesChevron).forEach {
                it.applyColorFilter(textColor)
            }

            sidePanelFavoritesTitle.setTextColor(textColor)
            sidePanelFavoritesTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, context.getTextSize())
            sidePanelFavoritesEdit.setOnClickListener { listener.editFavoritesClicked() }
            sidePanelFavoritesChevron.rotation = if (item.isExpanded) EXPANDED_ROTATION else 0f
            sidePanelFavoritesChevron.contentDescription = context.getString(
                if (item.isExpanded) R.string.collapse_favorites else R.string.expand_favorites
            )

            root.setOnClickListener { listener.favoritesHeaderClicked() }
        }
    }

    private fun bindFavorite(binding: ItemSidePanelEntryBinding, item: SidePanelItem.Favorite) {
        val parent = if (item.isAvailable) {
            item.parent
        } else {
            binding.root.context.getString(R.string.storage_not_connected)
        }

        val alpha = if (item.isAvailable) 1f else UNAVAILABLE_ALPHA
        bindEntry(binding, item.name, parent, R.drawable.ic_folder_vector, item.isSelected, alpha)
        binding.root.setOnClickListener { listener.folderClicked(item.path) }
    }

    private fun bindStorage(binding: ItemSidePanelEntryBinding, item: SidePanelItem.Storage) {
        val context = binding.root.context
        val location = item.location
        val icon = when (location.type) {
            StorageType.INTERNAL -> R.drawable.ic_device_vector
            StorageType.SD_CARD -> R.drawable.ic_sd_card_vector
            StorageType.USB -> R.drawable.ic_usb_vector
        }

        val freeSpace = if (location.hasKnownSize) {
            context.getString(R.string.free_of_total, location.freeBytes.formatSize(), location.totalBytes.formatSize())
        } else {
            ""
        }

        bindEntry(binding, location.label, freeSpace, icon, item.isSelected)
        bindUsage(binding, location)
        binding.root.setOnClickListener { listener.storageClicked(location) }
        binding.sidePanelEntryChevron.beVisibleIf(location.isReadable)
        bindChevron(binding.sidePanelEntryChevron, location.path, location.label, item.isExpanded)
    }

    private fun bindFolder(binding: ItemSidePanelFolderBinding, item: SidePanelItem.Folder) {
        val context = binding.root.context
        val resources = context.resources
        val textColor = context.getProperTextColor()
        val indentation = resources.getDimensionPixelSize(R.dimen.side_panel_folder_indentation)
        binding.apply {
            val level = item.level.coerceAtMost(MAX_INDENTED_LEVEL)
            root.updatePaddingRelative(start = resources.getDimensionPixelSize(R.dimen.normal_margin) + level * indentation)
            sidePanelFolderIcon.applyColorFilter(textColor)
            sidePanelFolderTitle.text = item.name
            sidePanelFolderTitle.setTextColor(textColor)
            sidePanelFolderTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, context.getTextSize() * FOLDER_TEXT_FACTOR)
            sidePanelFolderChevron.beInvisibleIf(!item.isExpandable)
            bindChevron(sidePanelFolderChevron, item.path, item.name, item.isExpanded)
            highlight(root, item.isSelected)
            root.setOnClickListener { listener.folderClicked(item.path) }
        }
    }

    private fun bindTrash(binding: ItemSidePanelEntryBinding, item: SidePanelItem.Trash) {
        val context = binding.root.context
        val count = item.summary.count
        val content = if (count > 0) {
            val items = context.resources.getQuantityString(R.plurals.items, count, count)
            context.getString(R.string.trash_summary, items, item.summary.size.formatSize())
        } else {
            context.getString(R.string.trash_empty)
        }

        bindEntry(binding, context.getString(R.string.recycle_bin), content, R.drawable.ic_delete_vector, item.isSelected)
        binding.root.setOnClickListener { listener.trashClicked() }
    }

    private fun bindChevron(chevron: ImageView, path: String, name: String, isExpanded: Boolean) {
        chevron.apply {
            applyColorFilter(context.getProperTextColor())
            rotation = if (isExpanded) EXPANDED_ROTATION else 0f
            contentDescription = context.getString(
                if (isExpanded) R.string.collapse_folder else R.string.expand_folder, name
            )
            setOnClickListener { listener.folderToggled(path) }
        }
    }

    private fun bindUsage(binding: ItemSidePanelEntryBinding, location: StorageLocation) {
        binding.sidePanelEntryUsage.apply {
            val color = if (location.usedPercentage >= ALMOST_FULL_PERCENTAGE) {
                ContextCompat.getColor(context, R.color.storage_almost_full)
            } else {
                context.getProperPrimaryColor()
            }

            beVisibleIf(location.hasKnownSize)
            setIndicatorColor(color)
            trackColor = color.adjustAlpha(LOWER_ALPHA)
            setProgressCompat(location.usedPercentage, false)
        }
    }

    private fun bindEntry(
        binding: ItemSidePanelEntryBinding,
        title: String,
        subtitle: String,
        icon: Int,
        isSelected: Boolean,
        alpha: Float = 1f,
    ) {
        val context = binding.root.context
        val textColor = context.getProperTextColor()
        val textSize = context.getTextSize()
        binding.apply {
            // rows are recycled, only some kinds of them change these again
            sidePanelEntryUsage.beGone()
            sidePanelEntryChevron.beGone()

            // not for the row itself, the animations of the list change that
            sidePanelEntryIcon.alpha = alpha
            sidePanelEntryTitle.alpha = alpha
            sidePanelEntrySubtitle.alpha = alpha * SUBTITLE_ALPHA

            sidePanelEntryIcon.setImageResource(icon)
            sidePanelEntryIcon.applyColorFilter(textColor)

            sidePanelEntryTitle.text = title
            sidePanelEntryTitle.setTextColor(textColor)
            sidePanelEntryTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize)

            sidePanelEntrySubtitle.text = subtitle
            sidePanelEntrySubtitle.setTextColor(textColor)
            sidePanelEntrySubtitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize * SMALLER_TEXT_FACTOR)
            sidePanelEntrySubtitle.beVisibleIf(subtitle.isNotEmpty())

            highlight(root, isSelected)
        }
    }

    private fun highlight(view: View, isSelected: Boolean) {
        val background = view.background.mutate() as LayerDrawable
        val shape = background.findDrawableByLayerId(R.id.side_panel_entry_shape) as GradientDrawable
        val color = if (isSelected) view.context.getProperPrimaryColor().adjustAlpha(LOWER_ALPHA) else Color.TRANSPARENT
        shape.setColor(color)
        view.isSelected = isSelected
    }

    private class ItemCallback : DiffUtil.ItemCallback<SidePanelItem>() {
        override fun areItemsTheSame(oldItem: SidePanelItem, newItem: SidePanelItem) = oldItem.key == newItem.key

        override fun areContentsTheSame(oldItem: SidePanelItem, newItem: SidePanelItem) = oldItem == newItem
    }
}
