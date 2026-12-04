package edu.git.gams

import edu.git.gams.util.buildExportFileName
import edu.git.gams.util.extractFilenameFromDisposition
import edu.git.gams.util.sanitizeReportFileName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReportExportTest {

    @Test
    fun buildExportFileName_dateRangeFormat() {
        assertEquals(
            "Attendance of CS701 Div A 01-12-2026 - 15-12-2026.xlsx",
            buildExportFileName(
                courseCode = "CS701",
                division = "a",
                startDate = "2026-12-01",
                endDate = "2026-12-15"
            )
        )
    }

    @Test
    fun buildExportFileName_monthFormat() {
        assertEquals(
            "Attendance CS703 Div B December 2026.xlsx",
            buildExportFileName(
                courseCode = "CS703",
                division = "b",
                month = "2026-12"
            )
        )
    }

    @Test
    fun buildExportFileName_singleDateFormat() {
        assertEquals(
            "Attendance CS701 Div A 04-12-2026.xlsx",
            buildExportFileName(
                courseCode = "CS701",
                division = "A",
                date = "2026-12-04"
            )
        )
    }

    @Test
    fun buildExportFileName_handlesAllAndEmptyFilters() {
        assertEquals(
            "Attendance of All Subjects All Divs All Dates.xlsx",
            buildExportFileName(null, "ALL", null)
        )
        assertEquals(
            "Attendance of All Subjects All Divs All Dates.xlsx",
            buildExportFileName("  ", "", "   ")
        )
    }

    @Test
    fun sanitizeReportFileName_preservesSpacesAndStripsIllegalChars() {
        assertEquals(
            "Attendance of CS_701 Div A_B 04-12-2026.xlsx",
            sanitizeReportFileName("Attendance of CS/701 Div A:B 04-12-2026.xlsx")
        )
    }

    @Test
    fun extractFilenameFromDisposition_parsesSpacedUnquotedAndMissing() {
        assertEquals(
            "Attendance CS703 Div A December 2026.xlsx",
            extractFilenameFromDisposition("""attachment; filename="Attendance CS703 Div A December 2026.xlsx"""")
        )
        assertEquals(
            "report.xlsx",
            extractFilenameFromDisposition("attachment; filename=report.xlsx")
        )
        assertNull(extractFilenameFromDisposition(null))
        assertNull(extractFilenameFromDisposition("inline"))
    }
}
