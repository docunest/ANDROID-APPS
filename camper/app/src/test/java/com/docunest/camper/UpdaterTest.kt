package com.docunest.camper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdaterTest {
    @Test fun newestBuildIsTheHighestNumberNotTheLastName() {
        // GitHub sorts refs by name: v9 comes after v18
        val refs = """[{"ref":"refs/tags/camper-v1"},{"ref":"refs/tags/camper-v18"},{"ref":"refs/tags/camper-v2"},
            {"ref":"refs/tags/camper-v9"},{"ref":"refs/tags/camper-v99-test"}]"""
        assertEquals(18, Updater.newestBuild(refs))
    }

    @Test fun noCamperTags() = assertNull(Updater.newestBuild("[]"))
}
