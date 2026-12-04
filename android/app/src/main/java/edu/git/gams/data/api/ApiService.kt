package edu.git.gams.data.api

import edu.git.gams.data.model.*
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.*

interface ApiService {

    @GET("api/health")
    suspend fun getHealth(): Response<SimpleApiResponse>

    @GET("api/auth/courses")
    suspend fun getPublicCourses(
        @Query("semester") semester: Int = 7
    ): Response<CoursesResponse>

    @POST("api/auth/register")
    suspend fun register(@Body request: RegisterRequest): Response<LoginResponse>

    @POST("api/auth/login")
    suspend fun login(@Body request: LoginRequest): Response<LoginResponse>

    @POST("api/auth/forgot-password")
    suspend fun forgotPassword(@Body request: ForgotPasswordRequest): Response<ForgotPasswordResponse>

    @POST("api/auth/reset-password")
    suspend fun resetPassword(@Body request: ResetPasswordRequest): Response<SimpleApiResponse>

    @GET("api/sessions/teacher/courses")
    suspend fun getTeacherCourses(
        @Header("Authorization") token: String
    ): Response<CoursesResponse>

    @GET("api/sessions/teacher/current")
    suspend fun getTeacherCurrentSession(
        @Header("Authorization") token: String
    ): Response<TeacherCurrentSessionResponse>

    @GET("api/sessions/teacher/history")
    suspend fun getTeacherHistory(
        @Header("Authorization") token: String,
        @Query("courseId") courseId: String? = null,
        @Query("division") division: String? = null,
        @Query("date") date: String? = null,
        @Query("month") month: String? = null,
        @Query("startDate") startDate: String? = null,
        @Query("endDate") endDate: String? = null,
        @Query("tzOffsetMinutes") tzOffsetMinutes: Int? = null
    ): Response<TeacherHistoryResponse>

    @Streaming
    @GET("api/sessions/teacher/history/export")
    suspend fun exportTeacherHistoryXlsx(
        @Header("Authorization") token: String,
        @Query("courseId") courseId: String? = null,
        @Query("division") division: String? = null,
        @Query("date") date: String? = null,
        @Query("month") month: String? = null,
        @Query("startDate") startDate: String? = null,
        @Query("endDate") endDate: String? = null,
        @Query("tzOffsetMinutes") tzOffsetMinutes: Int? = null
    ): Response<ResponseBody>

    @POST("api/sessions/start")
    suspend fun startSession(
        @Header("Authorization") token: String,
        @Body request: StartSessionRequest
    ): Response<StartSessionResponse>

    @POST("api/sessions/{id}/stop-broadcast")
    suspend fun stopBroadcast(
        @Header("Authorization") token: String,
        @Path("id") sessionId: String
    ): Response<SimpleApiResponse>

    @GET("api/sessions/{id}/live")
    suspend fun getLiveSession(
        @Header("Authorization") token: String,
        @Path("id") sessionId: String
    ): Response<LiveSessionResponse>

    @POST("api/sessions/{id}/close")
    suspend fun closeSession(
        @Header("Authorization") token: String,
        @Path("id") sessionId: String
    ): Response<SimpleApiResponse>

    @GET("api/sessions/student/dashboard")
    suspend fun getStudentDashboard(
        @Header("Authorization") token: String
    ): Response<StudentDashboardResponse>

    @GET("api/attendance/course/{courseId}/history")
    suspend fun getCourseHistory(
        @Header("Authorization") token: String,
        @Path("courseId") courseId: String
    ): Response<CourseHistoryResponse>

    @POST("api/attendance/mark")
    suspend fun markAttendance(
        @Header("Authorization") token: String,
        @Body request: MarkAttendanceRequest
    ): Response<MarkAttendanceResponse>

    @GET("api/attendance/sessions/{id}/review")
    suspend fun getReviewQueue(
        @Header("Authorization") token: String,
        @Path("id") sessionId: String
    ): Response<ReviewQueueResponse>

    @PATCH("api/attendance/{id}/review")
    suspend fun submitReviewDecision(
        @Header("Authorization") token: String,
        @Path("id") attendanceId: String,
        @Body request: ReviewDecisionRequest
    ): Response<SimpleApiResponse>

    @POST("api/attendance/manual")
    suspend fun markManualAttendance(
        @Header("Authorization") token: String,
        @Body request: ManualAttendanceRequest
    ): Response<SimpleApiResponse>
}
