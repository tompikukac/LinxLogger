package com.example.linxlogger

import com.example.linxlogger.notes.FoodItem
import com.example.linxlogger.notes.FoodParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** M22: foods and amounts read out of meal notes (first line only). */
class FoodParserTest {
    private fun items(s: String) = FoodParser.parse(s).items

    @Test fun amountsWithAndWithoutUnits() {
        assertEquals(listOf(FoodItem("bejgli", 2.0, "db")), items("2 bejgli"))
        assertEquals(listOf(FoodItem("bejgli", 3.0, "db")), items("3 db bejgli"))
        assertEquals(listOf(FoodItem("pizza", 2.0, "szelet")), items("2 szelet pizzát"))
        assertEquals(listOf(FoodItem("rizs", 150.0, "g")), items("150g rizs"))
        assertEquals(listOf(FoodItem("tej", 150.0, "ml")), items("1,5 dl tej"))
        assertEquals(listOf(FoodItem("kenyér", 500.0, "g")), items("fél kiló kenyér"))
        assertEquals(listOf(FoodItem("pizza", 0.5, "db")), items("Fél pizza"))
        assertEquals(listOf(FoodItem("kifli", 1.5, "db")), items("másfél kifli"))
        assertEquals(listOf(FoodItem("csoki", 0.5, "db")), items("1/2 csoki"))
        assertEquals(listOf(FoodItem("bejgli", 2.0, "db")), items("2x bejglit"))
        assertEquals(listOf(FoodItem("kakaó", 1.0, "bögre")), items("egy bögre kakaót"))
    }

    @Test fun severalItemsAndTheWithWord() {
        assertEquals(
            listOf(FoodItem("pizza", 0.5, "db"), FoodItem("kóla", null, "db")),
            items("fél pizza kólával"),
        )
        assertEquals(
            listOf(FoodItem("kifli", 2.0, "db"), FoodItem("kakaó", 1.0, "bögre")),
            items("2 kifli + 1 bögre kakaó"),
        )
        assertEquals(
            listOf(FoodItem("tojás", 3.0, "db"), FoodItem("kenyér", 1.0, "szelet")),
            items("3 tojás és 1 szelet kenyér"),
        )
        assertEquals(listOf(FoodItem("kenyér", 2.0, "szelet"), FoodItem("sajt", null, "db")), items("2 szelet kenyér sajttal"))
    }

    @Test fun onlyTheFirstLineCounts() {
        assertEquals(listOf(FoodItem("bejgli", 2.0, "db")), items("2 bejgli\nnagyon finom volt, kóla is"))
        assertEquals(listOf(FoodItem("bejgli", 2.0, "db")), items("\n  2 bejgli (diós)  \n"))
        assertTrue(items("").isEmpty())
    }

    @Test fun whatCountsForTheFoodList() {
        assertEquals(FoodItem("bejgli", 2.0, "db"), FoodParser.parse("2 bejgli").single)
        assertNull(FoodParser.parse("pizza").single)                     // no amount
        assertNull(FoodParser.parse("fél pizza kólával").single)         // mixed
        assertFalse(FoodParser.parse("fél pizza kólával").countable)
        assertNull(FoodParser.parse("fél pizza kólával").comboKey)
        assertEquals("kakaó|bögre|1+kifli|db|2", FoodParser.parse("2 kifli + 1 bögre kakaó").comboKey)
        assertEquals(FoodParser.parse("1 bögre kakaó, 2 kifli").comboKey, FoodParser.parse("2 kifli + 1 bögre kakaó").comboKey)
    }

    @Test fun stemsAreTrimmedOnlyWhereSafe() {
        assertEquals("kóla", FoodParser.instrumentalStem("kólával"))
        assertEquals("tea", FoodParser.instrumentalStem("teával"))
        assertEquals("kenyér", FoodParser.instrumentalStem("kenyérrel"))
        assertEquals("tojás", FoodParser.instrumentalStem("tojással"))
        assertNull(FoodParser.instrumentalStem("pizza"))
        assertEquals("pizza", FoodParser.accusativeStem("pizzát"))
        assertEquals("bejgli", FoodParser.accusativeStem("bejglit"))
        assertEquals("sajtot", FoodParser.accusativeStem("sajtot"))       // left as typed
        assertEquals("joghurt", FoodParser.accusativeStem("joghurt"))
    }

    @Test fun describeForTheNoteWindow() {
        assertEquals("0,5 db pizza + kóla (mennyiség nélkül)", FoodParser.describe(FoodParser.parse("fél pizza kólával")))
        assertEquals("150 ml tej", FoodParser.describe(FoodParser.parse("1,5 dl tej")))
    }

    @Test fun previewUnderTheNote() {
        assertEquals("Felismerve: 2 db bejgli", FoodParser.preview("2 bejgli\nfinom"))
        assertTrue(FoodParser.preview("").startsWith("Első sor: az étel mennyiséggel"))
        assertEquals("Nem ismertem fel ételt.", FoodParser.preview("..."))
        assertEquals("Felismerve: pizza (mennyiség nélkül) — mennyiség nélkül nem kerül az ételek közé.", FoodParser.preview("pizza"))
        assertTrue(FoodParser.preview("2 kifli + 1 bögre kakaó").endsWith("vegyes étkezés, csak ugyanilyen összeállítással vethető össze."))
    }
}
