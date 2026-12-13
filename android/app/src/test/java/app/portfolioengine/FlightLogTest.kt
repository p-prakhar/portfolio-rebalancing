package app.portfolioengine

import app.portfolioengine.model.FlightLog
import app.portfolioengine.model.Quest
import app.portfolioengine.model.Sector
import org.junit.Assert.*
import org.junit.Test

class FlightLogTest {
    @Test fun repeatPlaysAndUnknownKeysCannotBoostRank() {
        val flight = FlightLog.read(setOf("ARMOUR", "RETIRED"))
        assertEquals(25, flight.xp)
        assertEquals(flight, flight.solve(Quest.ARMOUR))
        assertEquals(1, flight.level)
        assertFalse(flight.earned(Sector.SUIT))
    }

    @Test fun everySectorAwardsOneBadgeAndEveryFourStarsUnlockARank() {
        var flight = FlightLog()
        for (sector in Sector.entries) {
            val start = flight.level
            val path = Quest.entries.filter { it.sector == sector }
            assertEquals(4, path.size)
            for (q in path) {
                assertEquals(q, flight.next(sector))
                assertFalse(flight.earned(sector))
                if (q.dial == null) assertTrue(q.alternative.isNotEmpty() && q.alternative != q.answer)
                else if (q == Quest.CASH) assertTrue(q.dial!! in 0..12)
                else assertTrue(q.dial!! in 0..100 && q.dial!! % 5 == 0)
                flight = flight.solve(q)
            }
            assertNull(flight.next(sector))
            assertTrue(flight.earned(sector))
            assertEquals(start + 1, flight.level)
        }
        assertEquals("Starfarer", flight.rank)
        assertEquals(600, flight.xp)
        assertNull(flight.next())
        assertEquals(flight, FlightLog.read(flight.stars.map { it.name }.toSet()))
    }
}
