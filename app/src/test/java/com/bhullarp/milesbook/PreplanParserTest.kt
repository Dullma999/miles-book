package com.bhullarp.milesbook

import org.junit.Assert.assertEquals
import org.junit.Test

class PreplanParserTest {
    // Text transcribed from Prem's sample photos 15241 / 15240 / 15242
    private val page1a = """
        06/10/21 09:47 AM
        ********** PRE PLANNED LOAD **********
        MANIFEST #: 3582345
        LOAD AT: THE NALCO COMPANY
        BURLINGTON
        ON
        DEL TO: IRVING PULP & PAPER
        ST JOHN
        NB
        PICK UP DATE: 06/10 TO 06/10 (MM/DD)
        PICK UP TIME: 09:00 TO 09:00 (HH:MM)
    """.trimIndent()
    private val page1b = """
        06/03/21 05:34 PM
        ********** PRE PLANNED LOAD **********
        MANIFEST #: 3574035
        LOAD AT: EXEL LOGISTICS - GENERAL
        BRAMPTON
        ON
        DEL TO: NATIONAL GROCERS ATLANTIC
        MONCTON
        NB
        PICK UP DATE: 06/03 TO 06/03 (MM/DD)
        PICK UP TIME: 18:30 TO 18:30 (HH:MM)
    """.trimIndent()
    private val page2 = """
        DELIVERY TIME: 00:01 TO 23:59 (HH:MM)
        EXTRA STOPS: P/U 00 DROPS 00
        COMMODITY: FRENCH FRY CUSTOMER
        LOADED MILES: 0090
        SPECIAL INSTRUCTIONS: 954287 LOADED IN
        NEW ANNAN BRING TO VERSA
        MONC
    """.trimIndent()

    @Test fun page1_nalco() {
        val t = PreplanParser.parse(page1a)
        assertEquals("3582345", t.manifest)
        assertEquals("Burlington", t.loadAtCity); assertEquals("ON", t.loadAtProv)
        assertEquals("St John", t.delToCity); assertEquals("NB", t.delToProv)
        assertEquals("06/10 TO 06/10", t.pickupDate)
        assertEquals("09:00 TO 09:00", t.pickupTime)
    }
    @Test fun page1_brampton_moncton() {
        val t = PreplanParser.parse(page1b)
        assertEquals("3574035", t.manifest)
        assertEquals("Brampton", t.loadAtCity); assertEquals("Moncton", t.delToCity)
    }
    @Test fun page2_miles_trailer() {
        val t = PreplanParser.parse(page2)
        assertEquals("90", t.loadedMiles)
        assertEquals("954287", t.trailerNumber)
        assertEquals("French Fry", t.commodity)
        assertEquals("P/U 00 DROPS 00", t.extraStops)
        assertEquals("00:01 TO 23:59", t.deliveryTime)
    }
    @Test fun merge_pages() {
        val t = PreplanParser.parse(page1b); t.mergeFrom(PreplanParser.parse(page2))
        assertEquals("3574035", t.manifest); assertEquals("90", t.loadedMiles)
        assertEquals("954287", t.trailerNumber); assertEquals(90, t.totalMiles())
    }
    @Test fun bobtail_empty() {
        val t = PreplanParser.parse("BOBTAIL MILES: 0012\nEMPTY MILES: 0340\nTRAILER #: 123456")
        assertEquals("12", t.bobtailMiles); assertEquals("340", t.emptyMiles)
        assertEquals("123456", t.trailerNumber); assertEquals(352, t.totalMiles())
    }
}
