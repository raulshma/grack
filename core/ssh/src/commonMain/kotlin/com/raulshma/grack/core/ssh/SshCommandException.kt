package com.raulshma.grack.core.ssh

class SshCommandException(val result: SshExecResult) : Exception(
    buildString {
        append("SSH command exited ${result.exitCode}")
        result.stderr.trim().takeIf { it.isNotEmpty() }?.let { append(": $it") }
        if (result.stderr.isBlank() && result.stdout.isNotBlank()) {
            append(": ${result.stdout.trim().lineSequence().firstOrNull().orEmpty()}")
        }
    },
)

class UnsupportedSshOperationException(message: String) : UnsupportedOperationException(message)
