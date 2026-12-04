package edu.git.gams

import com.google.gson.Gson
import edu.git.gams.data.model.CourseDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CourseQuotaTest {
    private val gson = Gson()

    @Test
    fun parsesSessionAllocationFieldsCorrectly() {
        val json = """
            {
              "_id": "c1",
              "code": "CS701",
              "name": "Cloud Computing",
              "semester": 7,
              "divisions": ["A", "B"],
              "enrolledCount": 4,
              "totalAssignedSessions": 45,
              "sessionsTaken": 15,
              "sessionsRemaining": 30
            }
        """.trimIndent()

        val course = gson.fromJson(json, CourseDto::class.java)
        assertEquals(45, course.totalAssignedSessions)
        assertEquals(15, course.sessionsTaken)
        assertEquals(30, course.sessionsRemaining)
    }

    @Test
    fun legacyPayloadWithoutQuotaFieldsDoesNotZeroOutLimit() {
        val json = """
            {
              "_id": "c2",
              "code": "CS702",
              "name": "Machine Learning",
              "semester": 7,
              "divisions": ["A"]
            }
        """.trimIndent()

        val course = gson.fromJson(json, CourseDto::class.java)
        assertNull(course.totalAssignedSessions)
        assertNull(course.sessionsTaken)
        assertNull(course.sessionsRemaining)
    }
}
