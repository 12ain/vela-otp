package dev.velaotp.app.sync

import dev.velaotp.app.model.TotpEntry

/** A phone entry and the watch copy that share an id but differ in content. */
data class Conflict(val phone: TotpEntry, val watch: TotpEntry)

/**
 * Result of comparing the phone list with a freshly pulled watch snapshot.
 * [entries] is the phone list with `synced` markers refreshed from reality.
 */
data class ReconcileResult(
    val entries: List<TotpEntry>,
    val watchOnly: List<TotpEntry>,
    val conflicts: List<Conflict>,
    /** Phone entries the user excluded from sync (watch=false) that still exist on the watch. */
    val localOnlyOnWatch: List<TotpEntry>
)

/**
 * Pure, unit-tested consistency pass run after every watch read (docs/protocol.md):
 *  - both sides identical (same id + fingerprint)      -> phone entry marked SYNCED
 *  - both sides, same id, different content           -> CONFLICT, phone entry untouched
 *  - watch has an id the phone does not               -> watchOnly (offered for migration)
 *  - phone pushed before, watch no longer has it       -> synced = STALE -> PENDING
 *  - phone LOCAL_ONLY but watch still has it           -> flagged, cleared by next full push
 */
object Reconcile {
    fun merge(phone: List<TotpEntry>, watch: List<TotpEntry>): ReconcileResult {
        val watchById = watch.associateBy { it.id }
        val phoneIds = phone.map { it.id }.toHashSet()
        val conflicts = ArrayList<Conflict>()
        val localOnlyOnWatch = ArrayList<TotpEntry>()

        val entries = phone.map { entry ->
            val w = watchById[entry.id]
            when {
                w == null -> {
                    val wasPushed = entry.watch && entry.synced.isNotEmpty() && entry.synced != TotpEntry.STALE
                    if (wasPushed) entry.copy(synced = TotpEntry.STALE) else entry
                }
                !entry.watch -> {
                    localOnlyOnWatch.add(entry)
                    entry
                }
                entry.fingerprint() == w.fingerprint() -> entry.copy(synced = w.fingerprint())
                else -> {
                    conflicts.add(Conflict(entry, w))
                    entry
                }
            }
        }
        val watchOnly = watch.filter { it.id !in phoneIds }
        return ReconcileResult(entries, watchOnly, conflicts, localOnlyOnWatch)
    }
}
