package com.raulshma.grack.feature.files

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Destructive file management only acts on the exact canonical path the user saw. */
class RemoteManagePolicyTest {

    @Test
    fun onlyCanonicalAbsolutePathsAreAccepted() {
        assertEquals("/ok/file.txt", RemoteManagePolicy.canonicalPath("/ok/file.txt"))
        assertEquals("/dir", RemoteManagePolicy.canonicalPath("/dir/"))
        assertNull(RemoteManagePolicy.canonicalPath("/"))
        assertNull(RemoteManagePolicy.canonicalPath(""))
        assertNull(RemoteManagePolicy.canonicalPath("relative"))
        assertNull(RemoteManagePolicy.canonicalPath("/a/../b"))
        assertNull(RemoteManagePolicy.canonicalPath("/a//b"))
        assertNull(RemoteManagePolicy.canonicalPath("/a/./b"))
        assertNull(RemoteManagePolicy.canonicalPath("/a\nb"))
    }

    @Test
    fun batchesKeepOrderDedupeAndReportRejections() {
        val (accepted, rejected) = RemoteManagePolicy.canonicalPaths(
            listOf("/a", "/a", "/b/", "/", "relative", "/a/../c"),
        )
        assertEquals(listOf("/a", "/b"), accepted)
        assertEquals(listOf("/", "relative", "/a/../c"), rejected)
    }
}
