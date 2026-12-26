package org.fossify.filemanager.models

/** @param hasSubfolders true also if it would take too long to find out */
data class Subfolder(
    val path: String,
    val name: String,
    val hasSubfolders: Boolean,
)
