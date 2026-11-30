package com.raulshma.grack.feature.files

/** A destination considered by upload/node-copy preflight. */
data class TransferTarget(
    val targetPath: String,
    val sourcePath: String? = null,
    /** A trailing slash names a directory, not a file; never present an empty filename. */
    val localName: String = targetPath.substringAfterLast('/').ifBlank { "file" },
    val sizeBytes: Long = -1L,
)

/** How one destination is handled before any transport is dispatched. */
enum class TransferDisposition { NEW, COLLISION, SKIP }

data class TransferTargetDecision(
    val target: TransferTarget,
    val disposition: TransferDisposition,
) {
    val willTransfer: Boolean get() = disposition != TransferDisposition.SKIP
}

/**
 * Plans a batch without mutating it. Existing destinations (and duplicate names within the
 * batch) are skipped unless their exact destination path is explicitly consented. New targets
 * never need overwrite consent. A partial consent is safe: unnamed collisions remain SKIP.
 */
fun planTransferTargets(
    targets: List<TransferTarget>,
    existingTargetPaths: Set<String>,
    consentedCollisionPaths: Set<String> = emptySet(),
): List<TransferTargetDecision> {
    val occupied = existingTargetPaths.toMutableSet()
    return targets.map { target ->
        val disposition = when {
            target.targetPath !in occupied -> TransferDisposition.NEW
            target.targetPath in consentedCollisionPaths -> TransferDisposition.COLLISION
            else -> TransferDisposition.SKIP
        }
        occupied += target.targetPath
        TransferTargetDecision(target, disposition)
    }
}

/** True only when consent names every collision and no destination outside the collision set. */
fun collisionConsentIsValid(
    targets: List<TransferTarget>,
    existingTargetPaths: Set<String>,
    consentedCollisionPaths: Set<String>,
): Boolean {
    val collisions = planTransferTargets(targets, existingTargetPaths)
        .filter { it.disposition == TransferDisposition.SKIP }
        .map { it.target.targetPath }.toSet()
    return consentedCollisionPaths == collisions
}

/**
 * A picked file's display name is used verbatim as a remote path segment. A blank or unsafe
 * name would otherwise produce `/dir/` (a directory) or a nested/malformed destination that
 * preflight checks against the wrong parent.
 */
fun safeTransferFileName(raw: String?, fallback: String = "file"): String =
    raw?.trim()?.takeIf {
        it.isNotBlank() && it != "." && it != ".." &&
            it.none { c -> c == '/' || c == '\\' || c.isISOControl() }
    } ?: fallback

/**
 * Preflight totals for the transfer confirmation. Skipped collisions are always named: a
 * batch that silently drops files is worse than one that asks for overwrite consent.
 */
fun transferBatchSummary(decisions: List<TransferTargetDecision>): String {
    if (decisions.isEmpty()) return "Nothing to transfer"
    val new = decisions.count { it.disposition == TransferDisposition.NEW }
    val collisions = decisions.count { it.disposition == TransferDisposition.COLLISION }
    val skipped = decisions.count { it.disposition == TransferDisposition.SKIP }
    return buildList {
        if (new > 0) add("$new new")
        if (collisions > 0) add("$collisions overwrite${if (collisions == 1) "" else "s"}")
        if (skipped > 0) add("$skipped skipped")
    }.joinToString(" · ")
}

/** A partial batch names the successful mutations as well as the one that stopped it. */
internal fun batchFailureMessage(
    verb: String,
    completed: Int,
    itemName: String,
    reason: String,
    detail: String? = null,
): String {
    val suffix = detail?.takeIf(String::isNotBlank)?.let { " — $it" }.orEmpty()
    return if (completed == 0) {
        "$verb $reason: $itemName$suffix"
    } else {
        "$verb completed for $completed ${if (completed == 1) "item" else "items"} " +
            "before it $reason: $itemName$suffix"
    }
}

/** Keep session transfer history and visible transfer rows bounded. */
const val MAX_RETAINED_TRANSFER_RECEIPTS = 100
const val MAX_ACTIVE_TRANSFER_ROWS = 50
