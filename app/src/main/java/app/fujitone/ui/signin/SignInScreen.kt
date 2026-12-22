package app.fujitone.ui.signin

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fujitone.R
import app.fujitone.auth.SignedIn
import app.fujitone.core.CoreError
import app.fujitone.core.CoreResult
import app.fujitone.core.FujitoneCore
import app.fujitone.sharedui.resources.Res
import app.fujitone.sharedui.resources.ic_logo
import app.fujitone.ui.icons.FujitoneIcons
import app.fujitone.ui.player.MESH_CYCLE_MILLIS
import app.fujitone.ui.player.MeshGradientBackground
import app.fujitone.ui.player.WelcomeMeshPalettes
import app.fujitone.ui.player.cyclingMeshPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import java.util.Locale

/**
 * The sign-in gate's waiting room: shown while the Go core is asked whether an
 * Apple Account session already exists, so the app never flashes the sign-in
 * screen at somebody who is signed in (or the tabs at somebody who is not).
 *
 * Always drawn dark, like the sign-in screen that may follow: the mesh is
 * colour, and white type is what sits on colour.
 */
@Composable
fun SessionSplash(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        MeshGradientBackground(
            palette = WelcomeMeshPalettes.first(),
            modifier = Modifier.fillMaxSize(),
            continuous = true,
            driftMillis = 6_000,
            colorFadeMillis = MESH_CYCLE_MILLIS,
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.05f),
                        0.55f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.45f),
                    ),
                ),
        )
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Image(
                painter = painterResource(Res.drawable.ic_logo),
                contentDescription = stringResource(R.string.app_name),
                modifier = Modifier.size(width = 92.dp, height = 60.dp),
            )
            Spacer(Modifier.height(28.dp))
            Text(
                text = stringResource(R.string.signin_checking_session),
                style = MaterialTheme.typography.titleMedium,
                fontSize = 17.sp,
                color = Color.White.copy(alpha = 0.85f),
            )
            Spacer(Modifier.height(20.dp))
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                color = Color.White.copy(alpha = 0.8f),
                strokeWidth = 2.dp,
            )
        }
    }
}

private enum class SignInStep { ACCOUNT, PASSWORD, CODE }

/**
 * The only door into Fujitone: Apple Account, password, then the six-digit
 * verification code when Apple asks for one. No account creation, no "not
 * now", no guest — without a signed-in Apple Music account there is nothing
 * the app can show.
 *
 * The credential work runs in the Go core ([FujitoneCore.startLogin] /
 * [submitTwoFactor]); this screen only collects it and turns the core's typed
 * errors into something a person can act on.
 */
@Composable
fun SignInScreen(
    onSignedIn: () -> Unit,
    modifier: Modifier = Modifier,
    /** Shown as a back button on the account step, for adding another account to a signed-in app. */
    onCancel: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val palette = cyclingMeshPalette(WelcomeMeshPalettes)

    var step by remember { mutableStateOf(SignInStep.ACCOUNT) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var loginId by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    fun msg(id: Int): String = context.getString(id)

    suspend fun coreOrNull(): FujitoneCore? = withContext(Dispatchers.IO) {
        runCatching { FujitoneCore.get(context) }.getOrNull()
    }

    suspend fun finishSignIn() {
        withContext(Dispatchers.IO) { SignedIn.refresh(context) }
        notice = null
        error = null
        onSignedIn()
    }

    fun submitCredentials(resend: Boolean) {
        if (busy) return
        val user = username.trim()
        if (user.isEmpty()) {
            error = msg(R.string.signin_error_account_required)
            return
        }
        if (password.isEmpty()) {
            error = msg(R.string.signin_error_password_required)
            return
        }
        focusManager.clearFocus()
        error = null
        notice = null
        busy = true
        scope.launch {
            val core = coreOrNull()
            if (core == null) {
                busy = false
                error = msg(R.string.signin_error_core_unavailable)
                return@launch
            }
            val result = runCatching { core.startLogin(user, password) }
                .getOrElse { CoreResult.Err(CoreError("unknown", it.message ?: "Something went wrong.", it.toString())) }
            busy = false
            when (result) {
                is CoreResult.Ok -> {
                    val reply = result.value
                    when {
                        reply.loggedIn -> finishSignIn()
                        reply.needsTwoFactor -> {
                            loginId = reply.loginId
                            code = ""
                            step = SignInStep.CODE
                            if (resend) notice = msg(R.string.signin_code_resent)
                        }
                        else -> error = msg(R.string.something_went_wrong)
                    }
                }
                is CoreResult.Err -> {
                    error = signInErrorMessage(context, result.error)
                }
            }
        }
    }

    fun submitCode() {
        if (busy) return
        val digits = code.filter { it.isDigit() }
        if (digits.length != CODE_LENGTH) {
            error = msg(R.string.signin_error_code_incomplete)
            return
        }
        focusManager.clearFocus()
        error = null
        notice = null
        busy = true
        scope.launch {
            val core = coreOrNull()
            if (core == null) {
                busy = false
                error = msg(R.string.signin_error_core_unavailable)
                return@launch
            }
            val result = runCatching { core.submitTwoFactor(loginId, digits) }
                .getOrElse { CoreResult.Err(CoreError("unknown", it.message ?: "Something went wrong.", it.toString())) }
            busy = false
            when (result) {
                is CoreResult.Ok -> {
                    if (result.value.loggedIn) {
                        finishSignIn()
                    } else {
                        // Apple asked for verification again; keep the code step up.
                        code = ""
                        error = msg(R.string.signin_error_code_wrong)
                    }
                }
                is CoreResult.Err -> {
                    val failure = result.error
                    if (failure.code == "login_not_found") {
                        // The pending sign-in expired or ran out of attempts: the
                        // password is still in hand, so land on the step that can
                        // start a fresh one.
                        step = SignInStep.PASSWORD
                        loginId = ""
                        code = ""
                    }
                    error = signInErrorMessage(context, failure)
                }
            }
        }
    }

    fun leaveCodeStep() {
        val id = loginId
        loginId = ""
        code = ""
        if (id.isNotEmpty()) {
            scope.launch {
                withContext(Dispatchers.IO) {
                    runCatching { FujitoneCore.get(context).cancelLogin(id) }
                }
            }
        }
        step = SignInStep.PASSWORD
        error = null
        notice = null
    }

    fun leavePasswordStep() {
        if (busy) return
        password = ""
        step = SignInStep.ACCOUNT
        error = null
        notice = null
    }

    val goBack: () -> Unit = {
        when (step) {
            SignInStep.CODE -> leaveCodeStep()
            SignInStep.PASSWORD -> leavePasswordStep()
            SignInStep.ACCOUNT -> onCancel?.invoke()
        }
    }

    BackHandler(enabled = step != SignInStep.ACCOUNT || onCancel != null) { goBack() }

    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            // Swallows every touch the form doesn't, so nothing reaches what is
            // underneath, and a tap on the backdrop puts the keyboard away.
            .pointerInput(Unit) { detectTapGestures { focusManager.clearFocus() } },
    ) {
        MeshGradientBackground(
            palette = palette,
            modifier = Modifier.fillMaxSize(),
            trackKey = step,
            continuous = true,
            driftMillis = 6_000,
            colorFadeMillis = MESH_CYCLE_MILLIS,
        )
        // The mesh carries its own light scrim for a player's controls; a form
        // and a full-width button want the foot of it a shade deeper.
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.05f),
                        0.55f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.45f),
                    ),
                ),
        )

        Box(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 28.dp),
            ) {
                Spacer(Modifier.height(20.dp))
                if (step == SignInStep.ACCOUNT) {
                    if (onCancel != null) {
                        BackButton(onCancel)
                        Spacer(Modifier.height(14.dp))
                    } else {
                        Spacer(Modifier.height(36.dp))
                    }
                    Image(
                        painter = painterResource(Res.drawable.ic_logo),
                        contentDescription = null,
                        modifier = Modifier.size(width = 46.dp, height = 30.dp),
                    )
                } else {
                    BackButton(goBack)
                    Spacer(Modifier.height(14.dp))
                    Image(
                        painter = painterResource(Res.drawable.ic_logo),
                        contentDescription = null,
                        modifier = Modifier.size(width = 40.dp, height = 26.dp),
                    )
                }
                Spacer(Modifier.height(24.dp))

                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        val forward = targetState > initialState
                        val slide = tween<IntOffset>(380)
                        (slideInHorizontally(slide) { if (forward) it / 3 else -it / 3 } +
                            fadeIn(tween(300, 80)))
                            .togetherWith(
                                slideOutHorizontally(slide) { if (forward) -it / 3 else it / 3 } +
                                    fadeOut(tween(180)),
                            )
                    },
                    label = "signInStep",
                ) { shown ->
                    // AnimatedContent lays out a single child; the step
                    // composables emit several siblings, so they need a Column
                    // or they stack on top of each other at the top edge.
                    Column(Modifier.fillMaxWidth()) {
                        when (shown) {
                            SignInStep.ACCOUNT -> AccountStep(
                                username = username,
                                onUsernameChange = {
                                    if (!busy) {
                                        username = it
                                        error = null
                                    }
                                },
                                error = error,
                                notice = null,
                                onContinue = {
                                    val user = username.trim()
                                    if (user.isEmpty()) {
                                        error = msg(R.string.signin_error_account_required)
                                    } else {
                                        focusManager.clearFocus()
                                        error = null
                                        notice = null
                                        step = SignInStep.PASSWORD
                                    }
                                },
                            )
                            SignInStep.PASSWORD -> PasswordStep(
                                username = username.trim(),
                                password = password,
                                onPasswordChange = {
                                    if (!busy) {
                                        password = it
                                        error = null
                                    }
                                },
                                error = error,
                                notice = notice,
                                busy = busy,
                                onSubmit = { submitCredentials(resend = false) },
                            )
                            SignInStep.CODE -> CodeStep(
                                code = code,
                                onCodeChange = { raw ->
                                    if (!busy) {
                                        code = raw.filter { it.isDigit() }.take(CODE_LENGTH)
                                        error = null
                                        notice = null
                                    }
                                },
                                error = error,
                                notice = notice,
                                busy = busy,
                                onSubmit = { submitCode() },
                                onResend = { submitCredentials(resend = true) },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

@Composable
private fun AccountStep(
    username: String,
    onUsernameChange: (String) -> Unit,
    error: String?,
    notice: String?,
    onContinue: () -> Unit,
) {
    StepHeader(
        title = stringResource(R.string.signin_account_title),
        subtitle = stringResource(R.string.signin_account_subtitle),
    )
    Spacer(Modifier.height(32.dp))
    SignInField(
        value = username,
        onValueChange = onUsernameChange,
        hint = stringResource(R.string.signin_account_hint),
        keyboardType = KeyboardType.Email,
        imeAction = ImeAction.Next,
        onDone = onContinue,
    )
    Spacer(Modifier.height(14.dp))
    Message(error = error, notice = notice)
    Spacer(Modifier.height(26.dp))
    PillButton(
        label = stringResource(R.string.signin_continue),
        onClick = onContinue,
        enabled = username.isNotBlank(),
    )
}

@Composable
private fun PasswordStep(
    username: String,
    password: String,
    onPasswordChange: (String) -> Unit,
    error: String?,
    notice: String?,
    busy: Boolean,
    onSubmit: () -> Unit,
) {
    StepHeader(
        title = stringResource(R.string.signin_password_title),
        subtitle = stringResource(R.string.signin_password_subtitle, username),
    )
    Spacer(Modifier.height(32.dp))
    SignInField(
        value = password,
        onValueChange = onPasswordChange,
        hint = stringResource(R.string.signin_password_hint),
        keyboardType = KeyboardType.Password,
        imeAction = ImeAction.Done,
        onDone = { if (!busy) onSubmit() },
        enabled = !busy,
        visualTransformation = PasswordVisualTransformation(),
    )
    Spacer(Modifier.height(14.dp))
    Message(error = error, notice = notice)
    Spacer(Modifier.height(26.dp))
    PillButton(
        label = stringResource(R.string.signin_sign_in),
        onClick = onSubmit,
        enabled = password.isNotEmpty() && !busy,
        busy = busy,
    )
}

@Composable
private fun CodeStep(
    code: String,
    onCodeChange: (String) -> Unit,
    error: String?,
    notice: String?,
    busy: Boolean,
    onSubmit: () -> Unit,
    onResend: () -> Unit,
) {
    StepHeader(
        title = stringResource(R.string.signin_code_title),
        subtitle = stringResource(R.string.signin_code_subtitle),
    )
    Spacer(Modifier.height(32.dp))
    SignInField(
        value = code,
        onValueChange = onCodeChange,
        hint = stringResource(R.string.signin_code_hint),
        keyboardType = KeyboardType.NumberPassword,
        imeAction = ImeAction.Done,
        onDone = { if (!busy) onSubmit() },
        enabled = !busy,
        textAlign = TextAlign.Center,
        letterSpacing = 6.sp,
    )
    Spacer(Modifier.height(14.dp))
    Message(error = error, notice = notice)
    Spacer(Modifier.height(26.dp))
    PillButton(
        label = stringResource(R.string.signin_verify),
        onClick = onSubmit,
        enabled = code.length == CODE_LENGTH && !busy,
        busy = busy,
    )
    Spacer(Modifier.height(18.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.signin_didnt_get_code),
            style = MaterialTheme.typography.titleMedium,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (busy) Color.White.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.88f),
            modifier = Modifier
                .clip(CircleShape)
                .clickable(enabled = !busy, onClick = onResend)
                .padding(horizontal = 20.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun StepHeader(title: String, subtitle: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.displayLarge.copy(
            fontSize = 38.sp,
            lineHeight = 42.sp,
            letterSpacing = (-1.1).sp,
        ),
        color = Color.White,
    )
    Spacer(Modifier.height(12.dp))
    Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyLarge,
        fontSize = 17.sp,
        lineHeight = 23.sp,
        color = Color.White.copy(alpha = 0.72f),
    )
}

@Composable
private fun Message(error: String?, notice: String?) {
    val text = error ?: notice ?: return
    val isError = error != null
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color.Black.copy(alpha = 0.32f))
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            color = if (isError) Color(0xFFFFC7C7) else Color.White.copy(alpha = 0.9f),
        )
    }
}

@Composable
private fun SignInField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    keyboardType: KeyboardType,
    imeAction: ImeAction,
    onDone: () -> Unit,
    enabled: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    textAlign: TextAlign = TextAlign.Start,
    letterSpacing: TextUnit = TextUnit.Unspecified,
) {
    val style = MaterialTheme.typography.displayLarge.copy(
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = letterSpacing,
        textAlign = textAlign,
        color = Color.White,
    )
    val centered = textAlign == TextAlign.Center
    Box(
        Modifier
            .fillMaxWidth()
            .height(60.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = if (enabled) 0.14f else 0.09f))
            .padding(horizontal = 24.dp),
        contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart,
    ) {
        if (value.isEmpty()) {
            Text(
                text = hint,
                style = style,
                color = Color.White.copy(alpha = 0.38f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = textAlign,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            textStyle = style,
            cursorBrush = SolidColor(Color.White),
            visualTransformation = visualTransformation,
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = false,
                keyboardType = keyboardType,
                imeAction = imeAction,
            ),
            keyboardActions = KeyboardActions(
                onNext = { onDone() },
                onDone = { onDone() },
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * A full-width capsule, matching the welcome sheet's: white on the mesh for
 * the primary action, with a spinner in place of the label while the core is
 * talking to Apple.
 */
@Composable
private fun PillButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    busy: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(stiffness = 900f), label = "signInPillScale")
    val alpha by animateFloatAsState(if (enabled) 1f else 0.4f, tween(180), label = "signInPillAlpha")
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            }
            .clip(CircleShape)
            .background(Color.White)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled && !busy,
                onClick = onClick,
            ),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                color = Color.Black,
                strokeWidth = 2.dp,
            )
        } else {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                fontSize = 17.sp,
                fontWeight = FontWeight.W700,
                color = Color.Black,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun BackButton(onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.16f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = FujitoneIcons.ChevronRight,
            contentDescription = stringResource(R.string.back),
            tint = Color.White,
            modifier = Modifier
                .size(18.dp)
                .graphicsLayer { scaleX = -1f },
        )
    }
}

private const val CODE_LENGTH = 6

/**
 * Turns a core error into the line the screen shows. The core's own messages
 * are the fallback; the codes the sign-in path can actually hit get wording
 * that says what to do next, and transport failures — which arrive under
 * whatever the HTTP stack called them — are recognised from the detail so a
 * flat connection reads as "no internet" rather than "authentication failed".
 */
internal fun signInErrorMessage(context: Context, error: CoreError): String {
    val detail = error.detail.lowercase(Locale.ROOT)
    val offline = OFFLINE_MARKERS.any { it in detail }
    return when (error.code) {
        "credentials" -> context.getString(R.string.signin_error_credentials)
        "auth_failed" -> when {
            twoFactorUnavailable(detail) -> context.getString(R.string.signin_error_twofactor_off)
            offline -> context.getString(R.string.signin_error_offline)
            else -> context.getString(R.string.signin_error_auth_failed)
        }
        "twofactor_reject" -> context.getString(R.string.signin_error_code_wrong)
        "login_not_found" -> context.getString(R.string.signin_error_expired)
        "login_pending", "login_busy" -> context.getString(R.string.signin_error_busy)
        "account_limit" -> context.getString(R.string.signin_error_account_limit)
        "device_limit" -> context.getString(R.string.signin_error_device_limit)
        "no_subscription" -> context.getString(R.string.signin_error_no_subscription)
        "timeout" -> context.getString(R.string.signin_error_timeout)
        "closed" -> context.getString(R.string.signin_error_core_unavailable)
        "decode" -> context.getString(R.string.something_went_wrong)
        else -> when {
            offline -> context.getString(R.string.signin_error_offline)
            twoFactorUnavailable(detail) -> context.getString(R.string.signin_error_twofactor_off)
            error.message.isNotBlank() -> error.message
            else -> context.getString(R.string.something_went_wrong)
        }
    }
}

private val OFFLINE_MARKERS = listOf(
    "unknownhost",
    "unable to resolve",
    "no address associated",
    "connectexception",
    "connection refused",
    "failed to connect",
    "network is unreachable",
    "no route to host",
    "nodename nor servname",
    "dial tcp",
    "i/o timeout",
    "connect timed out",
    "connection timed out",
    "socket closed",
)

private fun twoFactorUnavailable(detail: String): Boolean {
    val aboutTwoFactor = "two-factor" in detail || "two factor" in detail || "two-step" in detail ||
        "two step" in detail || "2fa" in detail || "twofactor" in detail
    val off = "not enabled" in detail || "disabled" in detail || "not set up" in detail ||
        "not configured" in detail || "turned off" in detail || "not supported" in detail ||
        "cannot be used" in detail
    return aboutTwoFactor && off
}
