package org.arkikeskus.launcher.feature.appdrawer

import org.arkikeskus.launcher.data.local.HomeItemEntity

/** App keys on home, including apps in folders and the dock tiles actually drawn. */
internal fun homeSurfaceKeys(
    items: List<HomeItemEntity>,
    drawnIds: Set<Long>,
): Set<String> {
    val children = items
        .filter { it.containerId != HomeItemEntity.HOME && it.containerId != HomeItemEntity.DOCK }
        .groupBy { it.containerId }
    val keys = HashSet<String>()
    fun folderApps(folderId: Long) = children[folderId].orEmpty().filter { it.isApp }.forEach { keys += it.key }
    for (row in items) {
        if (row.containerId != HomeItemEntity.HOME) continue
        if (row.isApp) keys += row.key else if (row.isFolder) folderApps(row.id)
    }
    for (row in items) {
        if (row.containerId != HomeItemEntity.DOCK || row.id !in drawnIds) continue
        if (row.isFolder) folderApps(row.id) else if (row.isApp) keys += row.key
    }
    return keys
}
