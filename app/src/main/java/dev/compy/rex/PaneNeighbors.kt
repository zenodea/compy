package dev.compy.rex

/** Every pane of a split tree with the part of the window it fills, in the tree's own order. */
fun paneRects(node: LayoutNode?, rect: FractionRect = FractionRect(0f, 0f, 1f, 1f)): List<Pair<String, FractionRect>> = when (node) {
    null -> emptyList()
    is LayoutNode.Leaf -> listOf(node.blockId to rect)
    is LayoutNode.Split -> if (node.horizontal) {
        val w = rect.w * node.ratio
        paneRects(node.before, FractionRect(rect.x, rect.y, w, rect.h)) +
            paneRects(node.after, FractionRect(rect.x + w, rect.y, rect.w - w, rect.h))
    } else {
        val h = rect.h * node.ratio
        paneRects(node.before, FractionRect(rect.x, rect.y, rect.w, h)) +
            paneRects(node.after, FractionRect(rect.x, rect.y + h, rect.w, rect.h - h))
    }
}

/**
 * The pane beside another in a window's layout: the nearest one on that side that shares part of
 * its edge, and of two equally near, the one sharing more of it. Null when the pane is at the
 * window's edge, or isn't one of the layout's panes, as a floating pane isn't.
 */
fun WindowView.neighbor(blockId: String, side: Side): String? {
    val panes = paneRects(tiledLayer?.layout)
    val from = panes.firstOrNull { it.first == blockId }?.second ?: return null
    var best: String? = null
    var bestGap = Float.MAX_VALUE
    var bestShared = 0f
    for ((id, r) in panes) {
        if (id == blockId) continue
        val gap = when (side) {
            Side.Left -> from.x - (r.x + r.w)
            Side.Right -> r.x - (from.x + from.w)
            Side.Up -> from.y - (r.y + r.h)
            Side.Down -> r.y - (from.y + from.h)
        }
        val shared = if (side.horizontal) {
            minOf(from.y + from.h, r.y + r.h) - maxOf(from.y, r.y)
        } else {
            minOf(from.x + from.w, r.x + r.w) - maxOf(from.x, r.x)
        }
        if (gap < -EDGE || shared <= EDGE) continue
        if (gap < bestGap - EDGE || (gap < bestGap + EDGE && shared > bestShared)) {
            best = id
            bestGap = gap
            bestShared = shared
        }
    }
    return best
}

/**
 * The pane of a window's layout at a point, given in fractions of the window's width and height.
 * Null where no pane of the layout is, as with only floating panes.
 */
fun WindowView.paneAt(fx: Float, fy: Float): String? =
    paneRects(tiledLayer?.layout).firstOrNull { (_, r) -> fx >= r.x && fx < r.x + r.w && fy >= r.y && fy < r.y + r.h }?.first

/** The pane under a point of a window: a floating pane where one lies there, the front one first, or else the layout's. */
fun WindowView.paneUnder(fx: Float, fy: Float): String? =
    floatingLayers.lastOrNull { !it.minimized && fx >= it.bounds.x && fx < it.bounds.x + it.bounds.w && fy >= it.bounds.y && fy < it.bounds.y + it.bounds.h }
        ?.blocks?.firstOrNull()?.id
        ?: paneAt(fx, fy)

/** The window before which a window goes to move one place along its session's tabs, or null for the end. */
fun SessionView.tabMoveTarget(windowId: String, forward: Boolean): TabMove? {
    val at = windows.indexOfFirst { it.id == windowId }
    if (at < 0) return null
    return if (forward) {
        if (at == windows.lastIndex) null else TabMove(windows.getOrNull(at + 2)?.id)
    } else {
        if (at == 0) null else TabMove(windows[at - 1].id)
    }
}

/** Where a tab moves to: just before [beforeWindowId], or to the end when that is null. */
data class TabMove(val beforeWindowId: String?)

/** Rounding in the fractions a layout is given in. */
private const val EDGE = 0.001f

/** A border to move: between the panes [beforeId] and [afterId], to [ratio] of the way across their split. */
data class BorderMove(val splitId: String, val horizontal: Boolean, val beforeId: String, val afterId: String, val ratio: Float)

private fun LayoutNode.leaves(): Int = when (this) {
    is LayoutNode.Leaf -> 1
    is LayoutNode.Split -> before.leaves() + after.leaves()
}

private fun LayoutNode.firstLeaf(): String = when (this) {
    is LayoutNode.Leaf -> blockId
    is LayoutNode.Split -> before.firstLeaf()
}

private fun LayoutNode.contains(blockId: String): Boolean = when (this) {
    is LayoutNode.Leaf -> this.blockId == blockId
    is LayoutNode.Split -> before.contains(blockId) || after.contains(blockId)
}

/** The innermost split around a pane that divides left from right, or top from bottom. Null when the pane has none that way. */
fun nearestSplit(node: LayoutNode?, blockId: String, horizontal: Boolean): LayoutNode.Split? {
    if (node !is LayoutNode.Split) return null
    val side = when {
        node.before.contains(blockId) -> node.before
        node.after.contains(blockId) -> node.after
        else -> return null
    }
    return nearestSplit(side, blockId, horizontal) ?: node.takeIf { it.horizontal == horizontal }
}

/**
 * The moves that give every pane of a layout the same share: each split divides in proportion
 * to how many panes are on either side of it. These are Renux's, outermost split first.
 */
fun balanceMoves(node: LayoutNode?): List<BorderMove> {
    if (node !is LayoutNode.Split) return emptyList()
    val before = node.before.leaves()
    val ratio = before.toFloat() / (before + node.after.leaves())
    return listOf(BorderMove(node.splitId, node.horizontal, node.before.firstLeaf(), node.after.firstLeaf(), ratio)) +
        balanceMoves(node.before) + balanceMoves(node.after)
}

/**
 * The move that resizes a pane towards [side] by [cells] of its terminal's cells, of which
 * [across] fit the pane along that direction. [from] is the split's ratio to start from when it
 * isn't the layout's own, as when a key is held and the last move hasn't come back yet. Null
 * when the pane has no border that way to move.
 */
fun resizeMove(layout: LayoutNode?, blockId: String, side: Side, cells: Int, across: Int, from: (LayoutNode.Split) -> Float? = { null }): BorderMove? {
    val split = nearestSplit(layout, blockId, side.horizontal) ?: return null
    val pane = paneRects(layout).firstOrNull { it.first == blockId }?.second ?: return null
    // One cell as a share of the split: the pane's cells are spread over its own share of it.
    val paneShare = if (side.horizontal) pane.w else pane.h
    val splitShare = if (side.horizontal) split.rect.w else split.rect.h
    if (across <= 0 || splitShare <= 0f) return null
    val delta = cells * (paneShare / across) / splitShare
    val grow = side == Side.Right || side == Side.Down
    val ratio = ((from(split) ?: split.ratio) + if (grow) delta else -delta).coerceIn(0.05f, 0.95f)
    return BorderMove(split.splitId, side.horizontal, split.before.firstLeaf(), split.after.firstLeaf(), ratio)
}
