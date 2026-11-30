package com.raulshma.grack.core.ssh

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Resolved-command construction for the Files screen "New folder" transport operation
 * ([SshSessionClient.createRemoteDirectory]): the controller audits exactly this text and
 * the Android transport executes exactly this text, so both sides are pinned here.
 *
 * SYNTHETIC fixtures: `mkdir -p` semantics (existing directory is not an error, missing
 * parents are created, shell quoting keeps the path one argument) are taken from POSIX
 * documentation, not from an observed node — the executed-command claim is tracked in
 * docs/real-node-verification.md until a real node confirms it.
 */
class RemoteDirectoryCommandTest {

    @Test
    fun buildsQuotedMkdirPForAPlainPath() {
        assertEquals("mkdir -p '/srv/backups'", createRemoteDirectoryCommand("/srv/backups"))
    }

    @Test
    fun shellQuotesSpacesAndSingleQuotesSoThePathStaysOneArgument() {
        assertEquals("mkdir -p '/srv/my app'", createRemoteDirectoryCommand("/srv/my app"))
        assertEquals("mkdir -p '/srv/it'\"'\"'s'", createRemoteDirectoryCommand("/srv/it's"))
    }

    @Test
    fun keepsRootAndDeepPathsVerbatim() {
        assertEquals("mkdir -p '/'", createRemoteDirectoryCommand("/"))
        assertEquals("mkdir -p '/var/lib/docker/volumes'", createRemoteDirectoryCommand("/var/lib/docker/volumes"))
    }
}
