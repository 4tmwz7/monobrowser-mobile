package com.voluene.monobrowser.ui.onboarding

import android.app.role.RoleManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.SearchEngine
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.cutoutPadding
import com.voluene.monobrowser.ui.common.maxWidth
import com.voluene.monobrowser.ui.common.rememberWindowClass
import com.voluene.monobrowser.ui.theme.LocalUiTokens
import com.voluene.monobrowser.ui.theme.accent

/** Whether this app is the system's default browser (the browser role on API 29+, else who opens a web link). */
object DefaultBrowser {
    fun isDefault(context: android.content.Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = context.getSystemService(RoleManager::class.java)
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_BROWSER)) return@runCatching roles.isRoleHeld(RoleManager.ROLE_BROWSER)
        }
        val probe = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        context.packageManager.resolveActivity(probe, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == context.packageName
    }.getOrDefault(false)
}

/**
 * Returns an action that asks Android to make this app the default browser: the ROLE_BROWSER request dialog on
 * API 29+ (needs `startActivityForResult`), otherwise (or when unavailable / already held) the default-apps settings.
 */
@Composable
fun rememberDefaultBrowserRequest(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    return remember(context) {
        {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val roles = context.getSystemService(RoleManager::class.java)
                if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_BROWSER) && !roles.isRoleHeld(RoleManager.ROLE_BROWSER)) {
                    roles.createRequestRoleIntent(RoleManager.ROLE_BROWSER)
                } else {
                    Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
                }
            } else {
                Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
            }
            runCatching { launcher.launch(intent) }.onFailure { runCatching { launcher.launch(Intent(Settings.ACTION_SETTINGS)) } }
        }
    }
}

/**
 * First-launch welcome flow (shown once, skippable): language, look (MATERIAL / MONO, applied at once, so the rest of the
 * flow is already in the chosen style), colours (light / dark and palette, applied at once too), search engine, address bar (position + floating / docked), gestures (NEW / CLASSIC
 * with an animated demo) and default browser. Every choice is applied immediately; [onFinish] marks the flow as done.
 */
@Composable
fun OnboardingScreen(
    settings: AppSettings, onChange: ((AppSettings) -> AppSettings) -> Unit, onFinish: () -> Unit,
    /** False when the flow is shown again from the settings: the user's look is kept until they pick another one. */
    firstRun: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val requestDefault = rememberDefaultBrowserRequest()
    var step by rememberSaveable { mutableIntStateOf(0) }
    // A new installation starts in MATERIAL: set once when the flow starts (not on reaching the "look" page, which flashed
    // the old style for a frame). A flow restored in a later step keeps whatever was chosen.
    var lookSeeded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!lookSeeded) {
            lookSeeded = true
            if (firstRun && step == 0) onChange { OnboardingLogic.seedLook(it, Build.VERSION.SDK_INT) }
        }
    }
    // The custom search address typed on the "search" page; the page cannot be left while that row holds no valid address.
    var customOpen by rememberSaveable { mutableStateOf(settings.searchEngine == SearchEngine.CUSTOM) }
    var customText by rememberSaveable { mutableStateOf(OnboardingLogic.customFieldInitial(settings)) }
    val nextBlocked = OnboardingSteps.stepAt(step) == OnboardingStep.SEARCH && OnboardingLogic.searchBlocked(customOpen, customText, settings)
    BackHandler(enabled = step > 0) { step = OnboardingSteps.prev(step) }
    BackHandler(enabled = step == 0, onBack = onFinish)

    // Wide windows: one centred column of readable width (the progress line stays full width).
    val maxWidth = rememberWindowClass().contentMaxWidthDp
    Column(
        Modifier.fillMaxSize().background(scheme.background).statusBarsPadding().navigationBarsPadding().imePadding().cutoutPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.maxWidth(maxWidth).padding(start = 16.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.onboarding_step, step + 1, OnboardingSteps.COUNT),
                color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
                modifier = Modifier.weight(1f),
            )
            MonoButton(stringResource(R.string.onboarding_skip), onFinish)
        }
        ProgressLine(step)
        AnimatedContent(
            targetState = step,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            transitionSpec = {
                if (!tokens.isMaterial) {
                    // MONO: pages switch at once, as they always did.
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    val d = OnboardingSteps.direction(initialState, targetState)
                    val m = tokens.motion
                    (slideInHorizontally(m.slideSpring) { w -> w / 4 * d } + fadeIn(tween(m.fadeInMs))) togetherWith
                        (slideOutHorizontally(m.exitTween<IntOffset>()) { w -> -w / 4 * d } + fadeOut(tween(m.fadeOutMs)))
                }
            },
            label = "onboardingPage",
        ) { index ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.maxWidth(maxWidth).verticalScroll(rememberScrollState()).selectableGroup().padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    when (OnboardingSteps.stepAt(index)) {
                        OnboardingStep.LANGUAGE -> LanguagePage(settings, onChange)
                        OnboardingStep.LOOK -> LookPage(settings, onChange)
                        OnboardingStep.COLORS -> ColorsPage(settings, onChange)
                        OnboardingStep.SEARCH -> SearchPage(settings, onChange, customOpen, { customOpen = it }, customText, { customText = it })
                        OnboardingStep.BAR -> BarPage(settings, onChange)
                        OnboardingStep.GESTURES -> GesturesPage(settings, onChange)
                        OnboardingStep.DEFAULT_BROWSER -> DefaultBrowserPage(requestDefault)
                    }
                }
            }
        }
        Row(Modifier.maxWidth(maxWidth).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MonoButton(stringResource(R.string.onboarding_back), { step = OnboardingSteps.prev(step) }, Modifier.weight(1f), enabled = step > 0)
            MonoButton(
                stringResource(if (OnboardingSteps.isLast(step)) R.string.onboarding_start else R.string.onboarding_next),
                { if (OnboardingSteps.isLast(step)) onFinish() else step = OnboardingSteps.next(step) },
                Modifier.weight(1f), enabled = !nextBlocked, inverted = true,
            )
        }
    }
}

/** The thin progress line under the header: a hard 2 dp line in MONO, a soft rounded one that glides in MATERIAL. */
@Composable
private fun ProgressLine(step: Int) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val target = (step + 1) / OnboardingSteps.COUNT.toFloat()
    val accentFill = accent.fill
    val fraction by animateFloatAsState(target, if (tokens.isMaterial) tokens.motion.settleSpring else snap(), label = "onboardingProgress")
    if (tokens.isMaterial) {
        val track = RoundedCornerShape(50)
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp).height(4.dp).clip(track).background(scheme.onBackground.copy(alpha = 0.12f))) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).clip(track).background(accentFill))
        }
    } else {
        Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(2.dp).background(scheme.outlineVariant)) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(2.dp).background(accentFill))
        }
    }
}

