package edu.git.gams.ui.screens

import android.graphics.BitmapFactory
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.Gson
import edu.git.gams.audio.UltrasonicTransmitter
import edu.git.gams.data.api.ApiClient
import edu.git.gams.data.model.*
import edu.git.gams.data.storage.SessionManager
import edu.git.gams.ui.components.LogoutDecision
import edu.git.gams.ui.components.LogoutGuardDialog
import edu.git.gams.ui.components.TeacherLogoutAction
import edu.git.gams.ui.components.TeacherLogoutCheckInput
import edu.git.gams.ui.components.evaluateTeacherLogout
import edu.git.gams.ui.theme.*
import edu.git.gams.util.SavedReportResult
import edu.git.gams.util.buildExportFileName
import edu.git.gams.util.extractFilenameFromDisposition
import edu.git.gams.util.openXlsxReport
import edu.git.gams.util.saveXlsxToDownloads
import edu.git.gams.util.shareXlsxReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope as withChildScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class TeacherViewMode {
    HOME,
    BROADCASTING,
    WRAP_UP,
    HISTORY_EDIT
}

private data class ExportedReportInfo(
    val saved: SavedReportResult,
    val filterSummary: String
)

private enum class TeacherHomeTab {
    SUBJECTS,
    HISTORY
}

private enum class LiveSubTab {
    REMAINING,
    REVIEW,
    PRESENT
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TeacherScreen(
    sessionManager: SessionManager,
    onLogout: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val token = "Bearer " + (sessionManager.getToken() ?: "")

    val transmitter = remember { UltrasonicTransmitter() }
    DisposableEffect(Unit) {
        onDispose { transmitter.stop() }
    }

    // Home & History State
    var viewMode by remember { mutableStateOf(TeacherViewMode.HOME) }
    var homeTab by remember { mutableStateOf(TeacherHomeTab.SUBJECTS) }
    var courses by remember { mutableStateOf<List<CourseDto>>(emptyList()) }
    var historySessions by remember { mutableStateOf<List<TeacherHistoryItemDto>>(emptyList()) }
    var isLoadingHome by remember { mutableStateOf(true) }

    // Start Session Configuration
    var selectedCourse by remember { mutableStateOf<CourseDto?>(null) }
    var division by remember { mutableStateOf("A") }
    var chosenDurationSeconds by remember { mutableStateOf(120) }
    var isStarting by remember { mutableStateOf(false) }

    // Active / Wrap-Up / History-Edit Session State
    var activeSessionId by remember { mutableStateOf<String?>(null) }
    var activeSessionInfo by remember { mutableStateOf<SessionInfoDto?>(null) }
    var sessionRemainingSeconds by remember { mutableStateOf(0) }
    var currentToken by remember { mutableStateOf("") }
    var tokenRotatingRemainingSecs by remember { mutableStateOf(0) }
    var liveSubTab by remember { mutableStateOf(LiveSubTab.REMAINING) }
    var isFinalizing by remember { mutableStateOf(false) }

    // Roster & Review Queue
    var presentList by remember { mutableStateOf<List<StudentRosterItemDto>>(emptyList()) }
    var reviewList by remember { mutableStateOf<List<StudentRosterItemDto>>(emptyList()) }
    var absentList by remember { mutableStateOf<List<StudentRosterItemDto>>(emptyList()) }
    var reviewsQueue by remember { mutableStateOf<List<ReviewItemDto>>(emptyList()) }
    var showPresentInWrapUp by remember { mutableStateOf(false) }

    // Manual Override Dialog State
    var manualTarget by remember { mutableStateOf<Pair<StudentRosterItemDto, String>?>(null) } // (student, targetStatus)
    var manualReason by remember { mutableStateOf("Microphone failed to decode tone") }
    var isSubmittingManual by remember { mutableStateOf(false) }
    var showStopConfirmDialog by remember { mutableStateOf(false) }
    var showTokenDebug by remember { mutableStateOf(false) }
    var isCheckingCurrentSession by remember { mutableStateOf(true) }
    var isSubmittingReview by remember { mutableStateOf(false) }
    var unfinalizedCurrentSession by remember { mutableStateOf<TeacherHistoryItemDto?>(null) }
    var logoutDecision by remember { mutableStateOf<LogoutDecision<TeacherLogoutAction>?>(null) }

    // Past Classes Search & Category Filter State
    var historyCourseFilterId by remember { mutableStateOf<String?>(null) }
    var historyDivisionFilter by remember { mutableStateOf<String?>(null) }
    var historyDateFilter by remember { mutableStateOf<String?>(null) }
    var historyMonthFilter by remember { mutableStateOf<String?>(null) }
    var historyStartDateFilter by remember { mutableStateOf<String?>(null) }
    var historyEndDateFilter by remember { mutableStateOf<String?>(null) }
    var showHistoryDatePicker by remember { mutableStateOf(false) }
    var showHistoryMonthPicker by remember { mutableStateOf(false) }
    var showHistoryRangePicker by remember { mutableStateOf(false) }
    var isSearchingHistory by remember { mutableStateOf(false) }
    var hasSearchedHistory by remember { mutableStateOf(false) }
    var historySearchError by remember { mutableStateOf<String?>(null) }
    var isExportingXlsx by remember { mutableStateOf(false) }
    var exportedReportInfo by remember { mutableStateOf<ExportedReportInfo?>(null) }

    suspend fun refreshSessionDetails(sessionId: String) {
        try {
            val liveRes = ApiClient.service.getLiveSession(token, sessionId)
            if (liveRes.isSuccessful && liveRes.body()?.success == true) {
                val body = liveRes.body()!!
                activeSessionInfo = body.session
                val newTok = body.currentToken ?: ""
                if (viewMode == TeacherViewMode.BROADCASTING && newTok.isNotEmpty() && newTok != currentToken) {
                    currentToken = newTok
                    if (transmitter.isActive()) {
                        transmitter.updateToken(newTok)
                    } else {
                        transmitter.start(newTok, coroutineScope)
                    }
                }
                tokenRotatingRemainingSecs = body.remainingSeconds
                presentList = body.presentList
                reviewList = body.reviewList
                absentList = body.absentList
            }

            val reviewRes = ApiClient.service.getReviewQueue(token, sessionId)
            if (reviewRes.isSuccessful && reviewRes.body()?.success == true) {
                reviewsQueue = reviewRes.body()!!.reviews
            }
        } catch (_: Exception) {}
    }

    fun searchPastClasses() {
        isSearchingHistory = true
        historySearchError = null
        val tzOffsetMinutes = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000
        coroutineScope.launch {
            try {
                val hRes = ApiClient.service.getTeacherHistory(
                    token = token,
                    courseId = historyCourseFilterId,
                    division = historyDivisionFilter,
                    date = historyDateFilter,
                    month = historyMonthFilter,
                    startDate = historyStartDateFilter,
                    endDate = historyEndDateFilter,
                    tzOffsetMinutes = tzOffsetMinutes
                )
                if (hRes.isSuccessful && hRes.body()?.success == true) {
                    historySessions = hRes.body()!!.sessions
                    hasSearchedHistory = true
                } else {
                    historySearchError = parseTeacherApiError(hRes)
                }
            } catch (e: Exception) {
                historySearchError = "Search failed: ${e.localizedMessage ?: "Check connection"}"
            } finally {
                isSearchingHistory = false
            }
        }
    }

    fun exportPastClassesXlsx() {
        if (isExportingXlsx) return
        isExportingXlsx = true
        val courseIdSnapshot = historyCourseFilterId
        val divSnapshot = historyDivisionFilter
        val dateSnapshot = historyDateFilter
        val monthSnapshot = historyMonthFilter
        val startSnapshot = historyStartDateFilter
        val endSnapshot = historyEndDateFilter
        val courseCodeSnapshot = courses.firstOrNull { it.id == courseIdSnapshot }?.code
        val tzOffsetMinutes = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000

        val periodLabel = when {
            startSnapshot != null && endSnapshot != null ->
                "Range: ${formatRangeChipLabel(startSnapshot, endSnapshot)}"
            monthSnapshot != null ->
                "Month: ${formatMonthChipLabel(monthSnapshot)}"
            dateSnapshot != null ->
                "Date: ${formatDateChipLabel(dateSnapshot)}"
            else -> "Date: Any Date"
        }

        val filterSummary = listOf(
            "Subject: ${courseCodeSnapshot ?: "All"}",
            "Division: ${divSnapshot ?: "All"}",
            periodLabel
        ).joinToString(" · ")

        coroutineScope.launch {
            try {
                val res = ApiClient.service.exportTeacherHistoryXlsx(
                    token = token,
                    courseId = courseIdSnapshot,
                    division = divSnapshot,
                    date = dateSnapshot,
                    month = monthSnapshot,
                    startDate = startSnapshot,
                    endDate = endSnapshot,
                    tzOffsetMinutes = tzOffsetMinutes
                )
                if (res.isSuccessful && res.body() != null) {
                    val bytes = withContext(Dispatchers.IO) { res.body()!!.bytes() }
                    val fileName = extractFilenameFromDisposition(res.headers()["Content-Disposition"])
                        ?: buildExportFileName(
                            courseCode = courseCodeSnapshot,
                            division = divSnapshot,
                            date = dateSnapshot,
                            month = monthSnapshot,
                            startDate = startSnapshot,
                            endDate = endSnapshot
                        )
                    val saved = withContext(Dispatchers.IO) {
                        saveXlsxToDownloads(context, bytes, fileName)
                    }
                    exportedReportInfo = ExportedReportInfo(saved = saved, filterSummary = filterSummary)
                } else {
                    Toast.makeText(context, parseTeacherApiError(res), Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                Toast.makeText(
                    context,
                    "Export failed: ${e.localizedMessage ?: "Check connection"}",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                isExportingXlsx = false
            }
        }
    }

    suspend fun refreshUnfinalizedStatus(): TeacherSessionDto? {
        return try {
            val curRes = ApiClient.service.getTeacherCurrentSession(token)
            if (curRes.isSuccessful && curRes.body()?.success == true) {
                val s = curRes.body()!!.session
                unfinalizedCurrentSession = if (s != null && (s.status == "active" || s.status == "reviewing")) {
                    TeacherHistoryItemDto(
                        id = s.id,
                        course = s.courseId,
                        semester = s.semester,
                        division = s.division,
                        period = s.period,
                        status = s.status,
                        startTime = s.startTime,
                        endTime = s.endTime
                    )
                } else {
                    null
                }
                s
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun fetchHomeAndUnfinalized(): TeacherSessionDto? {
        return withChildScope {
            val coursesDeferred = async {
                try { ApiClient.service.getTeacherCourses(token) } catch (_: Exception) { null }
            }
            val currentDeferred = async { refreshUnfinalizedStatus() }

            val cRes = coursesDeferred.await()
            if (cRes != null && cRes.isSuccessful && cRes.body()?.success == true) {
                courses = cRes.body()!!.courses
            }
            currentDeferred.await()
        }
    }

    fun loadHomeData() {
        isLoadingHome = true
        coroutineScope.launch {
            try {
                fetchHomeAndUnfinalized()
            } finally {
                isLoadingHome = false
            }
        }
    }

    // Initial Load & Ongoing Session Resume (single parallel round-trip)
    LaunchedEffect(Unit) {
        isLoadingHome = true
        try {
            val s = fetchHomeAndUnfinalized()
            if (s != null) {
                activeSessionId = s.id
                division = s.division
                if (s.status == "active") {
                    sessionRemainingSeconds = computeRemainingSeconds(s.startTime, s.durationSeconds)
                    viewMode = TeacherViewMode.BROADCASTING
                    refreshSessionDetails(s.id)
                } else if (s.status == "reviewing") {
                    viewMode = TeacherViewMode.WRAP_UP
                    refreshSessionDetails(s.id)
                }
            }
        } catch (_: Exception) {
        } finally {
            isLoadingHome = false
            isCheckingCurrentSession = false
        }
    }

    // Poll live session stats during BROADCASTING and WRAP_UP
    LaunchedEffect(activeSessionId, viewMode) {
        val sId = activeSessionId ?: return@LaunchedEffect
        if (viewMode != TeacherViewMode.BROADCASTING && viewMode != TeacherViewMode.WRAP_UP) return@LaunchedEffect
        while (activeSessionId == sId && (viewMode == TeacherViewMode.BROADCASTING || viewMode == TeacherViewMode.WRAP_UP)) {
            refreshSessionDetails(sId)
            delay(2000)
        }
    }

    // Countdown timer during BROADCASTING -> transitions to WRAP_UP (keyed on viewMode + activeSessionId to prevent per-tick drift)
    LaunchedEffect(viewMode, activeSessionId) {
        if (viewMode != TeacherViewMode.BROADCASTING) return@LaunchedEffect
        while (viewMode == TeacherViewMode.BROADCASTING && sessionRemainingSeconds > 0) {
            delay(1000)
            sessionRemainingSeconds--
        }
        if (viewMode == TeacherViewMode.BROADCASTING && sessionRemainingSeconds <= 0) {
            transmitter.stop()
            currentToken = ""
            val sId = activeSessionId
            viewMode = TeacherViewMode.WRAP_UP
            if (sId != null) {
                try {
                    ApiClient.service.stopBroadcast(token, sId)
                    refreshSessionDetails(sId)
                } catch (_: Exception) {}
            }
            Toast.makeText(context, "Time up! Review absentees and tap OK to save.", Toast.LENGTH_LONG).show()
        }
    }

    fun handleStopBroadcastEarly() {
        transmitter.stop()
        currentToken = ""
        val sId = activeSessionId
        viewMode = TeacherViewMode.WRAP_UP
        if (sId != null) {
            coroutineScope.launch {
                try {
                    ApiClient.service.stopBroadcast(token, sId)
                    refreshSessionDetails(sId)
                } catch (_: Exception) {}
            }
        }
    }

    fun handleFinalizeSession() {
        val sId = activeSessionId ?: return
        if (reviewsQueue.isNotEmpty()) {
            Toast.makeText(
                context,
                "Please approve or reject ${reviewsQueue.size} pending selfie(s) first.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        isFinalizing = true
        coroutineScope.launch {
            try {
                val res = ApiClient.service.closeSession(token, sId)
                if (res.isSuccessful && res.body()?.success == true) {
                    Toast.makeText(context, "Class finalized and saved.", Toast.LENGTH_SHORT).show()
                    transmitter.stop()
                    activeSessionId = null
                    activeSessionInfo = null
                    currentToken = ""
                    viewMode = TeacherViewMode.HOME
                    loadHomeData()
                } else {
                    Toast.makeText(context, parseTeacherApiError(res), Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
            } finally {
                isFinalizing = false
            }
        }
    }

    fun handleReviewDecision(item: ReviewItemDto, decision: String) {
        val sId = activeSessionId ?: return
        if (isSubmittingReview) return
        isSubmittingReview = true
        coroutineScope.launch {
            try {
                val res = ApiClient.service.submitReviewDecision(
                    token,
                    item.attendanceId,
                    ReviewDecisionRequest(decision = decision)
                )
                if (res.isSuccessful && res.body()?.success == true) {
                    Toast.makeText(
                        context,
                        "${item.student.name} ${if (decision == "approved") "approved" else "rejected"}.",
                        Toast.LENGTH_SHORT
                    ).show()
                    refreshSessionDetails(sId)
                }
            } catch (e: Exception) {
                Toast.makeText(context, "Review failed: ${e.message}", Toast.LENGTH_SHORT).show()
            } finally {
                isSubmittingReview = false
            }
        }
    }

    fun openHistorySession(item: TeacherHistoryItemDto) {
        activeSessionId = item.id
        division = item.division
        viewMode = when (item.status) {
            "active" -> TeacherViewMode.BROADCASTING
            "reviewing" -> TeacherViewMode.WRAP_UP
            else -> TeacherViewMode.HISTORY_EDIT
        }
        coroutineScope.launch { refreshSessionDetails(item.id) }
    }

    fun exitHistoryEdit() {
        activeSessionId = null
        activeSessionInfo = null
        viewMode = TeacherViewMode.HOME
        homeTab = TeacherHomeTab.HISTORY
        loadHomeData()
        if (hasSearchedHistory) {
            searchPastClasses()
        }
    }

    val shouldHandleBack = exportedReportInfo != null ||
        showHistoryDatePicker ||
        logoutDecision != null ||
        showStopConfirmDialog ||
        manualTarget != null ||
        viewMode != TeacherViewMode.HOME ||
        homeTab != TeacherHomeTab.SUBJECTS ||
        selectedCourse != null

    BackHandler(enabled = shouldHandleBack) {
        when {
            exportedReportInfo != null -> exportedReportInfo = null
            showHistoryDatePicker -> showHistoryDatePicker = false
            logoutDecision != null -> logoutDecision = null
            showStopConfirmDialog -> showStopConfirmDialog = false
            manualTarget != null -> if (!isSubmittingManual) manualTarget = null
            viewMode == TeacherViewMode.HISTORY_EDIT -> exitHistoryEdit()
            viewMode == TeacherViewMode.BROADCASTING -> {
                showStopConfirmDialog = true
            }
            viewMode == TeacherViewMode.WRAP_UP -> {
                activeSessionId = null
                activeSessionInfo = null
                viewMode = TeacherViewMode.HOME
                homeTab = TeacherHomeTab.HISTORY
                loadHomeData()
                Toast.makeText(context, "Left in Past Classes (Needs Finalize).", Toast.LENGTH_SHORT).show()
            }
            homeTab == TeacherHomeTab.HISTORY -> homeTab = TeacherHomeTab.SUBJECTS
            selectedCourse != null -> selectedCourse = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(BackgroundTop, BackgroundMid, BackgroundBottom)))
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .background(DustyPurple.copy(alpha = 0.28f), RoundedCornerShape(10.dp))
                                    .border(1.dp, DustyPurpleSoft.copy(alpha = 0.55f), RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Cast, contentDescription = null, tint = AccentGold, modifier = Modifier.size(20.dp))
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text("GAMS Faculty", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                                Text(
                                    text = "${sessionManager.getUserName() ?: "Teacher"} · Sem ${courses.firstOrNull()?.semester ?: sessionManager.getSemester()}",
                                    fontSize = 12.sp,
                                    color = TextSecondary
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = {
                            val pendingClass = unfinalizedCurrentSession ?: historySessions.firstOrNull {
                                it.status == "reviewing" || it.status == "active"
                            }
                            logoutDecision = evaluateTeacherLogout(
                                TeacherLogoutCheckInput(
                                    isLoadingHome = isLoadingHome,
                                    isCheckingCurrentSession = isCheckingCurrentSession,
                                    isStarting = isStarting,
                                    isFinalizing = isFinalizing,
                                    isSubmittingManual = isSubmittingManual,
                                    isSubmittingReview = isSubmittingReview,
                                    viewMode = viewMode,
                                    activeSessionId = activeSessionId,
                                    activeSessionCode = activeSessionInfo?.course?.code ?: selectedCourse?.code,
                                    activeDivision = division,
                                    pendingReviewsCount = reviewsQueue.size,
                                    unfinalizedHistorySession = pendingClass,
                                    teacherName = sessionManager.getUserName() ?: "Teacher"
                                )
                            )
                        }) {
                            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Logout", tint = TextSecondary)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = BackgroundTop.copy(alpha = 0.85f))
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                when (viewMode) {
                    TeacherViewMode.HOME -> {
                        // Top Tab Switcher: Subjects vs History
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .background(SegmentTrack, RoundedCornerShape(12.dp))
                                .padding(4.dp)
                        ) {
                            listOf(
                                TeacherHomeTab.SUBJECTS to "My Subjects",
                                TeacherHomeTab.HISTORY to "Past Classes"
                            ).forEach { (tab, label) ->
                                val active = homeTab == tab
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .background(
                                            if (active) SegmentActive else Color.Transparent,
                                            RoundedCornerShape(9.dp)
                                        )
                                        .clickable {
                                            homeTab = tab
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 13.5.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                        color = if (active) TextPrimary else TextMuted
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        if (isLoadingHome) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = BrandBlue)
                            }
                        } else if (homeTab == TeacherHomeTab.SUBJECTS) {
                            // SUBJECTS TAB (Option B)
                            if (courses.isEmpty()) {
                                EmptyStateBox(
                                    icon = Icons.AutoMirrored.Filled.MenuBook,
                                    title = "No Subjects Assigned",
                                    subtitle = "Contact admin to assign your 7th semester subjects."
                                )
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    item {
                                        Text(
                                            text = "SEMESTER ${courses.firstOrNull()?.semester ?: sessionManager.getSemester()} SUBJECTS",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = TextSecondary,
                                            letterSpacing = 0.8.sp
                                        )
                                    }

                                    items(courses, key = { it.id }) { course ->
                                        val isSelected = selectedCourse?.id == course.id
                                        Card(
                                            shape = RoundedCornerShape(16.dp),
                                            colors = CardDefaults.cardColors(containerColor = CardSurface),
                                            border = BorderStroke(
                                                if (isSelected) 1.5.dp else 1.dp,
                                                if (isSelected) BrandBlue else CardBorder
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    selectedCourse = if (isSelected) null else course
                                                    division = course.divisions.firstOrNull() ?: "A"
                                                }
                                        ) {
                                            Column(modifier = Modifier.padding(16.dp)) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                            Surface(
                                                                shape = RoundedCornerShape(6.dp),
                                                                color = BrandBlue.copy(alpha = 0.16f)
                                                            ) {
                                                                Text(
                                                                    text = course.code,
                                                                    fontSize = 11.5.sp,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = BrandAccent,
                                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                                )
                                                            }
                                                            Spacer(modifier = Modifier.width(8.dp))
                                                            Text(
                                                                text = "Sem ${course.semester} · ${course.enrolledCount} students",
                                                                fontSize = 12.sp,
                                                                color = TextSecondary
                                                            )
                                                        }
                                                        Spacer(modifier = Modifier.height(6.dp))
                                                        Text(
                                                            text = course.name,
                                                            fontSize = 15.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = TextPrimary
                                                        )
                                                    }
                                                    Icon(
                                                        imageVector = if (isSelected) Icons.Default.ExpandLess else Icons.AutoMirrored.Filled.ArrowForward,
                                                        contentDescription = null,
                                                        tint = if (isSelected) BrandAccent else TextMuted
                                                    )
                                                }

                                                val assigned = course.totalAssignedSessions
                                                val taken = course.sessionsTaken ?: 0
                                                val remaining = course.sessionsRemaining ?: if (assigned != null) (assigned - taken).coerceAtLeast(0) else null

                                                if (assigned != null && assigned > 0 && remaining != null) {
                                                    val quotaRatio = (taken.toFloat() / assigned.toFloat()).coerceIn(0f, 1f)
                                                    val statusColor = when {
                                                        remaining <= 0 -> ErrorRed
                                                        remaining <= 5 -> AccentGold
                                                        else -> DustyPurpleSoft
                                                    }

                                                    Spacer(modifier = Modifier.height(10.dp))
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(
                                                            text = "Sessions: $taken / $assigned taken",
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            color = TextSecondary
                                                        )
                                                        Surface(
                                                            shape = RoundedCornerShape(6.dp),
                                                            color = statusColor.copy(alpha = 0.14f)
                                                        ) {
                                                            Text(
                                                                text = if (remaining > 0) "$remaining left" else "Limit reached",
                                                                fontSize = 11.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                color = statusColor,
                                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                            )
                                                        }
                                                    }
                                                    Spacer(modifier = Modifier.height(6.dp))
                                                    LinearProgressIndicator(
                                                        progress = { quotaRatio },
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(5.dp)
                                                            .clip(RoundedCornerShape(4.dp)),
                                                        color = statusColor,
                                                        trackColor = SegmentTrack
                                                    )
                                                }

                                                if (isSelected) {
                                                    val hasRemainingQuota = remaining == null || remaining > 0
                                                    Spacer(modifier = Modifier.height(14.dp))
                                                    HorizontalDivider(color = CardBorder)
                                                    Spacer(modifier = Modifier.height(14.dp))

                                                    // Division Chips
                                                    Text("Division", fontSize = 12.sp, color = TextSecondary)
                                                    Spacer(modifier = Modifier.height(6.dp))
                                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        course.divisions.forEach { div ->
                                                            SelectableChip(
                                                                label = "Div $div",
                                                                selected = division == div,
                                                                onClick = { division = div },
                                                                modifier = Modifier.weight(1f)
                                                            )
                                                        }
                                                    }

                                                    Spacer(modifier = Modifier.height(12.dp))

                                                    // Duration Chips
                                                    Text("Ultrasonic Broadcast Duration", fontSize = 12.sp, color = TextSecondary)
                                                    Spacer(modifier = Modifier.height(6.dp))
                                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        listOf(60 to "1m", 120 to "2m", 180 to "3m", 300 to "5m").forEach { (secs, label) ->
                                                            SelectableChip(
                                                                label = label,
                                                                selected = chosenDurationSeconds == secs,
                                                                onClick = { chosenDurationSeconds = secs },
                                                                modifier = Modifier.weight(1f)
                                                            )
                                                        }
                                                    }

                                                    if (!hasRemainingQuota) {
                                                        Spacer(modifier = Modifier.height(12.dp))
                                                        Text(
                                                            text = "All $assigned assigned sessions for ${course.code} have been taken.",
                                                            fontSize = 12.sp,
                                                            color = ErrorRed,
                                                            fontWeight = FontWeight.Medium
                                                        )
                                                    }

                                                    Spacer(modifier = Modifier.height(16.dp))

                                                    Button(
                                                        onClick = {
                                                            isStarting = true
                                                            coroutineScope.launch {
                                                                try {
                                                                    val res = ApiClient.service.startSession(
                                                                        token,
                                                                        StartSessionRequest(
                                                                            courseId = course.id,
                                                                            division = division,
                                                                            durationSeconds = chosenDurationSeconds
                                                                        )
                                                                    )
                                                                    if (res.isSuccessful && res.body()?.success == true) {
                                                                        val body = res.body()!!
                                                                        activeSessionId = body.session?.id
                                                                        activeSessionInfo = SessionInfoDto(
                                                                            id = body.session?.id ?: "",
                                                                            course = course,
                                                                            semester = course.semester,
                                                                            division = division,
                                                                            period = 1,
                                                                            durationSeconds = chosenDurationSeconds,
                                                                            startTime = body.session?.startTime ?: "",
                                                                            status = "active"
                                                                        )
                                                                        presentList = emptyList()
                                                                        reviewList = emptyList()
                                                                        absentList = emptyList()
                                                                        reviewsQueue = emptyList()
                                                                        currentToken = body.currentToken ?: ""
                                                                        showTokenDebug = false
                                                                        sessionRemainingSeconds = chosenDurationSeconds
                                                                        liveSubTab = LiveSubTab.REMAINING
                                                                        viewMode = TeacherViewMode.BROADCASTING
                                                                        loadHomeData()
                                                                        if (currentToken.isNotEmpty()) {
                                                                            transmitter.start(currentToken, coroutineScope)
                                                                        }
                                                                    } else {
                                                                        Toast.makeText(context, parseTeacherApiError(res), Toast.LENGTH_LONG).show()
                                                                    }
                                                                } catch (e: Exception) {
                                                                    Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
                                                                } finally {
                                                                    isStarting = false
                                                                }
                                                            }
                                                        },
                                                        enabled = !isStarting && hasRemainingQuota,
                                                        shape = RoundedCornerShape(14.dp),
                                                        colors = ButtonDefaults.buttonColors(
                                                            containerColor = AccentGold,
                                                            disabledContainerColor = ButtonPrimaryDisabled
                                                        ),
                                                        modifier = Modifier.fillMaxWidth().height(48.dp)
                                                    ) {
                                                        if (isStarting) {
                                                            CircularProgressIndicator(color = TextPrimary, modifier = Modifier.size(20.dp))
                                                        } else {
                                                            val ctaColor = if (hasRemainingQuota) OnGold else TextSecondary
                                                            Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, tint = ctaColor)
                                                            Spacer(modifier = Modifier.width(8.dp))
                                                            Text(
                                                                text = "Start Class (${course.code} · Div $division)",
                                                                fontWeight = FontWeight.Bold,
                                                                color = ctaColor
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            // HISTORY TAB (Filter by Subject, Division, Date -> Search on demand)
                            val selectedFilterCourse = courses.firstOrNull { it.id == historyCourseFilterId }
                            val availableDivisions = remember(courses, historyCourseFilterId) {
                                val src = if (selectedFilterCourse != null) listOf(selectedFilterCourse) else courses
                                src.flatMap { it.divisions }
                                    .map { it.trim().uppercase() }
                                    .filter { it.isNotEmpty() }
                                    .distinct()
                                    .ifEmpty { listOf("A") }
                            }
                            val todayIso = remember { localDateOffsetIso(0) }
                            val yesterdayIso = remember { localDateOffsetIso(-1) }
                            val thisMonthIso = remember { currentMonthIso() }
                            val hasAnyDateFilter = historyDateFilter != null ||
                                historyMonthFilter != null ||
                                (historyStartDateFilter != null && historyEndDateFilter != null)
                            val hasAnyFilter = historyCourseFilterId != null || historyDivisionFilter != null || hasAnyDateFilter

                            Column(modifier = Modifier.fillMaxSize()) {
                                // Compact Filter Panel
                                Card(
                                    shape = RoundedCornerShape(16.dp),
                                    colors = CardDefaults.cardColors(containerColor = CardSurface),
                                    border = BorderStroke(1.dp, CardBorder),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        // 1. Subject Filter
                                        Text("Subject", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = TextSecondary)
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            FilterCategoryChip(
                                                label = "All",
                                                selected = historyCourseFilterId == null,
                                                onClick = { historyCourseFilterId = null }
                                            )
                                            courses.forEach { c ->
                                                FilterCategoryChip(
                                                    label = c.code,
                                                    selected = historyCourseFilterId == c.id,
                                                    onClick = {
                                                        historyCourseFilterId = c.id
                                                        val validDivs = c.divisions.map { it.trim().uppercase() }
                                                        if (historyDivisionFilter != null && !validDivs.contains(historyDivisionFilter)) {
                                                            historyDivisionFilter = null
                                                        }
                                                    }
                                                )
                                            }
                                        }

                                        Spacer(modifier = Modifier.height(10.dp))

                                        // 2. Division Filter
                                        Text("Division", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = TextSecondary)
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            FilterCategoryChip(
                                                label = "All",
                                                selected = historyDivisionFilter == null,
                                                onClick = { historyDivisionFilter = null }
                                            )
                                            availableDivisions.forEach { div ->
                                                FilterCategoryChip(
                                                    label = "Div $div",
                                                    selected = historyDivisionFilter == div,
                                                    onClick = { historyDivisionFilter = div }
                                                )
                                            }
                                        }

                                        Spacer(modifier = Modifier.height(10.dp))

                                        // 3. Date / Month / Range Filter
                                        Text("Date / Period", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = TextSecondary)
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            FilterCategoryChip(
                                                label = "Any Date",
                                                selected = !hasAnyDateFilter,
                                                onClick = {
                                                    historyDateFilter = null
                                                    historyMonthFilter = null
                                                    historyStartDateFilter = null
                                                    historyEndDateFilter = null
                                                }
                                            )
                                            FilterCategoryChip(
                                                label = "Today",
                                                selected = historyDateFilter == todayIso,
                                                onClick = {
                                                    historyDateFilter = todayIso
                                                    historyMonthFilter = null
                                                    historyStartDateFilter = null
                                                    historyEndDateFilter = null
                                                }
                                            )
                                            FilterCategoryChip(
                                                label = "Yesterday",
                                                selected = historyDateFilter == yesterdayIso,
                                                onClick = {
                                                    historyDateFilter = yesterdayIso
                                                    historyMonthFilter = null
                                                    historyStartDateFilter = null
                                                    historyEndDateFilter = null
                                                }
                                            )
                                            val isCustomDate = historyDateFilter != null && historyDateFilter != todayIso && historyDateFilter != yesterdayIso
                                            FilterCategoryChip(
                                                label = if (isCustomDate) formatDateChipLabel(historyDateFilter!!) else "Pick Date",
                                                selected = isCustomDate,
                                                onClick = { showHistoryDatePicker = true }
                                            )
                                            FilterCategoryChip(
                                                label = "This Month",
                                                selected = historyMonthFilter == thisMonthIso,
                                                onClick = {
                                                    historyMonthFilter = thisMonthIso
                                                    historyDateFilter = null
                                                    historyStartDateFilter = null
                                                    historyEndDateFilter = null
                                                }
                                            )
                                            val isCustomMonth = historyMonthFilter != null && historyMonthFilter != thisMonthIso
                                            FilterCategoryChip(
                                                label = if (isCustomMonth) formatMonthChipLabel(historyMonthFilter!!) else "Pick Month",
                                                selected = isCustomMonth,
                                                onClick = { showHistoryMonthPicker = true }
                                            )
                                            val isRangeActive = historyStartDateFilter != null && historyEndDateFilter != null
                                            FilterCategoryChip(
                                                label = if (isRangeActive) {
                                                    formatRangeChipLabel(historyStartDateFilter!!, historyEndDateFilter!!)
                                                } else {
                                                    "Date Range"
                                                },
                                                selected = isRangeActive,
                                                onClick = { showHistoryRangePicker = true }
                                            )
                                        }

                                        Spacer(modifier = Modifier.height(12.dp))

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            if (hasAnyFilter || hasSearchedHistory) {
                                                OutlinedButton(
                                                    onClick = {
                                                        historyCourseFilterId = null
                                                        historyDivisionFilter = null
                                                        historyDateFilter = null
                                                        historyMonthFilter = null
                                                        historyStartDateFilter = null
                                                        historyEndDateFilter = null
                                                        historySessions = emptyList()
                                                        hasSearchedHistory = false
                                                        historySearchError = null
                                                    },
                                                    enabled = !isSearchingHistory,
                                                    shape = RoundedCornerShape(12.dp),
                                                    border = BorderStroke(1.dp, InputBorder),
                                                    modifier = Modifier.height(44.dp)
                                                ) {
                                                    Text("Clear", color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                                }
                                            }
                                            Button(
                                                onClick = { searchPastClasses() },
                                                enabled = !isSearchingHistory && !isExportingXlsx,
                                                shape = RoundedCornerShape(12.dp),
                                                colors = ButtonDefaults.buttonColors(containerColor = ButtonPrimary),
                                                modifier = Modifier.weight(1f).height(44.dp)
                                            ) {
                                                if (isSearchingHistory) {
                                                    CircularProgressIndicator(color = TextPrimary, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                                } else {
                                                    Icon(Icons.Default.Search, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(18.dp))
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text("Search Classes", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                                                }
                                            }
                                        }

                                        Spacer(modifier = Modifier.height(8.dp))

                                        OutlinedButton(
                                            onClick = { exportPastClassesXlsx() },
                                            enabled = !isExportingXlsx && !isSearchingHistory,
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(1.dp, AccentGold.copy(alpha = 0.7f)),
                                            modifier = Modifier.fillMaxWidth().height(42.dp)
                                        ) {
                                            if (isExportingXlsx) {
                                                CircularProgressIndicator(color = AccentGold, strokeWidth = 2.dp, modifier = Modifier.size(17.dp))
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text("Generating XLSX...", color = AccentGold, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                            } else {
                                                Icon(Icons.Default.Download, contentDescription = null, tint = AccentGold, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Download XLSX (Current Filter)", color = AccentGold, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                            }
                                        }
                                    }
                                }

                                // Surface any unfinalized session immediately even before searching
                                unfinalizedCurrentSession?.let { pending ->
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = AccentGold.copy(alpha = 0.14f),
                                        border = BorderStroke(1.dp, AccentGold.copy(alpha = 0.5f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { openHistorySession(pending) }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "Unfinalized: ${pending.course?.code ?: "Session"} · Div ${pending.division}",
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = AccentGold
                                                )
                                                Text(
                                                    text = "Tap to review & finalize before logging out",
                                                    fontSize = 11.5.sp,
                                                    color = TextSecondary
                                                )
                                            }
                                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = AccentGold, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                    when {
                                        isSearchingHistory -> {
                                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                CircularProgressIndicator(color = BrandBlue)
                                            }
                                        }
                                        historySearchError != null -> {
                                            EmptyStateBox(
                                                icon = Icons.Default.ErrorOutline,
                                                title = "Could Not Load Classes",
                                                subtitle = historySearchError!!,
                                                tint = ErrorRed
                                            )
                                        }
                                        !hasSearchedHistory -> {
                                            EmptyStateBox(
                                                icon = Icons.Default.FilterList,
                                                title = "Search Past Classes",
                                                subtitle = "Select Subject, Division, or Date above and tap Search Classes to load attendance."
                                            )
                                        }
                                        historySessions.isEmpty() -> {
                                            EmptyStateBox(
                                                icon = Icons.Default.History,
                                                title = "No Matching Classes",
                                                subtitle = "Try changing your Subject, Division, or Date filter."
                                            )
                                        }
                                        else -> {
                                            LazyColumn(
                                                modifier = Modifier.fillMaxSize(),
                                                verticalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                items(historySessions, key = { it.id }) { item ->
                                                    Card(
                                                        shape = RoundedCornerShape(16.dp),
                                                        colors = CardDefaults.cardColors(containerColor = CardSurface),
                                                        border = BorderStroke(1.dp, CardBorder),
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clickable { openHistorySession(item) }
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.padding(16.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.SpaceBetween
                                                        ) {
                                                            Column(modifier = Modifier.weight(1f)) {
                                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                                    Text(
                                                                        text = item.course?.code ?: "Course",
                                                                        fontWeight = FontWeight.Bold,
                                                                        fontSize = 14.5.sp,
                                                                        color = BrandAccent
                                                                    )
                                                                    Spacer(modifier = Modifier.width(8.dp))
                                                                    Text(
                                                                        text = "Div ${item.division}",
                                                                        fontSize = 12.5.sp,
                                                                        color = TextPrimary
                                                                    )
                                                                }
                                                                Spacer(modifier = Modifier.height(3.dp))
                                                                Text(
                                                                    text = item.course?.name ?: "",
                                                                    fontSize = 13.sp,
                                                                    color = TextSecondary,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis
                                                                )
                                                                Spacer(modifier = Modifier.height(4.dp))
                                                                Text(
                                                                    text = formatIsoDate(item.startTime),
                                                                    fontSize = 11.5.sp,
                                                                    color = TextMuted
                                                                )
                                                            }

                                                            Column(horizontalAlignment = Alignment.End) {
                                                                Surface(
                                                                    shape = RoundedCornerShape(8.dp),
                                                                    color = SuccessGreen.copy(alpha = 0.14f)
                                                                ) {
                                                                    Text(
                                                                        text = "${item.presentCount}/${item.totalCount} Present",
                                                                        fontSize = 12.sp,
                                                                        fontWeight = FontWeight.Bold,
                                                                        color = SuccessGreen,
                                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                                    )
                                                                }
                                                                if (item.status == "reviewing") {
                                                                    Spacer(modifier = Modifier.height(4.dp))
                                                                    Text("Needs Finalize", fontSize = 11.sp, color = AccentGold, fontWeight = FontWeight.SemiBold)
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    TeacherViewMode.BROADCASTING -> {
                        // Top Broadcast Status Card
                        Card(
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = CardSurface),
                            border = BorderStroke(1.dp, BrandBlue.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                val pulse = rememberInfiniteTransition(label = "pulse")
                                val dotScale by pulse.animateFloat(
                                    initialValue = 0.85f,
                                    targetValue = 1.25f,
                                    animationSpec = infiniteRepeatable(
                                        animation = tween(1000, easing = FastOutSlowInEasing),
                                        repeatMode = RepeatMode.Reverse
                                    ),
                                    label = "dot"
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .size((11 * dotScale).dp)
                                                .background(SuccessGreen, CircleShape)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "${activeSessionInfo?.course?.code ?: ""} · Div $division",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                            color = TextPrimary
                                        )
                                    }

                                    val mins = sessionRemainingSeconds / 60
                                    val secs = sessionRemainingSeconds % 60
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = SegmentTrack,
                                        border = BorderStroke(1.dp, InputBorder)
                                    ) {
                                        Text(
                                            text = "%02d:%02d".format(mins, secs),
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = if (sessionRemainingSeconds <= 15) ErrorRed else AccentGold,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        text = if (showTokenDebug) (currentToken.ifEmpty { "INITIALIZING..." }) else "••••••••",
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = TextPrimary,
                                        letterSpacing = 4.sp
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    IconButton(
                                        onClick = { showTokenDebug = !showTokenDebug },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (showTokenDebug) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = if (showTokenDebug) "Hide token" else "Show token",
                                            tint = TextMuted,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "Encrypted 18.0–19.5 kHz signal rotates in ${tokenRotatingRemainingSecs}s",
                                    fontSize = 11.5.sp,
                                    color = TextSecondary
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceEvenly
                                ) {
                                    MetricPill("Present", presentList.size, SuccessGreen)
                                    MetricPill("Review", reviewsQueue.size, AccentGold)
                                    MetricPill("Remaining", absentList.size, ErrorRed)
                                }

                                Spacer(modifier = Modifier.height(12.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { sessionRemainingSeconds += 30 },
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, InputBorder),
                                        modifier = Modifier.weight(1f).height(40.dp)
                                    ) {
                                        Text("+30s", color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    Button(
                                        onClick = { handleStopBroadcastEarly() },
                                        colors = ButtonDefaults.buttonColors(containerColor = ErrorRed),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(2f).height(40.dp)
                                    ) {
                                        Icon(Icons.Default.Stop, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Stop Broadcast", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // Live Sub-Tabs: Remaining | Review Queue | Present
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(SegmentTrack, RoundedCornerShape(10.dp))
                                .padding(3.dp)
                        ) {
                            listOf(
                                Triple(LiveSubTab.REMAINING, "Remaining (${absentList.size})", ErrorRed),
                                Triple(LiveSubTab.REVIEW, "Review (${reviewsQueue.size})", AccentGold),
                                Triple(LiveSubTab.PRESENT, "Present (${presentList.size})", SuccessGreen)
                            ).forEach { (tab, title, tint) ->
                                val active = liveSubTab == tab
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .background(if (active) SegmentActive else Color.Transparent, RoundedCornerShape(8.dp))
                                        .clickable { liveSubTab = tab }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = title,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                        color = if (active) tint else TextMuted
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            when (liveSubTab) {
                                LiveSubTab.REMAINING -> {
                                    if (absentList.isEmpty()) {
                                        EmptyStateBox(Icons.Default.CheckCircle, "All Checked In", "Every enrolled student has submitted.", SuccessGreen)
                                    } else {
                                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            items(absentList, key = { it.id }) { st ->
                                                RosterActionCard(
                                                    student = st,
                                                    isPresent = false,
                                                    actionLabel = "Mark Present",
                                                    onActionClick = {
                                                        manualReason = "Microphone failed to decode tone"
                                                        manualTarget = st to "manual"
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                                LiveSubTab.REVIEW -> {
                                    if (reviewsQueue.isEmpty()) {
                                        EmptyStateBox(Icons.Default.VerifiedUser, "Review Queue Empty", "Low-confidence selfies appear here.", BrandAccent)
                                    } else {
                                        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            items(reviewsQueue, key = { it.attendanceId }) { item ->
                                                ReviewQueueCard(
                                                    item = item,
                                                    onApprove = { handleReviewDecision(item, "approved") },
                                                    onReject = { handleReviewDecision(item, "rejected") }
                                                )
                                            }
                                        }
                                    }
                                }
                                LiveSubTab.PRESENT -> {
                                    if (presentList.isEmpty()) {
                                        EmptyStateBox(Icons.Default.Schedule, "Waiting for Check-ins", "Verified students will appear here live.", TextSecondary)
                                    } else {
                                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            items(presentList, key = { it.id }) { st ->
                                                RosterActionCard(
                                                    student = st,
                                                    isPresent = true,
                                                    actionLabel = null,
                                                    onActionClick = {}
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    TeacherViewMode.WRAP_UP -> {
                        // Broadcast ended -> teacher reviews absentees & overrides -> clicks OK to finalize
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = CardSurface),
                            border = BorderStroke(1.2.dp, AccentGold.copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Broadcast Ended · Review & Override",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        color = AccentGold
                                    )
                                    Text(
                                        text = "${presentList.size}/${presentList.size + absentList.size + reviewList.size} Present",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = TextPrimary
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Manually mark any student who couldn't decode audio, resolve flagged selfies, then tap OK to save.",
                                    fontSize = 12.sp,
                                    color = TextSecondary
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (reviewsQueue.isNotEmpty()) {
                                item {
                                    Text(
                                        text = "NEEDS PHOTO REVIEW (${reviewsQueue.size})",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = AccentGold
                                    )
                                }
                                items(reviewsQueue, key = { "wrap_rev_" + it.attendanceId }) { item ->
                                    ReviewQueueCard(
                                        item = item,
                                        onApprove = { handleReviewDecision(item, "approved") },
                                        onReject = { handleReviewDecision(item, "rejected") }
                                    )
                                }
                            }

                            item {
                                Text(
                                    text = "ABSENT / NOT CHECKED IN (${absentList.size})",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = ErrorRed
                                )
                            }

                            if (absentList.isEmpty()) {
                                item {
                                    Text("No absentees remaining.", fontSize = 13.sp, color = SuccessGreen, modifier = Modifier.padding(vertical = 8.dp))
                                }
                            } else {
                                items(absentList, key = { "wrap_abs_" + it.id }) { st ->
                                    RosterActionCard(
                                        student = st,
                                        isPresent = false,
                                        actionLabel = "Mark Present",
                                        onActionClick = {
                                            manualReason = "Microphone failed to decode tone"
                                            manualTarget = st to "manual"
                                        }
                                    )
                                }
                            }

                            item {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = CardSurface,
                                    border = BorderStroke(1.dp, CardBorder),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { showPresentInWrapUp = !showPresentInWrapUp }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "Marked Present (${presentList.size})",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = SuccessGreen
                                        )
                                        Icon(
                                            imageVector = if (showPresentInWrapUp) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                            contentDescription = null,
                                            tint = TextSecondary
                                        )
                                    }
                                }
                            }

                            if (showPresentInWrapUp) {
                                items(presentList, key = { "wrap_pres_" + it.id }) { st ->
                                    RosterActionCard(
                                        student = st,
                                        isPresent = true,
                                        actionLabel = "Mark Absent",
                                        onActionClick = {
                                            manualReason = "Corrected during wrap-up"
                                            manualTarget = st to "absent"
                                        }
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Button(
                            onClick = { handleFinalizeSession() },
                            enabled = !isFinalizing,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AccentGold,
                                disabledContainerColor = ButtonPrimaryDisabled
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().height(50.dp)
                        ) {
                            if (isFinalizing) {
                                CircularProgressIndicator(color = TextPrimary, modifier = Modifier.size(20.dp))
                            } else {
                                Icon(Icons.Default.DoneAll, contentDescription = null, tint = OnGold)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("OK · Finalize & Save Class", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = OnGold)
                            }
                        }
                    }

                    TeacherViewMode.HISTORY_EDIT -> {
                        // Teacher reopened a closed session later to inspect or manually edit any student
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { exitHistoryEdit() }) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
                                }
                                Column {
                                    Text(
                                        text = "${activeSessionInfo?.course?.code ?: "Session"} · Div $division",
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = TextPrimary
                                    )
                                    Text(
                                        text = formatIsoDate(activeSessionInfo?.startTime),
                                        fontSize = 12.sp,
                                        color = TextSecondary
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = SuccessGreen.copy(alpha = 0.15f)
                            ) {
                                Text(
                                    text = "${presentList.size}/${presentList.size + absentList.size} Present",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SuccessGreen,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (reviewsQueue.isNotEmpty()) {
                                item {
                                    Text("PENDING REVIEWS (${reviewsQueue.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AccentGold)
                                }
                                items(reviewsQueue, key = { "hist_rev_" + it.attendanceId }) { item ->
                                    ReviewQueueCard(
                                        item = item,
                                        onApprove = { handleReviewDecision(item, "approved") },
                                        onReject = { handleReviewDecision(item, "rejected") }
                                    )
                                }
                            }

                            if (absentList.isNotEmpty()) {
                                item {
                                    Text("ABSENT (${absentList.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ErrorRed)
                                }
                                items(absentList, key = { "hist_abs_" + it.id }) { st ->
                                    RosterActionCard(
                                        student = st,
                                        isPresent = false,
                                        actionLabel = "Mark Present",
                                        onActionClick = {
                                            manualReason = "Post-class teacher edit"
                                            manualTarget = st to "manual"
                                        }
                                    )
                                }
                            }

                            if (presentList.isNotEmpty()) {
                                item {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text("PRESENT (${presentList.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = SuccessGreen)
                                }
                                items(presentList, key = { "hist_pres_" + it.id }) { st ->
                                    RosterActionCard(
                                        student = st,
                                        isPresent = true,
                                        actionLabel = "Mark Absent",
                                        onActionClick = {
                                            manualReason = "Post-class correction"
                                            manualTarget = st to "absent"
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Shared Manual Override / Edit Dialog
        manualTarget?.let { (student, targetStatus) ->
            val markingPresent = targetStatus == "manual"
            AlertDialog(
                onDismissRequest = { if (!isSubmittingManual) manualTarget = null },
                containerColor = CardSurface,
                shape = RoundedCornerShape(20.dp),
                title = {
                    Column {
                        Text(
                            text = if (markingPresent) "Mark Present (Manual)" else "Mark Absent",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text("${student.name} (${student.collegeId})", fontSize = 12.5.sp, color = TextSecondary)
                    }
                },
                text = {
                    Column {
                        val reasons = if (markingPresent) {
                            listOf(
                                "Microphone failed to decode tone",
                                "Face match issue / no reference photo",
                                "Phone battery / hardware issue",
                                "Post-class teacher edit"
                            )
                        } else {
                            listOf(
                                "Marked in error",
                                "Left class early",
                                "Post-class correction"
                            )
                        }
                        reasons.forEach { r ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { manualReason = r }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = manualReason == r,
                                    onClick = { manualReason = r },
                                    colors = RadioButtonDefaults.colors(selectedColor = BrandBlue, unselectedColor = TextSecondary)
                                )
                                Text(r, fontSize = 12.5.sp, color = TextPrimary)
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val sId = activeSessionId ?: return@Button
                            isSubmittingManual = true
                            coroutineScope.launch {
                                try {
                                    val res = ApiClient.service.markManualAttendance(
                                        token,
                                        ManualAttendanceRequest(
                                            sessionId = sId,
                                            collegeId = student.collegeId,
                                            status = targetStatus,
                                            reason = manualReason
                                        )
                                    )
                                    if (res.isSuccessful && res.body()?.success == true) {
                                        Toast.makeText(context, res.body()?.message ?: "Updated", Toast.LENGTH_SHORT).show()
                                        refreshSessionDetails(sId)
                                        manualTarget = null
                                    } else {
                                        Toast.makeText(context, parseTeacherApiError(res), Toast.LENGTH_LONG).show()
                                    }
                                } catch (e: Exception) {
                                    Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
                                } finally {
                                    isSubmittingManual = false
                                }
                            }
                        },
                        enabled = !isSubmittingManual,
                        colors = ButtonDefaults.buttonColors(containerColor = if (markingPresent) SuccessGreen else ErrorRed)
                    ) {
                        if (isSubmittingManual) {
                            CircularProgressIndicator(color = TextPrimary, modifier = Modifier.size(16.dp))
                        } else {
                            Text(if (markingPresent) "Confirm Present" else "Confirm Absent", color = TextPrimary, fontWeight = FontWeight.Bold)
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { manualTarget = null }, enabled = !isSubmittingManual) {
                        Text("Cancel", color = TextSecondary)
                    }
                }
            )
        }

        if (showStopConfirmDialog) {
            AlertDialog(
                onDismissRequest = { showStopConfirmDialog = false },
                containerColor = CardSurface,
                shape = RoundedCornerShape(18.dp),
                title = { Text("Stop Broadcast?", fontWeight = FontWeight.Bold, color = TextPrimary) },
                text = {
                    Text(
                        "Going back will stop the ultrasonic broadcast and open the absentee review list.",
                        fontSize = 13.sp,
                        color = TextSecondary
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            showStopConfirmDialog = false
                            handleStopBroadcastEarly()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ErrorRed)
                    ) {
                        Text("Stop & Review", color = TextPrimary, fontWeight = FontWeight.Bold)
                    }
                },
                    dismissButton = {
                    TextButton(onClick = { showStopConfirmDialog = false }) {
                        Text("Keep Broadcasting", color = TextSecondary)
                    }
                }
            )
        }

        logoutDecision?.let { decision ->
            LogoutGuardDialog(
                decision = decision,
                onDismiss = { logoutDecision = null },
                onBlockedAction = { action ->
                    logoutDecision = null
                    when (action) {
                        TeacherLogoutAction.STOP_AND_REVIEW -> handleStopBroadcastEarly()
                        TeacherLogoutAction.OPEN_UNFINALIZED -> {
                            (unfinalizedCurrentSession ?: historySessions
                                .firstOrNull { it.status == "reviewing" || it.status == "active" })
                                ?.let { openHistorySession(it) }
                        }
                        TeacherLogoutAction.NONE -> {}
                    }
                },
                onConfirmLogout = {
                    logoutDecision = null
                    transmitter.stop()
                    sessionManager.clear()
                    onLogout()
                }
            )
        }

        if (showHistoryDatePicker) {
            val datePickerState = rememberDatePickerState()
            DatePickerDialog(
                onDismissRequest = { showHistoryDatePicker = false },
                colors = DatePickerDefaults.colors(containerColor = CardSurface),
                confirmButton = {
                    TextButton(
                        onClick = {
                            datePickerState.selectedDateMillis?.let { millis ->
                                historyDateFilter = utcMillisToIsoDate(millis)
                                historyMonthFilter = null
                                historyStartDateFilter = null
                                historyEndDateFilter = null
                            }
                            showHistoryDatePicker = false
                        }
                    ) {
                        Text("Select", color = BrandAccent, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showHistoryDatePicker = false }) {
                        Text("Cancel", color = TextSecondary)
                    }
                }
            ) {
                DatePicker(state = datePickerState)
            }
        }

        if (showHistoryRangePicker) {
            val rangePickerState = rememberDateRangePickerState()
            DatePickerDialog(
                onDismissRequest = { showHistoryRangePicker = false },
                colors = DatePickerDefaults.colors(containerColor = CardSurface),
                confirmButton = {
                    TextButton(
                        onClick = {
                            val startMs = rangePickerState.selectedStartDateMillis
                            val endMs = rangePickerState.selectedEndDateMillis ?: startMs
                            if (startMs != null && endMs != null) {
                                historyStartDateFilter = utcMillisToIsoDate(minOf(startMs, endMs))
                                historyEndDateFilter = utcMillisToIsoDate(maxOf(startMs, endMs))
                                historyDateFilter = null
                                historyMonthFilter = null
                            }
                            showHistoryRangePicker = false
                        },
                        enabled = rangePickerState.selectedStartDateMillis != null
                    ) {
                        Text("Apply Range", color = AccentGold, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showHistoryRangePicker = false }) {
                        Text("Cancel", color = TextSecondary)
                    }
                }
            ) {
                DateRangePicker(
                    state = rangePickerState,
                    modifier = Modifier.height(440.dp)
                )
            }
        }

        if (showHistoryMonthPicker) {
            val calNow = remember { Calendar.getInstance() }
            val initialYear = remember(historyMonthFilter) {
                historyMonthFilter?.substringBefore("-")?.toIntOrNull() ?: calNow.get(Calendar.YEAR)
            }
            val initialMonth = remember(historyMonthFilter) {
                historyMonthFilter?.substringAfter("-")?.toIntOrNull() ?: (calNow.get(Calendar.MONTH) + 1)
            }
            var pickerYear by remember { mutableStateOf(initialYear) }
            var pickerMonth by remember { mutableStateOf(initialMonth) }
            val monthLabels = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

            AlertDialog(
                onDismissRequest = { showHistoryMonthPicker = false },
                containerColor = CardSurface,
                shape = RoundedCornerShape(18.dp),
                title = {
                    Text("Select Month", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { pickerYear -= 1 }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Previous Year", tint = TextPrimary)
                            }
                            Text(
                                text = pickerYear.toString(),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = AccentGold
                            )
                            IconButton(onClick = { pickerYear += 1 }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Next Year", tint = TextPrimary)
                            }
                        }

                        for (rowIdx in 0 until 4) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                for (colIdx in 0 until 3) {
                                    val mNum = rowIdx * 3 + colIdx + 1
                                    SelectableChip(
                                        label = monthLabels[mNum - 1],
                                        selected = pickerMonth == mNum,
                                        onClick = { pickerMonth = mNum },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            historyMonthFilter = String.format(Locale.US, "%04d-%02d", pickerYear, pickerMonth)
                            historyDateFilter = null
                            historyStartDateFilter = null
                            historyEndDateFilter = null
                            showHistoryMonthPicker = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentGold)
                    ) {
                        Text("Select", color = OnGold, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showHistoryMonthPicker = false }) {
                        Text("Cancel", color = TextSecondary)
                    }
                }
            )
        }

        exportedReportInfo?.let { report ->
            AlertDialog(
                onDismissRequest = { exportedReportInfo = null },
                containerColor = CardSurface,
                shape = RoundedCornerShape(20.dp),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.DownloadDone,
                            contentDescription = null,
                            tint = AccentGold,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("XLSX Report Saved", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = report.saved.fileName,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                        Text(
                            text = "Filter: ${report.filterSummary}",
                            fontSize = 12.sp,
                            color = BrandAccent
                        )
                        Text(
                            text = "Saved to ${report.saved.displayLocation}",
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    }
                },
                confirmButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val saved = report.saved
                                exportedReportInfo = null
                                shareXlsxReport(context, saved.uri, saved.fileName)
                            },
                            border = BorderStroke(1.dp, InputBorder),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Share", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        }
                        Button(
                            onClick = {
                                val saved = report.saved
                                exportedReportInfo = null
                                openXlsxReport(context, saved.uri, saved.fileName)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentGold),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Open", color = OnGold, fontWeight = FontWeight.Bold)
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { exportedReportInfo = null }) {
                        Text("Done", color = TextSecondary)
                    }
                }
            )
        }
    }
}

@Composable
private fun FilterCategoryChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) BrandBlue else InputSurface,
        border = BorderStroke(1.dp, if (selected) BrandAccent else InputBorder),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) TextPrimary else TextSecondary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        )
    }
}

private fun localDateOffsetIso(daysOffset: Int): String {
    val cal = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, daysOffset)
    }
    return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
}

private fun formatDateChipLabel(isoDate: String): String {
    return try {
        val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(isoDate) ?: return isoDate
        SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(parsed)
    } catch (_: Exception) {
        isoDate
    }
}

private fun currentMonthIso(): String {
    return SimpleDateFormat("yyyy-MM", Locale.US).format(Date())
}

private fun utcMillisToIsoDate(millis: Long): String {
    return SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }.format(Date(millis))
}

private fun formatMonthChipLabel(ym: String): String {
    return try {
        val parsed = SimpleDateFormat("yyyy-MM", Locale.US).parse(ym) ?: return ym
        SimpleDateFormat("MMM yyyy", Locale.getDefault()).format(parsed)
    } catch (_: Exception) {
        ym
    }
}

private fun formatRangeChipLabel(startIso: String, endIso: String): String {
    return try {
        val inFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val outFmt = SimpleDateFormat("dd MMM", Locale.getDefault())
        val s = inFmt.parse(startIso)
        val e = inFmt.parse(endIso)
        if (s != null && e != null) "${outFmt.format(s)} - ${outFmt.format(e)}" else "$startIso - $endIso"
    } catch (_: Exception) {
        "$startIso - $endIso"
    }
}

@Composable
private fun SelectableChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .background(if (selected) BrandBlue else InputSurface, RoundedCornerShape(10.dp))
            .border(1.dp, if (selected) BrandAccent else InputBorder, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) TextPrimary else TextSecondary
        )
    }
}

@Composable
private fun MetricPill(label: String, count: Int, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(count.toString(), fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = color)
        Text(label, fontSize = 11.5.sp, color = TextSecondary)
    }
}

@Composable
private fun EmptyStateBox(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    tint: Color = TextMuted
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(44.dp))
            Spacer(modifier = Modifier.height(10.dp))
            Text(title, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            Spacer(modifier = Modifier.height(4.dp))
            Text(subtitle, fontSize = 12.5.sp, color = TextSecondary)
        }
    }
}

@Composable
private fun RosterActionCard(
    student: StudentRosterItemDto,
    isPresent: Boolean,
    actionLabel: String?,
    onActionClick: () -> Unit
) {
    val accent = if (isPresent) SuccessGreen else ErrorRed
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, CardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(student.name, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, color = TextPrimary)
                Spacer(modifier = Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(student.collegeId, fontSize = 12.sp, color = TextSecondary)
                    Spacer(modifier = Modifier.width(8.dp))
                    val badgeText = when {
                        student.status == "manual" -> "Manual"
                        student.status == "approved" -> "Approved"
                        isPresent && (student.matchScore ?: 0f) > 0f -> "Verified ${((student.matchScore ?: 0f) * 100).toInt()}%"
                        isPresent -> "Present"
                        else -> student.status.uppercase()
                    }
                    Surface(shape = RoundedCornerShape(6.dp), color = accent.copy(alpha = 0.14f)) {
                        Text(
                            text = badgeText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            if (actionLabel != null) {
                Button(
                    onClick = onActionClick,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isPresent) ErrorRed.copy(alpha = 0.85f) else SuccessGreen
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    Text(actionLabel, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                }
            }
        }
    }
}

@Composable
private fun ReviewQueueCard(
    item: ReviewItemDto,
    onApprove: () -> Unit,
    onReject: () -> Unit
) {
    val refBitmap = remember(item.student.referencePhotoBase64) { decodeBase64Bitmap(item.student.referencePhotoBase64) }
    val selfieBitmap = remember(item.selfieBase64) { decodeBase64Bitmap(item.selfieBase64) }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, AccentGold.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(item.student.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = TextPrimary)
                    Text(item.student.collegeId, fontSize = 12.sp, color = TextSecondary)
                }
                Surface(shape = RoundedCornerShape(8.dp), color = AccentGold.copy(alpha = 0.15f)) {
                    Text(
                        text = "Match: ${(item.matchScore * 100).toInt()}%",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = AccentGold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            if (!item.reviewReason.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(item.reviewReason, fontSize = 11.5.sp, color = TextSecondary)
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Side-by-side ID Photo vs Live Selfie
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PhotoBox(label = "Enrolled ID", bitmap = refBitmap, modifier = Modifier.weight(1f))
                PhotoBox(label = "Live Selfie", bitmap = selfieBitmap, modifier = Modifier.weight(1f))
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onReject,
                    border = BorderStroke(1.dp, ErrorRed),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).height(40.dp)
                ) {
                    Text("Reject", color = ErrorRed, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = onApprove,
                    colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).height(40.dp)
                ) {
                    Text("Approve", color = TextPrimary, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun PhotoBox(label: String, bitmap: ImageBitmap?, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(InputSurface)
                .border(1.dp, InputBorder, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text("No photo", fontSize = 11.5.sp, color = TextMuted)
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(label, fontSize = 11.sp, color = TextSecondary)
    }
}

private fun decodeBase64Bitmap(b64: String?): ImageBitmap? {
    if (b64.isNullOrBlank()) return null
    return try {
        val clean = b64.substringAfter("base64,", b64)
        val bytes = Base64.decode(clean, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    } catch (_: Exception) {
        null
    }
}

private fun formatIsoDate(iso: String?): String {
    if (iso.isNullOrBlank()) return ""
    return try {
        val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val date = parser.parse(iso.take(19)) ?: return iso.take(10)
        val fmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
        fmt.format(date)
    } catch (_: Exception) {
        iso.take(10)
    }
}

private fun computeRemainingSeconds(startTimeIso: String?, durationSeconds: Int): Int {
    if (startTimeIso.isNullOrBlank()) return durationSeconds.coerceAtLeast(30)
    return try {
        val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val startMs = parser.parse(startTimeIso.take(19))?.time ?: return 60
        val endMs = startMs + durationSeconds * 1000L
        ((endMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(10)
    } catch (_: Exception) {
        60
    }
}

private fun <T> parseTeacherApiError(res: retrofit2.Response<T>): String {
    val errJson = try { res.errorBody()?.string() } catch (_: Exception) { null }
    val parsed = try {
        errJson?.let { Gson().fromJson(it, SimpleApiResponse::class.java)?.message }
    } catch (_: Exception) { null }
    return parsed ?: "Request failed (${res.code()})"
}
