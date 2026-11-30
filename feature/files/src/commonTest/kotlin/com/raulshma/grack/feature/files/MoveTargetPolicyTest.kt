package com.raulshma.grack.feature.files

import kotlin.test.Test
import kotlin.test.assertEquals

/** A move must be refused before the gate when two sources would land on one destination. */
class MoveTargetPolicyTest {

    @Test
    fun sameBasenameFromTwoDirectoriesIsReportedAsACollision() {
        val unique = planMoveTargets(listOf("/srv/a/app.log", "/srv/b/other.log"), "/backup")
        assertEquals(emptySet(), unique.duplicateNames)
        assertEquals(
            listOf("/backup/app.log", "/backup/other.log"),
            unique.targets.map { it.second },
        )

        val collision = planMoveTargets(listOf("/srv/a/app.log", "/srv/b/app.log"), "/backup")
        assertEquals(setOf("/backup/app.log"), collision.duplicateNames)
        assertEquals(2, collision.targets.size)
    }

    @Test
    fun canonicalStagingRefusesNonCanonicalPathsInsteadOfRewritingThem() {
        val (accepted, rejected) = RemoteManagePolicy.canonicalPaths(
            listOf("/srv/a/../b/file", "/srv//file", "relative", "/", "/srv/good/file"),
        )
        assertEquals(listOf("/srv/good/file"), accepted)
        assertEquals(4, rejected.size)
    }
}
