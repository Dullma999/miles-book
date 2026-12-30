package com.bhullarp.milesbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCodecTest {
    private val trip = Trip(
        id = "abc-123", createdAt = 1767225600000L,
        manifest = "3582345", loadAtCompany = "THE NALCO COMPANY", loadAtCity = "Burlington", loadAtProv = "ON",
        delToCompany = "IRVING PULP & PAPER", delToCity = "St John", delToProv = "NB",
        pickupDate = "06/10", pickupTime = "09:00", deliveryDate = "", deliveryTime = "23:59",
        extraStops = "P/U 00 DROPS 00", commodity = "FRENCH FRY",
        loadedMiles = 90, emptyMiles = 12, bobtailMiles = 5,
        trailerNumber = "954287",
        specialInstructions = "954287 LOADED IN NEW ANNAN, BRING TO \"VERSA\" MONCTON",
        rawText = "PRE PLANNED LOAD\nMANIFEST #: 3582345"
    )

    @Test fun jsonRoundTrip() {
        val json = BackupCodec.toJson(listOf(trip), exportedAt = 1L)
        assertTrue(json.contains("\"format\": \"milesbook-backup\""))
        assertTrue(!json.contains("photo"))
        val restored = BackupCodec.parseBackup(json)
        assertEquals(listOf(trip), restored)
    }

    @Test fun csvRoundTripWithCommasQuotesNewlines() {
        val csv = BackupCodec.toCsv(listOf(trip))
        assertTrue(csv.startsWith("id,createdAt,manifest,trailerNumber"))
        val restored = BackupCodec.parseBackup(csv)
        assertEquals(listOf(trip), restored)
    }

    @Test fun emptyBackup() {
        assertEquals(emptyList<Trip>(), BackupCodec.parseBackup(BackupCodec.toJson(emptyList())))
        assertEquals(emptyList<Trip>(), BackupCodec.parseBackup(BackupCodec.toCsv(emptyList())))
    }
}
