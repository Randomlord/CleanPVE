package dev.pocketpve.core.model

fun availableActions(guest: Guest): Set<PowerAction> {
    if (guest.template) return emptySet()
    if (guest.lock != null && guest.lock != "suspended") return emptySet()
    val resumable = guest.status == "paused" || guest.status == "suspended" || guest.lock == "suspended"
    if (resumable) return setOf(PowerAction.RESUME, PowerAction.STOP)
    return when (guest.status) {
        "running" -> setOf(PowerAction.SHUTDOWN, PowerAction.STOP, PowerAction.REBOOT, PowerAction.SUSPEND)
        "stopped" -> setOf(PowerAction.START)
        else -> emptySet()
    }
}

fun primaryAction(guest: Guest): PowerAction? {
    val actions = availableActions(guest)
    return when {
        PowerAction.START in actions -> PowerAction.START
        PowerAction.RESUME in actions -> PowerAction.RESUME
        PowerAction.SHUTDOWN in actions -> PowerAction.SHUTDOWN
        else -> null
    }
}

fun arrangeGuests(
    guests: List<Guest>,
    favorites: List<String>,
    query: String,
    filter: GuestFilter,
    sort: GuestSort,
): List<Guest> {
    val needle = query.trim().lowercase()
    val favoriteOrder = favorites.withIndex().associate { it.value to it.index }
    return guests
        .filter { guest -> matchesQuery(guest, needle) && matchesFilter(guest, filter, favoriteOrder) }
        .sortedWith { left, right -> compareGuests(left, right, favoriteOrder, sort) }
}

private fun matchesQuery(guest: Guest, needle: String): Boolean {
    if (needle.isEmpty()) return true
    val haystack = listOf(
        guest.name,
        guest.vmid.toString(),
        guest.node,
        guest.kind.label,
        guest.kind.api,
        guest.tags.joinToString(" "),
        guest.pool.orEmpty(),
    )
    return haystack.any { it.lowercase().contains(needle) }
}

private fun matchesFilter(
    guest: Guest,
    filter: GuestFilter,
    favoriteOrder: Map<String, Int>,
): Boolean = when (filter) {
    GuestFilter.ALL -> true
    GuestFilter.RUNNING -> guest.status == "running"
    GuestFilter.STOPPED -> guest.status == "stopped"
    GuestFilter.VMS -> guest.kind == GuestKind.QEMU
    GuestFilter.LXC -> guest.kind == GuestKind.LXC
    GuestFilter.FAVORITES -> guest.id in favoriteOrder
}

private fun compareGuests(
    left: Guest,
    right: Guest,
    favoriteOrder: Map<String, Int>,
    sort: GuestSort,
): Int {
    val leftFavorite = favoriteOrder[left.id]
    val rightFavorite = favoriteOrder[right.id]
    if (leftFavorite != null && rightFavorite != null && leftFavorite != rightFavorite) {
        return leftFavorite.compareTo(rightFavorite)
    }
    if (leftFavorite != null && rightFavorite == null) return -1
    if (leftFavorite == null && rightFavorite != null) return 1
    val bySort = when (sort) {
        GuestSort.NAME -> left.displayName.compareTo(right.displayName, ignoreCase = true)
        GuestSort.VMID -> left.vmid.compareTo(right.vmid)
        GuestSort.STATUS -> statusRank(left.status).compareTo(statusRank(right.status))
        GuestSort.CPU -> right.cpu.compareTo(left.cpu)
        GuestSort.MEMORY -> right.mem.compareTo(left.mem)
        GuestSort.NODE -> left.node.compareTo(right.node)
    }
    if (bySort != 0) return bySort
    return left.vmid.compareTo(right.vmid)
}

private fun statusRank(status: String): Int = when (status) {
    "running" -> 0
    "paused", "suspended" -> 1
    "stopped" -> 2
    else -> 3
}
