package edu.git.gams.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.Gson
import edu.git.gams.data.api.ApiClient
import edu.git.gams.data.model.*
import edu.git.gams.data.storage.SessionManager
import edu.git.gams.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AuthMode {
    LOGIN,
    REGISTER,
    FORGOT_PASSWORD
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoginScreen(
    sessionManager: SessionManager,
    onLoginSuccess: (UserDto) -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    var authMode by remember { mutableStateOf(AuthMode.LOGIN) }
    var isTeacher by remember { mutableStateOf(false) }

    // Login state
    var collegeId by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    // Register state
    var regName by remember { mutableStateOf("") }
    var regId by remember { mutableStateOf("") }
    var regEmail by remember { mutableStateOf("") }
    var regPassword by remember { mutableStateOf("") }
    var regPasswordVisible by remember { mutableStateOf(false) }
    var regDivision by remember { mutableStateOf("A") }
    var availableCourses by remember { mutableStateOf<List<CourseDto>>(emptyList()) }
    var selectedCourseIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isLoadingCourses by remember { mutableStateOf(false) }

    // Forgot password state
    var forgotId by remember { mutableStateOf("") }
    var forgotEmail by remember { mutableStateOf("") }
    var resetToken by remember { mutableStateOf<String?>(null) }
    var newPassword by remember { mutableStateOf("") }
    var confirmNewPassword by remember { mutableStateOf("") }
    var newPasswordVisible by remember { mutableStateOf(false) }

    // Shared status state
    var isLoading by remember { mutableStateOf(false) }
    var showColdStartHint by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var infoMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            ApiClient.warmUpServices()
        }
    }

    LaunchedEffect(isLoading) {
        if (isLoading) {
            delay(3500)
            showColdStartHint = true
        } else {
            showColdStartHint = false
        }
    }

    fun resetMessages() {
        errorMessage = null
        infoMessage = null
    }

    fun loadCoursesForRegister() {
        if (availableCourses.isNotEmpty() || isLoadingCourses) return
        isLoadingCourses = true
        coroutineScope.launch {
            try {
                val res = ApiClient.service.getPublicCourses(7)
                if (res.isSuccessful && res.body()?.success == true) {
                    availableCourses = res.body()!!.courses
                }
            } catch (_: Exception) {}
            finally {
                isLoadingCourses = false
            }
        }
    }

    BackHandler(enabled = authMode != AuthMode.LOGIN) {
        resetMessages()
        if (authMode == AuthMode.FORGOT_PASSWORD && resetToken != null) {
            resetToken = null
        } else {
            authMode = AuthMode.LOGIN
        }
    }

    fun performLogin() {
        if (isLoading || collegeId.isBlank() || password.isBlank()) return
        focusManager.clearFocus()
        isLoading = true
        resetMessages()
        val deviceId = sessionManager.getDeviceId()

        coroutineScope.launch {
            try {
                val res = ApiClient.service.login(
                    LoginRequest(collegeId.trim(), password, deviceId)
                )
                if (res.isSuccessful && res.body()?.success == true) {
                    val body = res.body()!!
                    val user = body.user!!
                    val expectedRole = if (isTeacher) "teacher" else "student"
                    if (user.role != expectedRole) {
                        errorMessage = when (user.role) {
                            "teacher" -> "This is a Teacher account. Switch to the Teacher tab."
                            "student" -> "This is a Student account. Switch to the Student tab."
                            else -> "Admin accounts are not supported in the mobile app."
                        }
                    } else {
                        sessionManager.saveAuth(body.token!!, user)
                        onLoginSuccess(user)
                    }
                } else {
                    errorMessage = parseAuthApiError(res, "Login failed")
                }
            } catch (e: Exception) {
                errorMessage = "Unable to reach server: ${e.localizedMessage ?: "Check your connection"}"
            } finally {
                isLoading = false
            }
        }
    }

    fun performRegister() {
        if (isLoading) return
        focusManager.clearFocus()
        if (regName.isBlank() || regId.isBlank() || regEmail.isBlank() || regPassword.length < 6) {
            errorMessage = "Fill all fields (password must be at least 6 characters)."
            return
        }
        if (selectedCourseIds.isEmpty()) {
            errorMessage = "Select at least one 7th semester subject."
            return
        }
        isLoading = true
        resetMessages()

        coroutineScope.launch {
            try {
                val res = ApiClient.service.register(
                    RegisterRequest(
                        name = regName.trim(),
                        collegeId = regId.trim(),
                        email = regEmail.trim(),
                        password = regPassword,
                        role = if (isTeacher) "teacher" else "student",
                        semester = 7,
                        division = regDivision,
                        courseIds = selectedCourseIds.toList(),
                        deviceId = sessionManager.getDeviceId()
                    )
                )
                if (res.isSuccessful && res.body()?.success == true) {
                    val body = res.body()!!
                    sessionManager.saveAuth(body.token!!, body.user!!)
                    onLoginSuccess(body.user)
                } else {
                    errorMessage = parseAuthApiError(res, "Registration failed")
                }
            } catch (e: Exception) {
                errorMessage = "Unable to reach server: ${e.localizedMessage ?: "Check your connection"}"
            } finally {
                isLoading = false
            }
        }
    }

    fun performForgotVerify() {
        if (isLoading || forgotId.isBlank() || forgotEmail.isBlank()) return
        focusManager.clearFocus()
        isLoading = true
        resetMessages()

        coroutineScope.launch {
            try {
                val res = ApiClient.service.forgotPassword(
                    ForgotPasswordRequest(
                        collegeId = forgotId.trim(),
                        email = forgotEmail.trim(),
                        deviceId = sessionManager.getDeviceId()
                    )
                )
                if (res.isSuccessful && res.body()?.success == true) {
                    resetToken = res.body()!!.resetToken
                    infoMessage = res.body()!!.message ?: "Verified! Enter a new password."
                } else {
                    errorMessage = parseAuthApiError(res, "Verification failed")
                }
            } catch (e: Exception) {
                errorMessage = "Unable to reach server: ${e.localizedMessage ?: "Check your connection"}"
            } finally {
                isLoading = false
            }
        }
    }

    fun performResetPassword() {
        if (isLoading) return
        focusManager.clearFocus()
        if (newPassword.length < 6) {
            errorMessage = "Password must be at least 6 characters."
            return
        }
        if (newPassword != confirmNewPassword) {
            errorMessage = "Passwords do not match."
            return
        }
        val tok = resetToken ?: return
        isLoading = true
        resetMessages()

        coroutineScope.launch {
            try {
                val res = ApiClient.service.resetPassword(ResetPasswordRequest(tok, newPassword))
                if (res.isSuccessful && res.body()?.success == true) {
                    collegeId = forgotId.trim().uppercase()
                    password = ""
                    resetToken = null
                    newPassword = ""
                    confirmNewPassword = ""
                    authMode = AuthMode.LOGIN
                    infoMessage = res.body()!!.message ?: "Password updated! Please sign in."
                } else {
                    errorMessage = parseAuthApiError(res, "Reset failed")
                }
            } catch (e: Exception) {
                errorMessage = "Unable to reach server: ${e.localizedMessage ?: "Check your connection"}"
            } finally {
                isLoading = false
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(BackgroundTop, BackgroundMid, BackgroundBottom)))
            .safeDrawingPadding()
            .padding(horizontal = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            // Nocturne Signature Diamond Emblem (Dusty Purple frame + Gold core)
            Canvas(modifier = Modifier.size(38.dp)) {
                val strokePx = 3.dp.toPx()
                val rectSize = size.minDimension * 0.62f
                val offsetVal = (size.minDimension - rectSize) / 2f
                val coreSize = size.minDimension * 0.22f
                val coreOffset = (size.minDimension - coreSize) / 2f
                rotate(45f) {
                    drawRoundRect(
                        color = DustyPurpleSoft,
                        topLeft = Offset(offsetVal, offsetVal),
                        size = Size(rectSize, rectSize),
                        cornerRadius = CornerRadius(4.dp.toPx()),
                        style = Stroke(width = strokePx)
                    )
                    drawRoundRect(
                        color = AccentGold,
                        topLeft = Offset(coreOffset, coreOffset),
                        size = Size(coreSize, coreSize),
                        cornerRadius = CornerRadius(2.dp.toPx())
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "GAMS",
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp,
                color = TextPrimary
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = "Proximity-verified attendance",
                fontSize = 13.5.sp,
                color = TextSecondary
            )

            Spacer(modifier = Modifier.height(16.dp))

            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = CardSurface),
                border = BorderStroke(1.dp, CardBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 22.dp)) {
                    when (authMode) {
                        AuthMode.LOGIN -> {
                            Text("Welcome back", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (isTeacher) "Sign in to manage your classes." else "Sign in to check subjects and mark attendance.",
                                fontSize = 13.sp,
                                color = TextSecondary
                            )

                            Spacer(modifier = Modifier.height(18.dp))

                            RoleSegmentedToggle(
                                isTeacher = isTeacher,
                                onSelect = {
                                    isTeacher = it
                                    resetMessages()
                                }
                            )

                            Spacer(modifier = Modifier.height(16.dp))

                            AuthTextField(
                                value = collegeId,
                                onValueChange = { collegeId = it },
                                placeholder = if (isTeacher) "Employee ID or email" else "USN or college email",
                                imeAction = ImeAction.Next,
                                onNext = { focusManager.moveFocus(FocusDirection.Down) }
                            )

                            Spacer(modifier = Modifier.height(12.dp))

                            AuthPasswordField(
                                value = password,
                                onValueChange = { password = it },
                                placeholder = "Password",
                                visible = passwordVisible,
                                onToggleVisible = { passwordVisible = !passwordVisible },
                                imeAction = ImeAction.Done,
                                onDone = { performLogin() }
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(
                                    onClick = {
                                        resetMessages()
                                        forgotId = collegeId
                                        forgotEmail = ""
                                        resetToken = null
                                        authMode = AuthMode.FORGOT_PASSWORD
                                    },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    Text("Forgot password?", fontSize = 12.5.sp, color = AccentLink, fontWeight = FontWeight.Medium)
                                }
                            }

                            AuthStatusMessages(errorMessage = errorMessage, infoMessage = infoMessage, showColdStartHint = showColdStartHint)

                            Spacer(modifier = Modifier.height(10.dp))

                            Button(
                                onClick = { performLogin() },
                                enabled = !isLoading && collegeId.isNotBlank() && password.isNotBlank(),
                                shape = RoundedCornerShape(18.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AccentGold,
                                    disabledContainerColor = ButtonPrimaryDisabled
                                ),
                                modifier = Modifier.fillMaxWidth().height(50.dp)
                            ) {
                                val ctaEnabled = !isLoading && collegeId.isNotBlank() && password.isNotBlank()
                                if (isLoading) {
                                    CircularProgressIndicator(color = TextPrimary, strokeWidth = 2.5.dp, modifier = Modifier.size(22.dp))
                                } else {
                                    Text(
                                        text = "Let's go",
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (ctaEnabled) OnGold else TextSecondary
                                    )
                                }
                            }
                        }

                        AuthMode.REGISTER -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        resetMessages()
                                        authMode = AuthMode.LOGIN
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Column {
                                    Text("Create Account", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                                    Text("7th Semester · CSE", fontSize = 12.sp, color = TextSecondary)
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            RoleSegmentedToggle(
                                isTeacher = isTeacher,
                                onSelect = {
                                    isTeacher = it
                                    resetMessages()
                                }
                            )

                            Spacer(modifier = Modifier.height(14.dp))

                            AuthTextField(
                                value = regName,
                                onValueChange = { regName = it },
                                placeholder = "Full Name",
                                imeAction = ImeAction.Next,
                                onNext = { focusManager.moveFocus(FocusDirection.Down) }
                            )
                            Spacer(modifier = Modifier.height(10.dp))

                            AuthTextField(
                                value = regId,
                                onValueChange = { regId = it },
                                placeholder = if (isTeacher) "Employee ID (e.g. T102)" else "USN (e.g. 24CS410)",
                                imeAction = ImeAction.Next,
                                onNext = { focusManager.moveFocus(FocusDirection.Down) }
                            )
                            Spacer(modifier = Modifier.height(10.dp))

                            AuthTextField(
                                value = regEmail,
                                onValueChange = { regEmail = it },
                                placeholder = "College Email",
                                keyboardType = KeyboardType.Email,
                                imeAction = ImeAction.Next,
                                onNext = { focusManager.moveFocus(FocusDirection.Down) }
                            )
                            Spacer(modifier = Modifier.height(10.dp))

                            AuthPasswordField(
                                value = regPassword,
                                onValueChange = { regPassword = it },
                                placeholder = "Password (min 6 chars)",
                                visible = regPasswordVisible,
                                onToggleVisible = { regPasswordVisible = !regPasswordVisible },
                                imeAction = ImeAction.Done,
                                onDone = { focusManager.clearFocus() }
                            )

                            if (!isTeacher) {
                                Spacer(modifier = Modifier.height(12.dp))
                                Text("Division", fontSize = 12.sp, color = TextSecondary)
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("A", "B").forEach { div ->
                                        val selected = regDivision == div
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .background(if (selected) BrandBlue else InputSurface, RoundedCornerShape(10.dp))
                                                .border(1.dp, if (selected) BrandAccent else InputBorder, RoundedCornerShape(10.dp))
                                                .clickable { regDivision = div }
                                                .padding(vertical = 8.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text("Div $div", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = if (selected) TextPrimary else TextSecondary)
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = if (isTeacher) "Subjects You Teach" else "Select Your 7th Sem Subjects",
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                            Spacer(modifier = Modifier.height(6.dp))

                            if (isLoadingCourses) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = BrandBlue)
                            } else if (availableCourses.isEmpty()) {
                                TextButton(onClick = { loadCoursesForRegister() }) {
                                    Text("Tap to load subjects", fontSize = 12.sp, color = AccentLink)
                                }
                            } else {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    availableCourses.forEach { c ->
                                        val checked = selectedCourseIds.contains(c.id)
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .background(
                                                    if (checked) BrandBlue.copy(alpha = 0.22f) else InputSurface,
                                                    RoundedCornerShape(10.dp)
                                                )
                                                .border(
                                                    1.dp,
                                                    if (checked) BrandBlue else InputBorder,
                                                    RoundedCornerShape(10.dp)
                                                )
                                                .clickable {
                                                    selectedCourseIds = if (checked) {
                                                        selectedCourseIds - c.id
                                                    } else {
                                                        selectedCourseIds + c.id
                                                    }
                                                }
                                                .padding(horizontal = 10.dp, vertical = 7.dp)
                                        ) {
                                            if (checked) {
                                                Icon(Icons.Default.Check, contentDescription = null, tint = BrandAccent, modifier = Modifier.size(14.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                            }
                                            Text(
                                                text = c.code,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (checked) TextPrimary else TextSecondary
                                            )
                                        }
                                    }
                                }
                            }

                            AuthStatusMessages(errorMessage = errorMessage, infoMessage = infoMessage, showColdStartHint = showColdStartHint)

                            Spacer(modifier = Modifier.height(16.dp))

                            Button(
                                onClick = { performRegister() },
                                enabled = !isLoading,
                                shape = RoundedCornerShape(18.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ButtonPrimary,
                                    disabledContainerColor = ButtonPrimaryDisabled
                                ),
                                modifier = Modifier.fillMaxWidth().height(50.dp)
                            ) {
                                if (isLoading) {
                                    CircularProgressIndicator(color = TextPrimary, strokeWidth = 2.5.dp, modifier = Modifier.size(22.dp))
                                } else {
                                    Text("Create Account", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                                }
                            }
                        }

                        AuthMode.FORGOT_PASSWORD -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        resetMessages()
                                        if (resetToken != null) {
                                            resetToken = null
                                        } else {
                                            authMode = AuthMode.LOGIN
                                        }
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Column {
                                    Text("Reset Password", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                                    Text(
                                        text = if (resetToken == null) "Verify your college ID & registered email" else "Choose your new password",
                                        fontSize = 12.sp,
                                        color = TextSecondary
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            if (resetToken == null) {
                                AuthTextField(
                                    value = forgotId,
                                    onValueChange = { forgotId = it },
                                    placeholder = "USN or Employee ID",
                                    imeAction = ImeAction.Next,
                                    onNext = { focusManager.moveFocus(FocusDirection.Down) }
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                AuthTextField(
                                    value = forgotEmail,
                                    onValueChange = { forgotEmail = it },
                                    placeholder = "Registered College Email",
                                    keyboardType = KeyboardType.Email,
                                    imeAction = ImeAction.Done,
                                    onDone = { performForgotVerify() }
                                )

                                AuthStatusMessages(errorMessage = errorMessage, infoMessage = infoMessage, showColdStartHint = showColdStartHint)

                                Spacer(modifier = Modifier.height(16.dp))

                                Button(
                                    onClick = { performForgotVerify() },
                                    enabled = !isLoading && forgotId.isNotBlank() && forgotEmail.isNotBlank(),
                                    shape = RoundedCornerShape(18.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ButtonPrimary,
                                        disabledContainerColor = ButtonPrimaryDisabled
                                    ),
                                    modifier = Modifier.fillMaxWidth().height(50.dp)
                                ) {
                                    if (isLoading) {
                                        CircularProgressIndicator(color = TextPrimary, strokeWidth = 2.5.dp, modifier = Modifier.size(22.dp))
                                    } else {
                                        Text("Verify Account", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                                    }
                                }
                            } else {
                                AuthPasswordField(
                                    value = newPassword,
                                    onValueChange = { newPassword = it },
                                    placeholder = "New Password (min 6 chars)",
                                    visible = newPasswordVisible,
                                    onToggleVisible = { newPasswordVisible = !newPasswordVisible },
                                    imeAction = ImeAction.Next,
                                    onNext = { focusManager.moveFocus(FocusDirection.Down) }
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                AuthPasswordField(
                                    value = confirmNewPassword,
                                    onValueChange = { confirmNewPassword = it },
                                    placeholder = "Confirm New Password",
                                    visible = newPasswordVisible,
                                    onToggleVisible = { newPasswordVisible = !newPasswordVisible },
                                    imeAction = ImeAction.Done,
                                    onDone = { performResetPassword() }
                                )

                                AuthStatusMessages(errorMessage = errorMessage, infoMessage = infoMessage, showColdStartHint = showColdStartHint)

                                Spacer(modifier = Modifier.height(16.dp))

                                Button(
                                    onClick = { performResetPassword() },
                                    enabled = !isLoading && newPassword.isNotBlank() && confirmNewPassword.isNotBlank(),
                                    shape = RoundedCornerShape(18.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ButtonPrimary,
                                        disabledContainerColor = ButtonPrimaryDisabled
                                    ),
                                    modifier = Modifier.fillMaxWidth().height(50.dp)
                                ) {
                                    if (isLoading) {
                                        CircularProgressIndicator(color = TextPrimary, strokeWidth = 2.5.dp, modifier = Modifier.size(22.dp))
                                    } else {
                                        Text("Save New Password", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (authMode == AuthMode.LOGIN) {
                Text(
                    text = "New user? Create an account",
                    color = AccentLink,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clickable {
                            resetMessages()
                            authMode = AuthMode.REGISTER
                            loadCoursesForRegister()
                        }
                        .padding(vertical = 6.dp, horizontal = 8.dp)
                )
            } else {
                Text(
                    text = "Already have an account? Sign in",
                    color = AccentLink,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clickable {
                            resetMessages()
                            resetToken = null
                            authMode = AuthMode.LOGIN
                        }
                        .padding(vertical = 6.dp, horizontal = 8.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun RoleSegmentedToggle(
    isTeacher: Boolean,
    onSelect: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp)
            .background(SegmentTrack, RoundedCornerShape(14.dp))
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val teacherBg by animateColorAsState(if (isTeacher) SegmentActive else Color.Transparent, label = "tBg")
        val teacherText by animateColorAsState(if (isTeacher) TextPrimary else TextMuted, label = "tTxt")
        val studentBg by animateColorAsState(if (!isTeacher) SegmentActive else Color.Transparent, label = "sBg")
        val studentText by animateColorAsState(if (!isTeacher) TextPrimary else TextMuted, label = "sTxt")

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(teacherBg, RoundedCornerShape(10.dp))
                .clickable { onSelect(true) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (isTeacher) {
                Icon(Icons.Default.Check, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text("Teacher", fontSize = 13.5.sp, fontWeight = if (isTeacher) FontWeight.SemiBold else FontWeight.Medium, color = teacherText)
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(studentBg, RoundedCornerShape(10.dp))
                .clickable { onSelect(false) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (!isTeacher) {
                Icon(Icons.Default.Check, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text("Student", fontSize = 13.5.sp, fontWeight = if (!isTeacher) FontWeight.SemiBold else FontWeight.Medium, color = studentText)
        }
    }
}

@Composable
private fun AuthTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    onNext: () -> Unit = {},
    onDone: () -> Unit = {}
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, fontSize = 14.sp, color = TextMuted) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
        keyboardActions = KeyboardActions(onNext = { onNext() }, onDone = { onDone() }),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = InputSurface,
            unfocusedContainerColor = InputSurface,
            focusedBorderColor = InputBorderFocused,
            unfocusedBorderColor = InputBorder,
            focusedTextColor = TextPrimary,
            unfocusedTextColor = TextPrimary,
            cursorColor = BrandBlue
        )
    )
}

@Composable
private fun AuthPasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    visible: Boolean,
    onToggleVisible: () -> Unit,
    imeAction: ImeAction = ImeAction.Done,
    onNext: () -> Unit = {},
    onDone: () -> Unit = {}
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, fontSize = 14.sp, color = TextMuted) },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = onToggleVisible) {
                Icon(
                    imageVector = if (visible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                    contentDescription = if (visible) "Hide password" else "Show password",
                    tint = TextMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
        keyboardActions = KeyboardActions(onNext = { onNext() }, onDone = { onDone() }),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = InputSurface,
            unfocusedContainerColor = InputSurface,
            focusedBorderColor = InputBorderFocused,
            unfocusedBorderColor = InputBorder,
            focusedTextColor = TextPrimary,
            unfocusedTextColor = TextPrimary,
            cursorColor = BrandBlue
        )
    )
}

@Composable
private fun AuthStatusMessages(errorMessage: String?, infoMessage: String?, showColdStartHint: Boolean = false) {
    if (showColdStartHint) {
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "Waking cloud server (first launch after idle may take ~20–30s)...",
            color = TextSecondary,
            fontSize = 12.sp,
            lineHeight = 16.sp
        )
    }
    if (!errorMessage.isNullOrBlank()) {
        Spacer(modifier = Modifier.height(10.dp))
        Text(errorMessage, color = ErrorRed, fontSize = 12.5.sp, lineHeight = 16.sp)
    }
    if (!infoMessage.isNullOrBlank()) {
        Spacer(modifier = Modifier.height(10.dp))
        Text(infoMessage, color = SuccessGreen, fontSize = 12.5.sp, lineHeight = 16.sp)
    }
}

private fun <T> parseAuthApiError(res: retrofit2.Response<T>, fallback: String): String {
    val errJson = try { res.errorBody()?.string() } catch (_: Exception) { null }
    val parsed = try {
        errJson?.let { Gson().fromJson(it, SimpleApiResponse::class.java)?.message }
    } catch (_: Exception) { null }
    return parsed ?: "$fallback (${res.code()})"
}
