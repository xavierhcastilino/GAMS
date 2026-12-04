package edu.git.gams.data.model

import com.google.gson.annotations.SerializedName

// Authentication
data class LoginRequest(
    val collegeId: String,
    val password: String,
    val deviceId: String? = null
)

data class RegisterRequest(
    val name: String,
    val collegeId: String,
    val email: String,
    val password: String,
    val role: String,
    val semester: Int = 7,
    val division: String = "A",
    val courseIds: List<String> = emptyList(),
    val deviceId: String? = null
)

data class ForgotPasswordRequest(
    val collegeId: String,
    val email: String,
    val deviceId: String? = null
)

data class ForgotPasswordResponse(
    val success: Boolean,
    val resetToken: String?,
    val message: String?
)

data class ResetPasswordRequest(
    val resetToken: String,
    val newPassword: String
)

data class UserDto(
    val id: String,
    val collegeId: String,
    val name: String,
    val email: String,
    val role: String,
    val department: String,
    val semester: Int = 7,
    val division: String,
    val boundDeviceId: String?,
    val hasFaceEnrolled: Boolean
)

data class LoginResponse(
    val success: Boolean,
    val message: String?,
    val token: String?,
    val user: UserDto?
)

// Courses
data class CourseDto(
    @SerializedName("_id") val id: String,
    val code: String,
    val name: String,
    val department: String = "CSE",
    val semester: Int = 7,
    val divisions: List<String> = listOf("A"),
    val enrolledCount: Int = 0,
    val totalAssignedSessions: Int? = null,
    val sessionsTaken: Int? = null,
    val sessionsRemaining: Int? = null
)

data class CoursesResponse(
    val success: Boolean,
    val courses: List<CourseDto>
)

// Teacher Sessions
data class StartSessionRequest(
    val courseId: String,
    val division: String = "A",
    val period: Int = 1,
    val durationSeconds: Int = 120,
    val windowSeconds: Int = 20
)

data class SessionInfoDto(
    val id: String,
    val course: CourseDto? = null,
    val courseId: String? = null,
    val semester: Int = 7,
    val division: String,
    val period: Int,
    val durationSeconds: Int = 120,
    val startTime: String,
    val endTime: String? = null,
    val status: String,
    val windowSeconds: Int = 20
)

data class StartSessionResponse(
    val success: Boolean,
    val message: String?,
    val session: SessionInfoDto?,
    val currentToken: String?,
    val remainingSeconds: Int?
)

data class TeacherSessionDto(
    @SerializedName("_id") val id: String,
    val semester: Int = 7,
    val division: String,
    val period: Int,
    val durationSeconds: Int = 120,
    val status: String,
    val startTime: String?,
    val endTime: String?,
    val courseId: CourseDto?
)

data class TeacherCurrentSessionResponse(
    val success: Boolean,
    val session: TeacherSessionDto?,
    val status: String?
)

data class TeacherHistoryItemDto(
    val id: String,
    val course: CourseDto?,
    val semester: Int = 7,
    val division: String,
    val period: Int,
    val status: String,
    val startTime: String?,
    val endTime: String?,
    val presentCount: Int = 0,
    val reviewCount: Int = 0,
    val absentCount: Int = 0,
    val totalCount: Int = 0
)

data class TeacherHistoryResponse(
    val success: Boolean,
    val sessions: List<TeacherHistoryItemDto> = emptyList()
)

data class LiveStatsDto(
    val presentCount: Int,
    val reviewCount: Int,
    val absentCount: Int = 0,
    val totalCount: Int = 0
)

data class StudentRosterItemDto(
    val id: String,
    val collegeId: String,
    val name: String,
    val status: String,
    val matchScore: Float? = null,
    val reviewReason: String? = null,
    val markedAt: String? = null
)

data class LiveSessionResponse(
    val success: Boolean,
    val session: SessionInfoDto? = null,
    val currentToken: String?,
    val remainingSeconds: Int,
    val stats: LiveStatsDto,
    val presentList: List<StudentRosterItemDto> = emptyList(),
    val reviewList: List<StudentRosterItemDto> = emptyList(),
    val absentList: List<StudentRosterItemDto> = emptyList()
)

// Student Dashboard & Course History
data class ActiveSessionDto(
    val id: String,
    val course: CourseDto?,
    val division: String,
    val period: Int,
    val startTime: String,
    val windowSeconds: Int
)

data class LatestSessionStatusDto(
    val sessionId: String,
    val date: String,
    val status: String
)

data class StudentCourseCardDto(
    val course: CourseDto,
    val totalClasses: Int = 0,
    val attendedClasses: Int = 0,
    val percentage: Int = 0,
    val activeSession: ActiveSessionDto? = null,
    val alreadyMarked: Boolean = false,
    val attendanceStatus: String? = null,
    val latestSession: LatestSessionStatusDto? = null
)

data class StudentDashboardResponse(
    val success: Boolean,
    val semester: Int = 7,
    val division: String = "A",
    val courses: List<StudentCourseCardDto> = emptyList()
)

data class CourseHistoryItemDto(
    val sessionId: String,
    val period: Int,
    val date: String,
    val status: String,
    val matchScore: Float = 0f,
    val reviewReason: String? = null
)

data class CourseHistoryResponse(
    val success: Boolean,
    val course: CourseDto?,
    val history: List<CourseHistoryItemDto> = emptyList()
)

// Attendance Marking & Review
data class MarkAttendanceRequest(
    val sessionId: String,
    val token: String,
    val deviceId: String,
    val selfieBase64: String
)

data class MarkAttendanceResponse(
    val success: Boolean,
    val status: String?,
    val matchScore: Float?,
    val message: String?
)

data class ReviewStudentDto(
    val id: String,
    val collegeId: String,
    val name: String,
    val referencePhotoBase64: String?
)

data class ReviewItemDto(
    val attendanceId: String,
    val student: ReviewStudentDto,
    val matchScore: Float,
    val reviewReason: String?,
    val selfieBase64: String?,
    val markedAt: String
)

data class ReviewQueueResponse(
    val success: Boolean,
    val reviews: List<ReviewItemDto>
)

data class ReviewDecisionRequest(
    val decision: String, // "approved" or "rejected"
    val note: String? = null
)

data class ManualAttendanceRequest(
    val sessionId: String,
    val collegeId: String,
    val status: String = "manual", // "manual" or "absent"
    val reason: String = "Teacher manual override"
)

data class SimpleApiResponse(
    val success: Boolean,
    val message: String?
)
