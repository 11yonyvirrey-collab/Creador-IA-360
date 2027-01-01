package com.creadoria360.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SupertonicVoiceSessionTest {
    @Test
    fun characterVoicesAlternateMaleAndFemaleWithoutPitchShifting() {
        assertEquals(
            listOf(5, 0, 6, 1, 7, 2, 8, 3, 9, 4, 5, 0),
            (0..11).map { SupertonicVoiceSession.characterVoiceId(it) }
        )
    }
}
