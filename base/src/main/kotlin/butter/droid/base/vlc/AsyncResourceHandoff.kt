// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.vlc

import java.util.concurrent.Executor

/**
 * Prepares a resource off the caller thread and transfers it to at most one consumer.
 * Cancellation before delivery disposes the resource, including when creation finishes later.
 */
internal class AsyncResourceHandoff<K, R : Any>(
    private val worker: Executor,
    private val delivery: Executor,
    private val dispose: (R) -> Unit,
) {
    class Ticket<K, R : Any> internal constructor(internal val key: K?) {
        internal var resource: R? = null
        internal var complete = false
        internal var cancelled = false
        internal var handedOff = false
        internal var scheduled = false
        internal var callback: ((R?) -> Unit)? = null
    }

    private val lock = Any()
    private var staged: Ticket<K, R>? = null

    fun prepare(key: K, create: () -> R): Ticket<K, R> = synchronized(lock) {
        staged?.let(::cancelLocked)
        Ticket<K, R>(key).also {
            staged = it
            startLocked(it, create)
        }
    }

    /** Makes this ticket available to the matching player until it is claimed or expires. */
    fun handoff(ticket: Ticket<K, R>): Boolean = synchronized(lock) {
        if (staged !== ticket || ticket.cancelled) false
        else { ticket.handedOff = true; true }
    }

    /** Expiration never cancels a ticket already claimed by a player. */
    fun expireIfUnclaimed(ticket: Ticket<K, R>) = synchronized(lock) {
        if (staged === ticket) cancelLocked(ticket)
    }

    fun claim(key: K?, create: () -> R, callback: (R?) -> Unit): Ticket<K, R> = synchronized(lock) {
        val candidate = staged?.takeIf { it.handedOff && it.key == key }
        val ticket = if (candidate != null && !(candidate.complete && candidate.resource == null)) {
            staged = null
            candidate
        } else {
            if (candidate != null) cancelLocked(candidate)
            Ticket<K, R>(key)
        }
        ticket.callback = callback
        if (!ticket.complete && ticket !== candidate) startLocked(ticket, create)
        else if (ticket.complete) scheduleLocked(ticket)
        ticket
    }

    fun cancel(ticket: Ticket<K, R>) = synchronized(lock) { cancelLocked(ticket) }

    private fun cancelLocked(ticket: Ticket<K, R>) {
        if (staged === ticket) staged = null
        if (ticket.cancelled) return
        ticket.cancelled = true
        ticket.callback = null
        ticket.resource?.let(::disposeLater)
        ticket.resource = null
    }

    private fun disposeLater(resource: R) {
        worker.execute { dispose(resource) }
    }

    private fun startLocked(ticket: Ticket<K, R>, create: () -> R) {
        worker.execute {
            if (synchronized(lock) { ticket.cancelled }) return@execute
            val result = try { create() } catch (_: Exception) { null } catch (_: LinkageError) { null }
            synchronized(lock) {
                if (ticket.cancelled) {
                    result?.let(::disposeLater)
                } else {
                    ticket.resource = result
                    ticket.complete = true
                    if (ticket.callback != null) scheduleLocked(ticket)
                }
            }
        }
    }

    private fun scheduleLocked(ticket: Ticket<K, R>) {
        if (ticket.scheduled) return
        ticket.scheduled = true
        delivery.execute {
            val deliveryValue = synchronized(lock) {
                if (ticket.cancelled) null
                else {
                    val callback = ticket.callback
                    val resource = ticket.resource
                    ticket.callback = null
                    ticket.resource = null
                    ticket.cancelled = true
                    callback?.let { it to resource }
                }
            }
            deliveryValue?.let { (callback, resource) -> callback(resource) }
        }
    }
}
