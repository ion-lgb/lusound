package app.lusound.library

/**
 * Pure list-of-pairs playlist reordering helper that returns contiguous 0..n-1 positions while
 * preserving deliberate duplicate entries.
 */
fun movedEntryPositions(entries: List<Pair<String, Int>>, from: Int, to: Int): List<Pair<String, Int>> {
    require(from in entries.indices) { "要移动的歌曲不在歌单中：$from" }
    require(to in entries.indices) { "移动目标位置越界：$to" }
    val reordered = entries.toMutableList()
    reordered.add(to, reordered.removeAt(from))
    return reordered.mapIndexed { index, (id, _) -> id to index }
}
