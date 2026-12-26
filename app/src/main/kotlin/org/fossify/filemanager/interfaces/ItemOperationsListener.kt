package org.fossify.filemanager.interfaces

import org.fossify.commons.models.FileDirItem

interface ItemOperationsListener {
    fun refreshFragment()

    fun deleteFiles(files: ArrayList<FileDirItem>)

    /** They are gone from the visible list already, but must not come back when the search is closed. */
    fun filesRemoved(paths: Set<String>)

    fun selectedPaths(paths: ArrayList<String>)

    fun setupDateTimeFormat()

    fun setupFontSize()

    fun toggleFilenameVisibility()

    fun columnCountChanged()

    fun finishActMode()
}
