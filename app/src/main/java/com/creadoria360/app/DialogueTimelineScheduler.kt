package com.creadoria360.app

/**
 * Pure frame-based timing rules shared by dialogue scheduling and unit tests.
 * Scene starts are targets: an earlier long clip may push a later scene forward.
 */
internal object DialogueTimelineScheduler {
    fun nextStartFrame(
        previousEndFrame: Long?,
        sceneIndex: Int,
        sceneCount: Int,
        totalFrames: Long,
        silenceFrames: Long
    ): Long {
        require(sceneCount > 0 && sceneIndex in 1..sceneCount)
        require(totalFrames > 0L && silenceFrames >= 0L)
        val sceneStartFrame = totalFrames * (sceneIndex - 1L) / sceneCount
        if (previousEndFrame == null) return sceneStartFrame
        require(previousEndFrame >= 0L)
        return if (sceneStartFrame > previousEndFrame) {
            sceneStartFrame
        } else {
            Math.addExact(previousEndFrame, silenceFrames)
        }
    }

    /** Number of frames from a clip that fit before the exact video end. */
    fun framesWithinDuration(startFrame: Long, clipFrames: Long, totalFrames: Long): Long {
        require(startFrame >= 0L && clipFrames >= 0L && totalFrames >= 0L)
        if (startFrame >= totalFrames) return 0L
        return minOf(clipFrames, totalFrames - startFrame)
    }
}
