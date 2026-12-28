package com.uniqidindustries.samplesync

/** Remembers per sample, by the hash of its content, what was chosen and whether it was sent. */
class Ledger(private val store: Store) {
    /** Lasting storage: SharedPreferences in the app, a map in the tests. */
    interface Store {
        fun get(key: String): String?
        /** @param value null removes the key */
        fun put(key: String, value: String?)
    }

    enum class State { NEW, SENT, SKIPPED }

    fun state(hash: String): State {
        val v = store.get(hash)
        return when {
            v == null -> State.NEW
            v.startsWith(SENT) -> State.SENT
            v.startsWith(SKIPPED) -> State.SKIPPED
            else -> State.NEW
        }
    }

    /** The user's choice or where it was sent; otherwise the guess. */
    fun category(hash: String, guess: Category?): Category? = store.get(hash)?.let { Category.parse(it.substringAfter(':')) } ?: guess

    fun choose(hash: String, c: Category) = store.put(hash, (if (renewed(hash)) AGAIN else "") + c.folder())

    /** Keeps the category, for when it comes back. */
    fun skip(hash: String) = store.put(hash, SKIPPED + (category(hash, null)?.let { ":" + it.folder() } ?: ""))

    fun sent(hash: String, c: Category) = store.put(hash, SENT + c.folder())

    /** The user put this file on the card in this folder, so its name raises no more doubts there. */
    fun settle(c: Category, name: String, size: Long) = store.put(settled(c, name, size), "yes")
    fun isSettled(c: Category, name: String, size: Long): Boolean = store.get(settled(c, name, size)) != null
    private fun settled(c: Category, name: String, size: Long) = "settled:$size:${c.folder()}/$name"

    /** Worth looking for on the card: new, or sent according to version 0.2, which didn't store the folder it found. */
    fun unplaced(hash: String): Boolean = store.get(hash) == SENT || state(hash) == State.NEW && !renewed(hash)

    /** Back to the list of new samples, with the folder it had. */
    fun renew(hash: String) = store.put(hash, AGAIN + (category(hash, null)?.folder() ?: ""))

    /** The user asked to send it again, so finding it on the card doesn't make it "sent". */
    fun renewed(hash: String): Boolean = store.get(hash)?.startsWith(AGAIN) == true

    private companion object {
        const val SENT = "sent:"
        const val SKIPPED = "skipped"
        const val AGAIN = "again:"
    }
}
