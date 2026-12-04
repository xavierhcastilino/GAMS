package edu.git.gams.ui.screens

import androidx.activity.compose.BackHandler
import androidx.camera.core.ImageCapture
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.Gson
import edu.git.gams.audio.UltrasonicReceiver
import edu.git.gams.camera.CameraXPreview
import edu.git.gams.camera.FaceStatus
import edu.git.gams.camera.captureAndProcessSelfie
import edu.git.gams.data.api.ApiClient
import edu.git.gams.data.model.*
import edu.git.gams.data.storage.SessionManager
import edu.git.gams.ui.components.LogoutDecision
import edu.git.gams.ui.components.LogoutGuardDialog
import edu.git.gams.ui.components.StudentLogoutAction
import edu.git.gams.ui.components.StudentLogoutCheckInput
import edu.git.gams.ui.components.evaluateStudentLogout
import edu.git.gams.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

enum class StudentFlowStep {
    DASHBOARD,
    SUBJECT_HISTORY,
    LISTEN_ULTRASONIC,
    CAMERA_GATE,
    SUBMITTING,
    RESULT
}

@Composable
fun StudentScreen(
    sessionManager: SessionManager,
    onLogout: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val token = "Bearer " + (sessionManager.getToken() ?: "")

    var currentStep by remember { mutableStateOf(StudentFlowStep.DASHBOARD) }
    var dashboard by remember { mutableStateOf<StudentDashboardResponse?>(null) }
    var isLoadingDashboard by remember { mutableStateOf(true) }
    var dashboardError by remember { mutableStateOf<String?>(null) }

    // Selected active session to mark
    var selectedSession by remember { mutableStateOf<ActiveSessionDto?>(null) }

    // Subject History View State
    var historyCourse by remember { mutableStateOf<CourseDto?>(null) }
    var courseHistory by remember { mutableStateOf<List<CourseHistoryItemDto>>(emptyList()) }
    var isLoadingHistory by remember { mutableStateOf(false) }
    var historyError by remember { mutableStateOf<String?>(null) }

    // Audio Receiver State (no DEV-TOKEN bypass)
    val receiver = remember { UltrasonicReceiver() }
    var decodedToken by remember { mutableStateOf<String?>(null) }
    var listenCountdown by remember { mutableStateOf(30) }
    var listenError by remember { mutableStateOf<String?>(null) }
    var listenAttemptId by remember { mutableStateOf(0) }

    // Camera Gate State
    var faceStatus by remember { mutableStateOf<FaceStatus>(FaceStatus.NoFace) }
    var imageCaptureInstance by remember { mutableStateOf<ImageCapture?>(null) }
    var isCapturingSelfie by remember { mutableStateOf(false) }

    // Submission Result State
    var attendanceResultStatus by remember { mutableStateOf<String?>(null) }
    var attendanceMessage by remember { mutableStateOf<String?>(null) }
    var matchScore by remember { mutableStateOf<Float?>(null) }
    var logoutDecision by remember { mutableStateOf<LogoutDecision<StudentLogoutAction>?>(null) }

    DisposableEffect(Unit) {
        onDispose { receiver.stopListening() }
    }

    fun fetchDashboard(silent: Boolean = false) {
        if (!silent) {
            isLoadingDashboard = true
            dashboardError = null
        }
        coroutineScope.launch {
            try {
                val res = ApiClient.service.getStudentDashboard(token)
                if (res.isSuccessful && res.body()?.success == true) {
                    dashboard = res.body()
                    dashboardError = null
                } else if (!silent) {
                    dashboardError = "Could not load subjects (${res.code()})."
                }
            } catch (e: Exception) {
                if (!silent) {
                    dashboardError = "Network error: ${e.localizedMessage ?: "Check connection"}"
                }
            } finally {
                if (!silent) isLoadingDashboard = false
            }
        }
    }

    fun openSubjectHistory(course: CourseDto) {
        historyCourse = course
        courseHistory = emptyList()
        historyError = null
        isLoadingHistory = true
        currentStep = StudentFlowStep.SUBJECT_HISTORY
        coroutineScope.launch {
            try {
                val res = ApiClient.service.getCourseHistory(token, course.id)
                if (res.isSuccessful && res.body()?.success == true) {
                    courseHistory = res.body()!!.history
                } else {
                    historyError = "Could not load history (${res.code()})."
                }
            } catch (e: Exception) {
                historyError = "Network error: ${e.localizedMessage ?: "Check connection"}"
            } finally {
                isLoadingHistory = false
            }
        }
    }

    fun startListeningForSession(active: ActiveSessionDto) {
        selectedSession = active
        currentStep = StudentFlowStep.LISTEN_ULTRASONIC
        listenCountdown = 30
        listenError = null
        decodedToken = null
        listenAttemptId++
        receiver.startListening(
            scope = coroutineScope,
            onTokenDecoded = { tok ->
                decodedToken = tok
                receiver.stopListening()
                currentStep = StudentFlowStep.CAMERA_GATE
            },
            onError = { err -> listenError = err }
        )
    }

    LaunchedEffect(Unit) {
        fetchDashboard()
    }

    // Auto-poll dashboard & live review verdict so teacher approvals/marks show up automatically
    LaunchedEffect(currentStep, attendanceResultStatus) {
        while (currentStep == StudentFlowStep.DASHBOARD ||
            (currentStep == StudentFlowStep.RESULT && attendanceResultStatus == "review")
        ) {
            delay(4000)
            try {
                val res = ApiClient.service.getStudentDashboard(token)
                if (res.isSuccessful && res.body()?.success == true) {
                    val body = res.body()!!
                    dashboard = body
                    if (currentStep == StudentFlowStep.RESULT && attendanceResultStatus == "review") {
                        val sId = selectedSession?.id
                        val card = body.courses.firstOrNull {
                            it.activeSession?.id == sId || it.latestSession?.sessionId == sId
                        }
                        val updated = card?.attendanceStatus ?: card?.latestSession?.status
                        if (updated != null && updated != "review" && updated != "pending") {
                            attendanceResultStatus = updated
                            attendanceMessage = when (updated) {
                                "approved" -> "Your teacher approved your selfie!"
                                "manual" -> "Marked present manually by your teacher."
                                "rejected" -> "Rejected by teacher."
                                else -> attendanceMessage
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    BackHandler(enabled = logoutDecision != null || currentStep != StudentFlowStep.DASHBOARD) {
        if (logoutDecision != null) {
            logoutDecision = null
            return@BackHandler
        }
        when (currentStep) {
            StudentFlowStep.SUBJECT_HISTORY -> currentStep = StudentFlowStep.DASHBOARD
            StudentFlowStep.LISTEN_ULTRASONIC -> {
                receiver.stopListening()
                currentStep = StudentFlowStep.DASHBOARD
            }
            StudentFlowStep.CAMERA_GATE -> {
                if (!isCapturingSelfie) {
                    decodedToken = null
                    currentStep = StudentFlowStep.DASHBOARD
                }
            }
            StudentFlowStep.SUBMITTING -> { /* Wait for submission */ }
            StudentFlowStep.RESULT -> {
                currentStep = StudentFlowStep.DASHBOARD
                fetchDashboard()
            }
            StudentFlowStep.DASHBOARD -> {}
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(BackgroundTop, BackgroundMid, BackgroundBottom)))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp)
        ) {
            // Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .background(DustyPurple.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                            .border(1.dp, DustyPurpleSoft.copy(alpha = 0.55f), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.School, contentDescription = null, tint = AccentGold, modifier = Modifier.size(22.dp))
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = sessionManager.getUserName() ?: "Student",
                            fontSize = 16.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            text = "${sessionManager.getCollegeId() ?: ""} · Sem ${dashboard?.semester ?: sessionManager.getSemester()} · Div ${dashboard?.division ?: sessionManager.getDivision()}",
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (currentStep == StudentFlowStep.DASHBOARD) {
                        IconButton(
                            onClick = { fetchDashboard() },
                            modifier = Modifier
                                .size(38.dp)
                                .background(CardSurface, RoundedCornerShape(10.dp))
                                .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = TextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }

                    IconButton(
                        onClick = {
                            val liveUnmarked = dashboard?.courses
                                ?.filter { it.activeSession != null && !it.alreadyMarked }
                                ?.map { it.course.code }
                                ?: emptyList()
                            val pendingReviews = dashboard?.courses
                                ?.filter { it.alreadyMarked && it.attendanceStatus == "review" }
                                ?.map { it.course.code }
                                ?: emptyList()
                            logoutDecision = evaluateStudentLogout(
                                StudentLogoutCheckInput(
                                    currentStep = currentStep,
                                    isCapturingSelfie = isCapturingSelfie,
                                    listenError = listenError,
                                    activeCourseCode = selectedSession?.course?.code,
                                    attendanceResultStatus = attendanceResultStatus,
                                    liveUnmarkedCourseCodes = liveUnmarked,
                                    pendingReviewCourseCodes = pendingReviews,
                                    studentName = sessionManager.getUserName() ?: "Student"
                                )
                            )
                        },
                        modifier = Modifier
                            .size(38.dp)
                            .background(CardSurface, RoundedCornerShape(10.dp))
                            .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Logout", tint = TextSecondary, modifier = Modifier.size(18.dp))
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (currentStep) {
                    // STEP 1: ENROLLED SUBJECTS DASHBOARD
                    StudentFlowStep.DASHBOARD -> {
                        if (isLoadingDashboard) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = BrandBlue)
                            }
                        } else if (dashboardError != null) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(dashboardError!!, color = ErrorRed, fontSize = 13.5.sp, textAlign = TextAlign.Center)
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Button(onClick = { fetchDashboard() }, colors = ButtonDefaults.buttonColors(containerColor = ButtonPrimary)) {
                                        Text("Retry", color = TextPrimary)
                                    }
                                }
                            }
                        } else {
                            val courseList = dashboard?.courses ?: emptyList()
                            if (courseList.isEmpty()) {
                                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text("No subjects enrolled for this semester.", color = TextSecondary, fontSize = 14.sp)
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    contentPadding = PaddingValues(bottom = 16.dp)
                                ) {
                                    item {
                                        Text(
                                            text = "SEMESTER ${dashboard?.semester ?: sessionManager.getSemester()} SUBJECTS",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = TextSecondary,
                                            letterSpacing = 0.8.sp
                                        )
                                    }

                                    items(courseList, key = { it.course.id }) { item ->
                                        StudentSubjectCard(
                                            item = item,
                                            onCardClick = { openSubjectHistory(item.course) },
                                            onMarkAttendanceClick = {
                                                item.activeSession?.let { startListeningForSession(it) }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // SUBJECT ATTENDANCE HISTORY
                    StudentFlowStep.SUBJECT_HISTORY -> {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { currentStep = StudentFlowStep.DASHBOARD }) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
                                }
                                Column {
                                    Text(
                                        text = historyCourse?.code ?: "Subject",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp,
                                        color = BrandAccent
                                    )
                                    Text(
                                        text = historyCourse?.name ?: "",
                                        fontSize = 13.sp,
                                        color = TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            if (isLoadingHistory) {
                                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = BrandBlue)
                                }
                            } else if (historyError != null) {
                                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(historyError!!, color = ErrorRed, fontSize = 13.5.sp, textAlign = TextAlign.Center)
                                        Spacer(modifier = Modifier.height(12.dp))
                                        Button(
                                            onClick = { historyCourse?.let { openSubjectHistory(it) } },
                                            colors = ButtonDefaults.buttonColors(containerColor = ButtonPrimary)
                                        ) {
                                            Text("Retry", color = TextPrimary)
                                        }
                                    }
                                }
                            } else if (courseHistory.isEmpty()) {
                                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text("No completed classes recorded yet.", color = TextSecondary, fontSize = 14.sp)
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    contentPadding = PaddingValues(bottom = 16.dp)
                                ) {
                                    items(courseHistory, key = { it.sessionId }) { h ->
                                        val isPresentStatus = h.status in listOf("present", "approved", "manual")
                                        val isReview = h.status == "review"
                                        val badgeColor = when {
                                            isPresentStatus -> SuccessGreen
                                            isReview -> AccentGold
                                            else -> ErrorRed
                                        }
                                        Card(
                                            shape = RoundedCornerShape(14.dp),
                                            colors = CardDefaults.cardColors(containerColor = CardSurface),
                                            border = BorderStroke(1.dp, CardBorder),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Column {
                                                    Text(
                                                        text = formatStudentIsoDate(h.date),
                                                        fontWeight = FontWeight.SemiBold,
                                                        fontSize = 14.sp,
                                                        color = TextPrimary
                                                    )
                                                }
                                                Surface(
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = badgeColor.copy(alpha = 0.14f)
                                                ) {
                                                    Text(
                                                        text = h.status.uppercase(),
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = badgeColor,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // STEP 2: STRICT ULTRASONIC GATE
                    StudentFlowStep.LISTEN_ULTRASONIC -> {
                        LaunchedEffect(currentStep, listenAttemptId) {
                            while (listenCountdown > 0 && currentStep == StudentFlowStep.LISTEN_ULTRASONIC && listenError == null) {
                                delay(1000)
                                if (listenError == null) {
                                    listenCountdown--
                                }
                            }
                            if (listenCountdown == 0 && decodedToken == null && listenError == null) {
                                receiver.stopListening()
                                listenError = "Could not hear the classroom ultrasonic signal. Move closer to the teacher's phone or ask your teacher for manual attendance."
                            }
                        }

                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Card(
                                shape = RoundedCornerShape(24.dp),
                                colors = CardDefaults.cardColors(containerColor = CardSurface),
                                border = BorderStroke(1.dp, CardBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.padding(24.dp)
                                ) {
                                    val infiniteTransition = rememberInfiniteTransition(label = "radar")
                                    val pulseSize by infiniteTransition.animateFloat(
                                        initialValue = 70f,
                                        targetValue = 130f,
                                        animationSpec = infiniteRepeatable(
                                            animation = tween(1400, easing = FastOutSlowInEasing),
                                            repeatMode = RepeatMode.Restart
                                        ),
                                        label = "pulse"
                                    )

                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(140.dp)) {
                                        Box(
                                            modifier = Modifier
                                                .size(pulseSize.dp)
                                                .background(DustyPurple.copy(alpha = 0.24f), CircleShape)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(68.dp)
                                                .background(DustyPurple, CircleShape)
                                                .border(1.5.dp, DustyPurpleSoft, CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(Icons.Default.Mic, contentDescription = null, tint = AccentGold, modifier = Modifier.size(32.dp))
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(14.dp))

                                    Text(
                                        text = "${selectedSession?.course?.code ?: "Class"} · Div ${selectedSession?.division ?: "A"}",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        color = BrandAccent
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "Listening for Classroom Signal...",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 18.sp,
                                        color = TextPrimary
                                    )
                                    Text(
                                        text = "Camera unlocks automatically once verified",
                                        fontSize = 12.5.sp,
                                        color = TextSecondary
                                    )

                                    Spacer(modifier = Modifier.height(14.dp))

                                    Text(
                                        text = "${listenCountdown}s remaining",
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (listenCountdown <= 5) ErrorRed else AccentGold
                                    )

                                    if (listenError != null) {
                                        Spacer(modifier = Modifier.height(12.dp))
                                        Text(
                                            text = listenError!!,
                                            color = ErrorRed,
                                            fontSize = 12.5.sp,
                                            textAlign = TextAlign.Center
                                        )
                                        Spacer(modifier = Modifier.height(14.dp))
                                        Button(
                                            onClick = { selectedSession?.let { startListeningForSession(it) } },
                                            shape = RoundedCornerShape(14.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = ButtonPrimary),
                                            modifier = Modifier.fillMaxWidth().height(46.dp)
                                        ) {
                                            Icon(Icons.Default.Refresh, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text("Retry Listening", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))
                                    TextButton(onClick = {
                                        receiver.stopListening()
                                        currentStep = StudentFlowStep.DASHBOARD
                                    }) {
                                        Text("Back to Subjects", color = TextMuted)
                                    }
                                }
                            }
                        }
                    }

                    // STEP 3: CAMERA GATE (Only unlocked after real decoded token)
                    StudentFlowStep.CAMERA_GATE -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxSize().padding(vertical = 8.dp)
                        ) {
                            Text("Identity Verification", fontWeight = FontWeight.Bold, fontSize = 19.sp, color = TextPrimary)
                            Text("Center your face inside the circle guide", fontSize = 13.sp, color = TextSecondary)
                            Spacer(modifier = Modifier.height(12.dp))

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(Color.Black)
                                    .border(1.5.dp, CardBorder, RoundedCornerShape(24.dp))
                            ) {
                                CameraXPreview(
                                    modifier = Modifier.fillMaxSize(),
                                    faceStatus = faceStatus,
                                    onFaceStatusChanged = { faceStatus = it },
                                    onImageCaptureReady = { imageCaptureInstance = it }
                                )

                                val (badgeText, badgeBg, badgeTextColor) = when (faceStatus) {
                                    is FaceStatus.Ready -> Triple("✓ Face Centered & Ready", SuccessGreen, TextPrimary)
                                    is FaceStatus.OffCenter -> Triple("Move face into center", AccentGold, OnGold)
                                    is FaceStatus.MultipleFaces -> Triple("Only 1 face permitted", ErrorRed, TextPrimary)
                                    is FaceStatus.NoFace -> Triple("Align face within circle", InputSurface, TextPrimary)
                                }

                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 18.dp)
                                        .background(badgeBg.copy(alpha = 0.9f), RoundedCornerShape(20.dp))
                                        .padding(horizontal = 16.dp, vertical = 6.dp)
                                ) {
                                    Text(badgeText, color = badgeTextColor, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            val captureEnabled = !isCapturingSelfie && faceStatus is FaceStatus.Ready && !decodedToken.isNullOrBlank()
                            Button(
                                onClick = {
                                    if (isCapturingSelfie) return@Button
                                    val capture = imageCaptureInstance ?: return@Button
                                    val validTok = decodedToken ?: return@Button
                                    val sId = selectedSession?.id ?: return@Button

                                    isCapturingSelfie = true
                                    captureAndProcessSelfie(
                                        imageCapture = capture,
                                        context = context,
                                        onSuccess = { b64 ->
                                            isCapturingSelfie = false
                                            currentStep = StudentFlowStep.SUBMITTING
                                            coroutineScope.launch {
                                                try {
                                                    val dId = sessionManager.getDeviceId()
                                                    val res = ApiClient.service.markAttendance(
                                                        token,
                                                        MarkAttendanceRequest(sId, validTok, dId, b64)
                                                    )
                                                    if (res.isSuccessful && res.body()?.success == true) {
                                                        val body = res.body()!!
                                                        attendanceResultStatus = body.status
                                                        matchScore = body.matchScore
                                                        attendanceMessage = body.message
                                                    } else {
                                                        val errBody = res.errorBody()?.string()
                                                        val parsed = try {
                                                            errBody?.let { Gson().fromJson(it, SimpleApiResponse::class.java)?.message }
                                                        } catch (_: Exception) { null }
                                                        attendanceResultStatus = "error"
                                                        matchScore = null
                                                        attendanceMessage = parsed ?: res.body()?.message ?: "Verification failed (${res.code()})"
                                                    }
                                                } catch (e: Exception) {
                                                    attendanceResultStatus = "error"
                                                    matchScore = null
                                                    attendanceMessage = "Network error: ${e.localizedMessage ?: "Could not reach server"}"
                                                } finally {
                                                    currentStep = StudentFlowStep.RESULT
                                                }
                                            }
                                        },
                                        onError = { err ->
                                            isCapturingSelfie = false
                                            attendanceResultStatus = "error"
                                            attendanceMessage = "Camera capture failed: $err"
                                            currentStep = StudentFlowStep.RESULT
                                        }
                                    )
                                },
                                enabled = captureEnabled,
                                shape = RoundedCornerShape(18.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AccentGold,
                                    disabledContainerColor = ButtonPrimaryDisabled
                                ),
                                modifier = Modifier.fillMaxWidth().height(50.dp)
                            ) {
                                val capTextColor = if (captureEnabled) OnGold else TextSecondary
                                Icon(Icons.Default.CameraAlt, contentDescription = null, tint = capTextColor)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Capture Live Selfie", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = capTextColor)
                            }
                        }
                    }

                    // STEP 4: SUBMITTING
                    StudentFlowStep.SUBMITTING -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Card(
                                shape = RoundedCornerShape(24.dp),
                                colors = CardDefaults.cardColors(containerColor = CardSurface),
                                border = BorderStroke(1.dp, CardBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.padding(32.dp)
                                ) {
                                    CircularProgressIndicator(color = BrandBlue, strokeWidth = 3.dp, modifier = Modifier.size(52.dp))
                                    Spacer(modifier = Modifier.height(20.dp))
                                    Text("Verifying Attendance...", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = TextPrimary)
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "Checking ultrasonic token and face match",
                                        fontSize = 13.sp,
                                        color = TextSecondary,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }

                    // STEP 5: REAL SERVER VERDICT
                    StudentFlowStep.RESULT -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Card(
                                shape = RoundedCornerShape(24.dp),
                                colors = CardDefaults.cardColors(containerColor = CardSurface),
                                border = BorderStroke(1.dp, CardBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.padding(26.dp)
                                ) {
                                    val (icon, tint, title) = when (attendanceResultStatus) {
                                        "present" -> Triple(Icons.Default.CheckCircle, SuccessGreen, "Marked Present!")
                                        "approved" -> Triple(Icons.Default.CheckCircle, SuccessGreen, "Approved by Teacher!")
                                        "manual" -> Triple(Icons.Default.CheckCircle, SuccessGreen, "Marked Present!")
                                        "rejected" -> Triple(Icons.Default.Cancel, ErrorRed, "Marked Absent")
                                        "review" -> Triple(Icons.Default.Schedule, AccentGold, "Queued for Review")
                                        else -> Triple(Icons.Default.Error, ErrorRed, "Submission Failed")
                                    }

                                    Box(
                                        modifier = Modifier
                                            .size(68.dp)
                                            .background(tint.copy(alpha = 0.15f), CircleShape)
                                            .border(2.dp, tint, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(36.dp))
                                    }

                                    Spacer(modifier = Modifier.height(16.dp))
                                    Text(title, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = tint)

                                    if (matchScore != null && attendanceResultStatus != "error") {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Surface(shape = RoundedCornerShape(10.dp), color = tint.copy(alpha = 0.12f)) {
                                            Text(
                                                text = "Face Match: ${(matchScore!! * 100).toInt()}%",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = tint,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(
                                        text = attendanceMessage ?: "",
                                        fontSize = 13.sp,
                                        color = TextSecondary,
                                        textAlign = TextAlign.Center
                                    )

                                    Spacer(modifier = Modifier.height(24.dp))
                                    Button(
                                        onClick = {
                                            currentStep = StudentFlowStep.DASHBOARD
                                            fetchDashboard()
                                        },
                                        shape = RoundedCornerShape(16.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = ButtonPrimary),
                                        modifier = Modifier.fillMaxWidth().height(48.dp)
                                    ) {
                                        Text("Back to Subjects", fontWeight = FontWeight.SemiBold, color = TextPrimary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        logoutDecision?.let { decision ->
            LogoutGuardDialog(
                decision = decision,
                onDismiss = { logoutDecision = null },
                onBlockedAction = { action ->
                    logoutDecision = null
                    if (action == StudentLogoutAction.ABORT_TO_DASHBOARD) {
                        receiver.stopListening()
                        decodedToken = null
                        listenError = null
                        currentStep = StudentFlowStep.DASHBOARD
                        fetchDashboard()
                    }
                },
                onConfirmLogout = {
                    logoutDecision = null
                    receiver.stopListening()
                    sessionManager.clear()
                    onLogout()
                }
            )
        }
    }
}

@Composable
private fun StudentSubjectCard(
    item: StudentCourseCardDto,
    onCardClick: () -> Unit,
    onMarkAttendanceClick: () -> Unit
) {
    val isLive = item.activeSession != null
    val borderColor = if (isLive && !item.alreadyMarked) SuccessGreen.copy(alpha = 0.65f) else CardBorder

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(if (isLive && !item.alreadyMarked) 1.5.dp else 1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onCardClick)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = RoundedCornerShape(6.dp), color = BrandBlue.copy(alpha = 0.16f)) {
                        Text(
                            text = item.course.code,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = BrandAccent,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    if (isLive) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(shape = RoundedCornerShape(6.dp), color = SuccessGreen.copy(alpha = 0.16f)) {
                            Text(
                                text = "LIVE NOW",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = SuccessGreen,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                Text(
                    text = "${item.attendedClasses}/${item.totalClasses} (${item.percentage}%)",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (item.totalClasses > 0 && item.percentage < 75) AccentGold else TextPrimary
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = item.course.name,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )

            Spacer(modifier = Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { (item.percentage / 100f).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = if (item.totalClasses > 0 && item.percentage < 75) AccentGold else SuccessGreen,
                trackColor = SegmentTrack
            )

            if (isLive) {
                Spacer(modifier = Modifier.height(12.dp))
                if (item.alreadyMarked) {
                    val st = item.attendanceStatus?.lowercase()
                    val stColor = when (st) {
                        "present", "approved", "manual" -> SuccessGreen
                        "review" -> AccentGold
                        else -> ErrorRed
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = stColor.copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "This Class: ${st?.uppercase() ?: "SUBMITTED"}",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = stColor,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(vertical = 10.dp)
                        )
                    }
                } else {
                    Button(
                        onClick = onMarkAttendanceClick,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentGold),
                        modifier = Modifier.fillMaxWidth().height(44.dp)
                    ) {
                        Icon(Icons.Default.Hearing, contentDescription = null, tint = OnGold, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Mark Attendance", fontWeight = FontWeight.Bold, color = OnGold)
                    }
                }
            } else if (item.latestSession != null) {
                Spacer(modifier = Modifier.height(10.dp))
                val latestStatus = item.latestSession.status.lowercase()
                val latestColor = when (latestStatus) {
                    "present", "approved", "manual" -> SuccessGreen
                    "review", "pending" -> AccentGold
                    else -> ErrorRed
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Last class: ${formatStudentIsoDate(item.latestSession.date)}",
                        fontSize = 11.5.sp,
                        color = TextSecondary
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = latestColor.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = latestStatus.uppercase(),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = latestColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun formatStudentIsoDate(iso: String): String {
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
