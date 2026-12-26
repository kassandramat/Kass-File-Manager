package org.fossify.filemanager.adapters

import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.Menu
import android.view.ViewGroup
import androidx.appcompat.content.res.AppCompatResources
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.load.resource.bitmap.RoundedCorners
import com.bumptech.glide.request.RequestOptions
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.adapters.MyRecyclerViewAdapter
import org.fossify.commons.extensions.formatSize
import org.fossify.commons.extensions.getColoredDrawableWithColor
import org.fossify.commons.extensions.getTextSize
import org.fossify.commons.extensions.setupViewBackground
import org.fossify.commons.helpers.getFilePlaceholderDrawables
import org.fossify.commons.views.MyRecyclerView
import org.fossify.filemanager.R
import org.fossify.filemanager.databinding.ItemTrashBinding
import org.fossify.filemanager.extensions.getOriginalFolder
import org.fossify.filemanager.helpers.TrashFolder
import org.fossify.filemanager.models.TrashItem
import java.util.concurrent.TimeUnit

/** @param itemClick called with the [TrashItem] */
class TrashAdapter(
    activity: BaseSimpleActivity,
    recyclerView: MyRecyclerView,
    private val restore: (items: List<TrashItem>) -> Unit,
    private val delete: (items: List<TrashItem>) -> Unit,
    itemClick: (Any) -> Unit,
) : MyRecyclerViewAdapter(activity, recyclerView, itemClick) {
    companion object {
        private const val SMALLER_TEXT_FACTOR = 0.8f
        private const val FOLDER_ALPHA = 180
        private const val CORNER_RADIUS = 10
    }

    var items = emptyList<TrashItem>()
        private set

    private lateinit var folderDrawable: Drawable
    private lateinit var fileDrawable: Drawable
    private lateinit var fileDrawables: HashMap<String, Drawable>

    init {
        setupDragListener(true)
        initDrawables()
    }

    override fun getActionMenuId() = R.menu.cab_trash

    override fun prepareActionMode(menu: Menu) {}

    override fun actionItemPressed(id: Int) {
        val selectedItems = selectedKeys.sorted().map { items[it] }
        if (selectedItems.isEmpty()) {
            return
        }

        when (id) {
            R.id.cab_restore -> restore(selectedItems)
            R.id.cab_delete -> delete(selectedItems)
            R.id.cab_select_all -> selectAll()
        }
    }

    override fun getSelectableItemCount() = items.size

    override fun getIsItemSelectable(position: Int) = true

    // the list does not change while something is selected, so the position is unique
    override fun getItemSelectionKey(position: Int) = position.takeIf { it in items.indices }

    override fun getItemKeyPosition(key: Int) = key

    override fun onActionModeCreated() {}

    override fun onActionModeDestroyed() {}

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        return createViewHolder(ItemTrashBinding.inflate(layoutInflater, parent, false).root)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        holder.bindView(item, allowSingleClick = true, allowLongClick = true) { itemView, _ ->
            setupView(ItemTrashBinding.bind(itemView), item, position in selectedKeys)
        }
        bindViewHolder(holder)
    }

    override fun onViewRecycled(holder: ViewHolder) {
        super.onViewRecycled(holder)
        if (!activity.isDestroyed && !activity.isFinishing) {
            Glide.with(activity).clear(ItemTrashBinding.bind(holder.itemView).trashItemIcon)
        }
    }

    fun showItems(newItems: List<TrashItem>) {
        if (newItems != items) {
            finishActMode()
            items = newItems
            notifyDataSetChanged()
        }
    }

    /** Has to be called when the colors or the text size could have changed. */
    fun updateLook(textColor: Int) {
        updatePrimaryColor()
        initDrawables()
        updateTextColor(textColor)
    }

    private fun initDrawables() {
        folderDrawable = resources.getColoredDrawableWithColor(R.drawable.ic_folder_vector, properPrimaryColor)
        folderDrawable.alpha = FOLDER_ALPHA
        fileDrawable = AppCompatResources.getDrawable(activity, R.drawable.ic_file_generic)!!
        fileDrawables = getFilePlaceholderDrawables(activity)
    }

    private fun setupView(binding: ItemTrashBinding, item: TrashItem, isSelected: Boolean) {
        if (activity.isDestroyed) {
            return
        }

        val textSize = activity.getTextSize()
        binding.apply {
            root.setupViewBackground(activity)
            root.isSelected = isSelected

            trashItemName.text = item.name
            trashItemName.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize)
            trashItemFolder.text = activity.getOriginalFolder(item)
            trashItemFolder.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize * SMALLER_TEXT_FACTOR)
            trashItemDetails.text = getDetails(item)
            trashItemDetails.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize * SMALLER_TEXT_FACTOR)
            arrayOf(trashItemName, trashItemFolder, trashItemDetails).forEach { it.setTextColor(textColor) }

            if (item.isFolder) {
                Glide.with(activity).clear(trashItemIcon)
                trashItemIcon.setImageDrawable(folderDrawable)
            } else {
                // nothing of deleted pictures should be left in a cache
                val options = RequestOptions()
                    .diskCacheStrategy(DiskCacheStrategy.NONE)
                    .error(fileDrawables[item.name.substringAfterLast('.').lowercase()] ?: fileDrawable)
                    .transform(CenterCrop(), RoundedCorners(CORNER_RADIUS))
                Glide.with(activity).load(item.file.path).apply(options).into(trashItemIcon)
            }
        }
    }

    private fun getDetails(item: TrashItem): String {
        val age = TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - item.deletedAt)
        val daysLeft = (TrashFolder.RETENTION_DAYS - age).coerceIn(1, TrashFolder.RETENTION_DAYS).toInt()
        val timeLeft = resources.getQuantityString(R.plurals.trash_days_left, daysLeft, daysLeft)
        return activity.getString(R.string.trash_item_details, item.size.formatSize(), timeLeft)
    }
}
