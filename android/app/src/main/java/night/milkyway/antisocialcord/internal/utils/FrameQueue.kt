package night.milkyway.antisocialcord.internal.utils

/**
 * Bounded FIFO queue for serialized frames. A frame is only removed once [drain] has sent it successfully.
 */
internal class FrameQueue(private val capacity: Int) {
    internal data class Entry(val frame: String, val onDropped: (() -> Unit)? = null)

    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val frames = ArrayDeque<Entry>()

    /**
     * Adds a frame to the queue, dropping the oldest one if the queue is full.
     * @return the dropped entry, or null when nothing had to be dropped
     */
    @Synchronized
    fun add(entry: Entry): Entry? {
        val dropped = if (frames.size >= capacity) frames.removeFirst() else null
        frames.addLast(entry)
        return dropped
    }

    /**
     * Sends queued frames in order until the queue is empty or [send] returns false.
     */
    @Synchronized
    fun drain(send: (String) -> Boolean) {
        while (true) {
            val entry = frames.firstOrNull() ?: return
            if (!send(entry.frame)) return
            frames.removeFirst()
        }
    }

    /**
     * Removes every queued frame.
     * @return the removed entries, so their failure callbacks can be invoked
     */
    @Synchronized
    fun clear(): List<Entry> {
        val entries = frames.toList()
        frames.clear()
        return entries
    }
}
