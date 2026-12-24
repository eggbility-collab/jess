package com.eggbility.jess

/** Keeps the chat bubbles in memory so they survive screen rotation. */
object ChatStore {
    data class Item(val text: String, val user: Boolean)

    private const val MAX_ITEMS = 200
    private val items = ArrayList<Item>()

    fun snapshot(): List<Item> = synchronized(this) { items.toList() }

    fun add(text: String, user: Boolean) {
        if (text.isBlank()) return
        synchronized(this) {
            if (items.size >= MAX_ITEMS) items.removeAt(0)
            items.add(Item(text, user))
        }
    }
}
