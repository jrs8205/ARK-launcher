package org.arkikeskus.launcher.feature.home

import org.arkikeskus.launcher.model.AppItem

internal fun List<AppItem>.folderRows() = map { FolderChild.App(it.key.hashCode().toLong(), it) }
