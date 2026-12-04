package edu.git.gams

import edu.git.gams.data.model.CourseDto
import edu.git.gams.data.model.TeacherHistoryItemDto
import edu.git.gams.ui.components.LogoutDecision
import edu.git.gams.ui.components.StudentLogoutAction
import edu.git.gams.ui.components.StudentLogoutCheckInput
import edu.git.gams.ui.components.TeacherLogoutAction
import edu.git.gams.ui.components.TeacherLogoutCheckInput
import edu.git.gams.ui.components.evaluateStudentLogout
import edu.git.gams.ui.components.evaluateTeacherLogout
import edu.git.gams.ui.screens.StudentFlowStep
import edu.git.gams.ui.screens.TeacherViewMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogoutGuardTest {

    private fun baseTeacherInput() = TeacherLogoutCheckInput(
        isLoadingHome = false,
        isCheckingCurrentSession = false,
        isStarting = false,
        isFinalizing = false,
        isSubmittingManual = false,
        isSubmittingReview = false,
        viewMode = TeacherViewMode.HOME,
        activeSessionId = null,
        activeSessionCode = null,
        activeDivision = "A",
        pendingReviewsCount = 0,
        unfinalizedHistorySession = null,
        teacherName = "Prof. Ananya Sen"
    )

    private fun baseStudentInput() = StudentLogoutCheckInput(
        currentStep = StudentFlowStep.DASHBOARD,
        isCapturingSelfie = false,
        listenError = null,
        activeCourseCode = null,
        attendanceResultStatus = null,
        liveUnmarkedCourseCodes = emptyList(),
        pendingReviewCourseCodes = emptyList(),
        studentName = "Xavier Castilino"
    )

    private fun samplePendingHistory(status: String = "reviewing") = TeacherHistoryItemDto(
        id = "sess-1",
        course = CourseDto(id = "c1", code = "CS701", name = "Cloud Computing"),
        semester = 7,
        division = "A",
        period = 1,
        status = status,
        startTime = "2026-12-04T03:00:00Z",
        endTime = null
    )

    // --- Teacher Edge Cases ---

    @Test
    fun teacher_inFlightActions_blockLogout() {
        val cases = listOf(
            baseTeacherInput().copy(isStarting = true),
            baseTeacherInput().copy(isFinalizing = true),
            baseTeacherInput().copy(isSubmittingManual = true),
            baseTeacherInput().copy(isSubmittingReview = true)
        )
        for (input in cases) {
            val result = evaluateTeacherLogout(input)
            assertTrue(result is LogoutDecision.Blocked)
            val blocked = result as LogoutDecision.Blocked
            assertEquals("Action in Progress", blocked.title)
            assertEquals(TeacherLogoutAction.NONE, blocked.action)
        }
    }

    @Test
    fun teacher_initialStartupCheck_blocksLogoutUntilLoaded() {
        val loadingResult = evaluateTeacherLogout(baseTeacherInput().copy(isLoadingHome = true))
        assertTrue(loadingResult is LogoutDecision.Blocked)
        assertEquals("Checking Classes", (loadingResult as LogoutDecision.Blocked).title)

        val currentCheckResult = evaluateTeacherLogout(baseTeacherInput().copy(isCheckingCurrentSession = true))
        assertTrue(currentCheckResult is LogoutDecision.Blocked)
        assertEquals("Checking Classes", (currentCheckResult as LogoutDecision.Blocked).title)
    }

    @Test
    fun teacher_broadcasting_blocksLogoutAndOffersStopReview() {
        val result = evaluateTeacherLogout(
            baseTeacherInput().copy(
                viewMode = TeacherViewMode.BROADCASTING,
                activeSessionId = "s1",
                activeSessionCode = "CS701",
                activeDivision = "A"
            )
        )
        assertTrue(result is LogoutDecision.Blocked)
        val blocked = result as LogoutDecision.Blocked
        assertEquals("Live Broadcast Active", blocked.title)
        assertEquals(TeacherLogoutAction.STOP_AND_REVIEW, blocked.action)
        assertTrue(blocked.message.contains("CS701"))
    }

    @Test
    fun teacher_wrapUp_blocksLogoutWhetherReviewsPendingOrZero() {
        val noReviews = evaluateTeacherLogout(
            baseTeacherInput().copy(
                viewMode = TeacherViewMode.WRAP_UP,
                activeSessionId = "s1",
                pendingReviewsCount = 0
            )
        ) as LogoutDecision.Blocked
        assertEquals("Class Not Finalized", noReviews.title)
        assertTrue(noReviews.message.contains("Finalize & Save Class"))

        val withReviews = evaluateTeacherLogout(
            baseTeacherInput().copy(
                viewMode = TeacherViewMode.WRAP_UP,
                activeSessionId = "s1",
                pendingReviewsCount = 2
            )
        ) as LogoutDecision.Blocked
        assertEquals("Class Not Finalized", withReviews.title)
        assertTrue(withReviews.message.contains("2 pending selfie review(s)"))
    }

    @Test
    fun teacher_historyEditWithPendingReviews_blocksLogout() {
        val result = evaluateTeacherLogout(
            baseTeacherInput().copy(
                viewMode = TeacherViewMode.HISTORY_EDIT,
                activeSessionId = "s1",
                pendingReviewsCount = 1
            )
        ) as LogoutDecision.Blocked
        assertEquals("Pending Selfie Reviews", result.title)
    }

    @Test
    fun teacher_homeWithUnfinalizedHistorySession_blocksLogoutAndOffersOpen() {
        val result = evaluateTeacherLogout(
            baseTeacherInput().copy(
                viewMode = TeacherViewMode.HOME,
                unfinalizedHistorySession = samplePendingHistory("reviewing")
            )
        ) as LogoutDecision.Blocked
        assertEquals("Unfinalized Class Pending", result.title)
        assertEquals(TeacherLogoutAction.OPEN_UNFINALIZED, result.action)
        assertTrue(result.message.contains("CS701"))
    }

    @Test
    fun teacher_cleanHomeOrCleanHistoryEdit_requiresConfirmation() {
        val homeConfirm = evaluateTeacherLogout(baseTeacherInput())
        assertTrue(homeConfirm is LogoutDecision.Confirm)
        assertEquals("Log Out?", (homeConfirm as LogoutDecision.Confirm).title)

        val histConfirm = evaluateTeacherLogout(
            baseTeacherInput().copy(
                viewMode = TeacherViewMode.HISTORY_EDIT,
                activeSessionId = "s1",
                pendingReviewsCount = 0
            )
        )
        assertTrue(histConfirm is LogoutDecision.Confirm)
    }

    // --- Student Edge Cases ---

    @Test
    fun student_capturingOrSubmitting_blocksLogout() {
        val capturing = evaluateStudentLogout(
            baseStudentInput().copy(
                currentStep = StudentFlowStep.CAMERA_GATE,
                isCapturingSelfie = true
            )
        ) as LogoutDecision.Blocked
        assertEquals("Verification in Progress", capturing.title)
        assertEquals(StudentLogoutAction.NONE, capturing.action)

        val submitting = evaluateStudentLogout(
            baseStudentInput().copy(currentStep = StudentFlowStep.SUBMITTING)
        ) as LogoutDecision.Blocked
        assertEquals("Verification in Progress", submitting.title)
        assertEquals(StudentLogoutAction.NONE, submitting.action)
    }

    @Test
    fun student_listeningOrCameraGate_blocksLogoutAndOffersReturnToSubjects() {
        val listening = evaluateStudentLogout(
            baseStudentInput().copy(
                currentStep = StudentFlowStep.LISTEN_ULTRASONIC,
                activeCourseCode = "CS702"
            )
        ) as LogoutDecision.Blocked
        assertEquals("Attendance Check in Progress", listening.title)
        assertEquals(StudentLogoutAction.ABORT_TO_DASHBOARD, listening.action)
        assertTrue(listening.message.contains("CS702"))

        val listenTimedOut = evaluateStudentLogout(
            baseStudentInput().copy(
                currentStep = StudentFlowStep.LISTEN_ULTRASONIC,
                listenError = "Timed out",
                activeCourseCode = "CS702"
            )
        ) as LogoutDecision.Blocked
        assertEquals(StudentLogoutAction.ABORT_TO_DASHBOARD, listenTimedOut.action)

        val cameraGate = evaluateStudentLogout(
            baseStudentInput().copy(
                currentStep = StudentFlowStep.CAMERA_GATE,
                activeCourseCode = "CS703"
            )
        ) as LogoutDecision.Blocked
        assertEquals("Selfie Verification Pending", cameraGate.title)
        assertEquals(StudentLogoutAction.ABORT_TO_DASHBOARD, cameraGate.action)
        assertTrue(cameraGate.message.contains("CS703"))
    }

    @Test
    fun student_resultReview_blocksUntilReturned_whileCompletedResultConfirms() {
        val reviewResult = evaluateStudentLogout(
            baseStudentInput().copy(
                currentStep = StudentFlowStep.RESULT,
                attendanceResultStatus = "review",
                activeCourseCode = "CS701"
            )
        ) as LogoutDecision.Blocked
        assertEquals("Queued for Teacher Review", reviewResult.title)
        assertEquals(StudentLogoutAction.ABORT_TO_DASHBOARD, reviewResult.action)

        val presentResult = evaluateStudentLogout(
            baseStudentInput().copy(
                currentStep = StudentFlowStep.RESULT,
                attendanceResultStatus = "present",
                activeCourseCode = "CS701"
            )
        )
        assertTrue(presentResult is LogoutDecision.Confirm)
        assertNull((presentResult as LogoutDecision.Confirm).warning)
        assertEquals("Log Out", presentResult.confirmLabel)
    }

    @Test
    fun student_dashboardWithLiveUnmarkedOrPendingReview_showsWarningInConfirmPopup() {
        val confirmWithWarnings = evaluateStudentLogout(
            baseStudentInput().copy(
                currentStep = StudentFlowStep.DASHBOARD,
                liveUnmarkedCourseCodes = listOf("CS701"),
                pendingReviewCourseCodes = listOf("CS702")
            )
        ) as LogoutDecision.Confirm
        assertNotNull(confirmWithWarnings.warning)
        assertTrue(confirmWithWarnings.warning!!.contains("CS701"))
        assertTrue(confirmWithWarnings.warning!!.contains("CS702"))
        assertEquals("Log Out Anyway", confirmWithWarnings.confirmLabel)
    }

    @Test
    fun student_cleanDashboardAndHistory_requiresStandardConfirmation() {
        val dash = evaluateStudentLogout(baseStudentInput()) as LogoutDecision.Confirm
        assertNull(dash.warning)
        assertEquals("Log Out", dash.confirmLabel)

        val hist = evaluateStudentLogout(
            baseStudentInput().copy(currentStep = StudentFlowStep.SUBJECT_HISTORY)
        ) as LogoutDecision.Confirm
        assertNull(hist.warning)
        assertEquals("Log Out", hist.confirmLabel)
    }
}
