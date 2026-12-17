package dev.droidoller

import org.junit.Assert.assertEquals
import org.junit.Test

class CommunitySubmissionTest {
    @Test fun newFileLinkTargetsUpstreamWithOnlyTheFilename() {
        assertEquals(
            "https://github.com/github-activity/Droidoller/new/main/community-profiles?filename=Standard-gamepad.json",
            communityEditorUrl("Standard gamepad", existing = false),
        )
    }

    @Test fun existingFileLinkOpensTheUpstreamEditor() {
        assertEquals(
            "https://github.com/github-activity/Droidoller/edit/main/community-profiles/Fast-Fusion.json",
            communityEditorUrl("Fast Fusion", existing = true),
        )
        assertEquals(
            "https://github.com/github-activity/Droidoller/edit/main/community-profiles/Fast-Fusion-branch-other.json",
            communityEditorUrl("Fast Fusion?branch=other", existing = true),
        )
    }

    @Test fun profileNamesCannotChangeTheDestinationOrAddQueryParameters() {
        assertEquals("Mario-Kart-test-value-bad.json", profileFilename("../Mario Kart/test?value=bad"))
        assertEquals("droidoller-profile.json", profileFilename("🎮"))
    }
}
