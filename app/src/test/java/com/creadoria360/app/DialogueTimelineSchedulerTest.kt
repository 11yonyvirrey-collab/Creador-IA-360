package com.creadoria360.app

import org.junit.Assert.assertEquals
import org.junit.Test

class DialogueTimelineSchedulerTest {
    @Test
    fun startsThreeShortScenesAtTheirVisualSceneBoundaries() {
        val totalFrames = 15L * 30L
        assertEquals(0L, DialogueTimelineScheduler.nextStartFrame(null, 1, 3, totalFrames, 6L))
        assertEquals(150L, DialogueTimelineScheduler.nextStartFrame(60L, 2, 3, totalFrames, 6L))
        assertEquals(300L, DialogueTimelineScheduler.nextStartFrame(210L, 3, 3, totalFrames, 6L))
    }

    @Test
    fun longDialoguePushesNextSceneInsteadOfOverlapping() {
        val totalFrames = 15L * 30L
        // Scene 1 is allocated 5 seconds, but its dialogue lasts 7 seconds.
        assertEquals(216L, DialogueTimelineScheduler.nextStartFrame(210L, 2, 3, totalFrames, 6L))
    }

    @Test
    fun accumulatedDialogueDelayIsPreservedAcrossLaterScenes() {
        val totalFrames = 15L * 30L
        // Scene 2 starts at 8.2s and ends at 12.2s; scene 3's 10s target has passed.
        assertEquals(372L, DialogueTimelineScheduler.nextStartFrame(366L, 3, 3, totalFrames, 6L))
    }

    @Test
    fun clipsAreTrimmedAtTheExactVideoDuration() {
        val totalFrames = 15L * 30L
        assertEquals(15L, DialogueTimelineScheduler.framesWithinDuration(435L, 60L, totalFrames))
        assertEquals(0L, DialogueTimelineScheduler.framesWithinDuration(450L, 60L, totalFrames))
        assertEquals(30L, DialogueTimelineScheduler.framesWithinDuration(420L, 60L, totalFrames))
    }
}
