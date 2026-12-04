package edu.git.gams

import edu.git.gams.util.buildExportFileName
import edu.git.gams.util.extractFilenameFromDisposition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReportExportTest {

    @Test
    fun buildExportFileName_includesActiveFilters() {
        assertEquals(
            "GAMS_CS701_DivA_2026-12-04.xlsx",
            buildExportFileName("CS701", "a", "2026-12-04")
        )
    }

    @Test
    fun buildExportFileName_handlesEmptyAndAllFilters() {
        assertEquals(
            "GAMS_AllSubjects_AllDivs_AllDates.xlsx",
            buildExportFileName(null, "ALL", null)
        )
        assertEquals(
            "GAMS_AllSubjects_AllDivs_AllDates.xlsx",
            buildExportFileName("  ", "", "   ")
        )
    }

    @Test
    fun buildExportFileName_sanitizesUnsafeCharacters() {
        assertEquals(
            "GAMS_CS_701_DivA_B_2026_12_04.xlsx",
            buildExportFileName("CS/701", "A/B", "2026:12:04")
        )
    }

    @Test
    fun extractFilenameFromDisposition_parsesQuotedUnquotedAndMissing() {
        assertEquals(
            "GAMS_CS703_DivA_2026-12-04.xlsx",
            extractFilenameFromDisposition("""attachment; filename="GAMS_CS703_DivA_2026-12-04.xlsx"""")
        )
        assertEquals(
            "report.xlsx",
            extractFilenameFromDisposition("attachment; filename=report.xlsx")
        )
        assertNull(extractFilenameFromDisposition(null))
        assertNull(extractFilenameFromDisposition("inline"))
    }
}
