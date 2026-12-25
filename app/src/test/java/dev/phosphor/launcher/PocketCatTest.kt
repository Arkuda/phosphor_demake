package dev.phosphor.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PocketCatTest {
    private val hour = 3_600_000L

    @Test fun anUnattendedNapEndsEvenIfTheLauncherWasClosed() {
        val nap = CatState(0, energy = 80.0).care(CatCare.SLEEP)
        val restored = CatState.decode(nap.encode()).advance(5 * hour)
        assertFalse(restored.asleep)
        assertEquals(85.0, restored.energy, .001)
        assertEquals(nap.advance(hour).advance(2 * hour).advance(5 * hour), restored)
    }

    @Test fun strokingASleepingCatDoesNotRestartItsNap() {
        val nap = CatState(0, joy = 10.0, energy = 5.0).care(CatCare.SLEEP)
        val purring = nap.advance(hour).care(CatCare.PET)
        assertTrue(purring.asleep)
        assertTrue(purring.joy > nap.joy)
        assertFalse(purring.advance(2 * hour).asleep)
        val awake = purring.care(CatCare.WAKE).advance(2 * hour)
        assertEquals(50.0, awake.energy, .001)
    }

    @Test fun clockRollbackDoesNotAwardEnergyOrExtendTheRemainingNap() {
        val napping = CatState(5 * hour, energy = 10.0).care(CatCare.SLEEP).advance(6 * hour)
        val rebased = napping.advance(hour)
        assertEquals(napping.energy, rebased.energy, .001)
        assertEquals(napping.food, rebased.food, .001)
        assertFalse(rebased.advance(2 * hour).asleep)
    }

    @Test fun careStillWorksAfterALongAbsenceAndDoesNotOverflowMeters() {
        val hungry = CatState(0).advance(24 * 30 * hour)
        val played = hungry.care(CatCare.PLAY)
        assertEquals(0.0, played.food, .001)
        assertEquals(0.0, played.energy, .001)
        assertTrue(played.joy > hungry.joy)
        val fed = played.care(CatCare.FEED).care(CatCare.FEED).care(CatCare.FEED)
        assertEquals(100.0, fed.food, .001)
    }
}
