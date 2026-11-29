package com.raulshma.grack.feature.actiongate

import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.Server

/** A consumed **Operation intent** with its confirmation copy, audit metadata and execution body. */
data class PendingActionConfirmation(
    val server: Server,
    val category: AuditCategory,
    val actionTitle: String,
    val command: String,
    val dialogTitle: String,
    val dialogDescription: String,
    val execute: suspend () -> Unit,
)
