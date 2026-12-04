package edu.git.gams.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import edu.git.gams.data.model.TeacherHistoryItemDto
import edu.git.gams.ui.screens.StudentFlowStep
import edu.git.gams.ui.screens.TeacherViewMode
import edu.git.gams.ui.theme.*

enum class TeacherLogoutAction {
    NONE,
    STOP_AND_REVIEW,
    OPEN_UNFINALIZED
}

enum class StudentLogoutAction {
    NONE,
    ABORT_TO_DASHBOARD
}

sealed interface LogoutDecision<out A> {
    data class Blocked<A>(
        val title: String,
        val message: String,
        val dismissLabel: String = "OK",
        val actionLabel: String? = null,
        val action: A
    ) : LogoutDecision<A>

    data class Confirm(
        val title: String,
        val message: String,
        val warning: String? = null,
        val confirmLabel: String = "Log Out"
    ) : LogoutDecision<Nothing>
}

data class TeacherLogoutCheckInput(
    val isLoadingHome: Boolean,
    val isCheckingCurrentSession: Boolean,
    val isStarting: Boolean,
    val isFinalizing: Boolean,
    val isSubmittingManual: Boolean,
    val isSubmittingReview: Boolean,
    val viewMode: TeacherViewMode,
    val activeSessionId: String?,
    val activeSessionCode: String?,
    val activeDivision: String,
    val pendingReviewsCount: Int,
    val unfinalizedHistorySession: TeacherHistoryItemDto?,
    val teacherName: String
)

data class StudentLogoutCheckInput(
    val currentStep: StudentFlowStep,
    val isCapturingSelfie: Boolean,
    val listenError: String?,
    val activeCourseCode: String?,
    val attendanceResultStatus: String?,
    val liveUnmarkedCourseCodes: List<String>,
    val pendingReviewCourseCodes: List<String>,
    val studentName: String
)

/**
 * Evaluates whether a teacher has any pending/in-flight task blocking logout,
 * otherwise returns a confirmation prompt.
 */
fun evaluateTeacherLogout(input: TeacherLogoutCheckInput): LogoutDecision<TeacherLogoutAction> {
    val inFlightMessage = when {
        input.isStarting -> "Starting the attendance session. Please wait until it finishes before logging out."
        input.isFinalizing -> "Finalizing and saving class attendance. Please wait until it completes before logging out."
        input.isSubmittingManual -> "Updating student attendance. Please wait until it completes before logging out."
        input.isSubmittingReview -> "Submitting selfie review decision. Please wait before logging out."
        else -> null
    }
    if (inFlightMessage != null) {
        return LogoutDecision.Blocked(
            title = "Action in Progress",
            message = inFlightMessage,
            action = TeacherLogoutAction.NONE
        )
    }

    if (input.isLoadingHome || input.isCheckingCurrentSession) {
        return LogoutDecision.Blocked(
            title = "Checking Classes",
            message = "Checking for active or unfinalized attendance sessions. Please wait a moment and try again.",
            action = TeacherLogoutAction.NONE
        )
    }

    if (input.viewMode == TeacherViewMode.BROADCASTING) {
        val label = input.activeSessionCode?.takeIf { it.isNotBlank() } ?: "Class"
        return LogoutDecision.Blocked(
            title = "Live Broadcast Active",
            message = "$label · Div ${input.activeDivision} is currently broadcasting ultrasonic attendance. Stop the broadcast, resolve any reviews, and tap 'OK · Finalize & Save Class' before logging out.",
            dismissLabel = "Keep Broadcasting",
            actionLabel = "Stop & Review",
            action = TeacherLogoutAction.STOP_AND_REVIEW
        )
    }

    if (input.viewMode == TeacherViewMode.WRAP_UP ||
        (input.activeSessionId != null && input.viewMode != TeacherViewMode.HISTORY_EDIT)
    ) {
        val msg = if (input.pendingReviewsCount > 0) {
            "${input.pendingReviewsCount} pending selfie review(s) must be approved or rejected, then tap 'OK · Finalize & Save Class' before logging out."
        } else {
            "This class has not been finalized yet. Review absentees and tap 'OK · Finalize & Save Class' before logging out."
        }
        return LogoutDecision.Blocked(
            title = "Class Not Finalized",
            message = msg,
            dismissLabel = "Continue Review",
            action = TeacherLogoutAction.NONE
        )
    }

    if (input.pendingReviewsCount > 0) {
        return LogoutDecision.Blocked(
            title = "Pending Selfie Reviews",
            message = "${input.pendingReviewsCount} pending selfie review(s) must be resolved before logging out.",
            dismissLabel = "Resolve Reviews",
            action = TeacherLogoutAction.NONE
        )
    }

    val pendingHistory = input.unfinalizedHistorySession
    if (pendingHistory != null) {
        val code = pendingHistory.course?.code ?: "Session"
        return LogoutDecision.Blocked(
            title = "Unfinalized Class Pending",
            message = "$code · Div ${pendingHistory.division} still needs to be finalized. Open it and tap 'OK · Finalize & Save Class' before logging out.",
            dismissLabel = "Cancel",
            actionLabel = "Open Pending Class",
            action = TeacherLogoutAction.OPEN_UNFINALIZED
        )
    }

    return LogoutDecision.Confirm(
        title = "Log Out?",
        message = "Are you sure you want to log out of GAMS Faculty (${input.teacherName})?"
    )
}

/**
 * Evaluates whether a student is inside an active attendance task blocking logout,
 * otherwise returns a confirmation prompt (highlighting any live unmarked or review items).
 */
fun evaluateStudentLogout(input: StudentLogoutCheckInput): LogoutDecision<StudentLogoutAction> {
    if (input.isCapturingSelfie || input.currentStep == StudentFlowStep.SUBMITTING) {
        return LogoutDecision.Blocked(
            title = "Verification in Progress",
            message = "Your attendance verification is currently being submitted. Please wait for the server result before logging out.",
            action = StudentLogoutAction.NONE
        )
    }

    val courseLabel = input.activeCourseCode?.takeIf { it.isNotBlank() } ?: "this class"

    if (input.currentStep == StudentFlowStep.LISTEN_ULTRASONIC) {
        val msg = if (input.listenError == null) {
            "Currently listening for the classroom ultrasonic signal for $courseLabel. Finish marking attendance or return to Subjects before logging out."
        } else {
            "You still have an attendance attempt open for $courseLabel. Retry marking attendance or return to Subjects before logging out."
        }
        return LogoutDecision.Blocked(
            title = "Attendance Check in Progress",
            message = msg,
            dismissLabel = "Stay Here",
            actionLabel = "Return to Subjects",
            action = StudentLogoutAction.ABORT_TO_DASHBOARD
        )
    }

    if (input.currentStep == StudentFlowStep.CAMERA_GATE) {
        return LogoutDecision.Blocked(
            title = "Selfie Verification Pending",
            message = "Classroom signal verified for $courseLabel. Capture your live selfie to complete attendance, or cancel back to Subjects before logging out.",
            dismissLabel = "Keep Marking",
            actionLabel = "Cancel to Subjects",
            action = StudentLogoutAction.ABORT_TO_DASHBOARD
        )
    }

    if (input.currentStep == StudentFlowStep.RESULT && input.attendanceResultStatus == "review") {
        return LogoutDecision.Blocked(
            title = "Queued for Teacher Review",
            message = "Your selfie for $courseLabel is awaiting teacher approval. Return to Subjects first or wait here for the verdict before logging out.",
            dismissLabel = "Stay Here",
            actionLabel = "Return to Subjects",
            action = StudentLogoutAction.ABORT_TO_DASHBOARD
        )
    }

    val warnings = mutableListOf<String>()
    if (input.liveUnmarkedCourseCodes.isNotEmpty()) {
        warnings.add("Unmarked live class active: ${input.liveUnmarkedCourseCodes.joinToString(", ")}.")
    }
    if (input.pendingReviewCourseCodes.isNotEmpty()) {
        warnings.add("Selfie awaiting teacher review: ${input.pendingReviewCourseCodes.joinToString(", ")}.")
    }

    return LogoutDecision.Confirm(
        title = "Log Out?",
        message = "Are you sure you want to log out of GAMS (${input.studentName})?",
        warning = warnings.takeIf { it.isNotEmpty() }?.joinToString("\n"),
        confirmLabel = if (warnings.isNotEmpty()) "Log Out Anyway" else "Log Out"
    )
}

@Composable
fun <A> LogoutGuardDialog(
    decision: LogoutDecision<A>,
    onDismiss: () -> Unit,
    onBlockedAction: (A) -> Unit,
    onConfirmLogout: () -> Unit
) {
    val amber = Color(0xFFFFB300)
    when (decision) {
        is LogoutDecision.Blocked -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                containerColor = CardSurface,
                shape = RoundedCornerShape(20.dp),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = amber,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = decision.title,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    }
                },
                text = {
                    Text(
                        text = decision.message,
                        fontSize = 13.5.sp,
                        color = TextSecondary,
                        lineHeight = 19.sp
                    )
                },
                confirmButton = {
                    if (decision.actionLabel != null) {
                        Button(
                            onClick = { onBlockedAction(decision.action) },
                            colors = ButtonDefaults.buttonColors(containerColor = ButtonPrimary),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(decision.actionLabel, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Button(
                            onClick = onDismiss,
                            colors = ButtonDefaults.buttonColors(containerColor = ButtonPrimary),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(decision.dismissLabel, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                },
                dismissButton = if (decision.actionLabel != null) {
                    {
                        TextButton(onClick = onDismiss) {
                            Text(decision.dismissLabel, color = TextSecondary)
                        }
                    }
                } else {
                    null
                }
            )
        }

        is LogoutDecision.Confirm -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                containerColor = CardSurface,
                shape = RoundedCornerShape(20.dp),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Logout,
                            contentDescription = null,
                            tint = ErrorRed,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = decision.title,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = decision.message,
                            fontSize = 13.5.sp,
                            color = TextSecondary,
                            lineHeight = 19.sp
                        )
                        if (!decision.warning.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = amber.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, amber.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.WarningAmber,
                                        contentDescription = null,
                                        tint = amber,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = decision.warning,
                                        fontSize = 12.5.sp,
                                        color = amber,
                                        fontWeight = FontWeight.SemiBold,
                                        lineHeight = 17.sp
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = onConfirmLogout,
                        colors = ButtonDefaults.buttonColors(containerColor = ErrorRed),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(decision.confirmLabel, color = Color.White, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel", color = TextSecondary)
                    }
                }
            )
        }
    }
}
