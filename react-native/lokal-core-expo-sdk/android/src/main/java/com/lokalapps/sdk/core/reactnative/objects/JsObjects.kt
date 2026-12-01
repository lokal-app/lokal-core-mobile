package com.lokalapps.sdk.core.reactnative.objects

import java.util.IdentityHashMap
import java.util.UUID

/**
 * Native objects JS holds by ID, such as an SDK's calls. Each object gets one ID, by identity, so JS keeps one object
 * per native one ([JsObjectCache] in TS), and native finds the object again by its ID. The SDK decides when to
 * [release] one, and tells JS to drop it. Any thread.
 */
class JsObjects<T : Any> {
    private val lock = Any()
    private val byId = HashMap<String, T>()
    private val ids = IdentityHashMap<T, String>()

    /** [value]'s ID. The first time, a new one, and [onNew] runs with it (outside the lock), for example to start sending its changes. */
    fun id(value: T, onNew: (id: String) -> Unit = {}): String {
        val id = synchronized(lock) {
            ids[value]?.let { return it }
            UUID.randomUUID().toString().also { id ->
                byId[id] = value
                ids[value] = id
            }
        }
        onNew(id)
        return id
    }

    /** Null once released, or for an ID this never gave. */
    fun get(id: String): T? = synchronized(lock) { byId[id] }

    /** Forgets [id]'s object, so [get] gives null and the object gets a new ID if it comes back. False when it wasn't known. */
    fun release(id: String): Boolean = synchronized(lock) { byId.remove(id)?.let(ids::remove) != null }
}
