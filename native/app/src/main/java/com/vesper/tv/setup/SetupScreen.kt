package com.vesper.tv.setup

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.phone.PhoneService
import com.vesper.tv.trakt.TraktShown
import com.vesper.tv.ui.TraktAsk
import com.vesper.tv.ui.TraktDialog
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.MarkSize
import com.vesper.tv.ui.look.Mode
import com.vesper.tv.ui.look.PillButton
import com.vesper.tv.ui.look.StarGlow
import com.vesper.tv.ui.look.Wordmark
import com.vesper.tv.ui.look.glass
import com.vesper.tv.ui.look.inter
import com.vesper.tv.ui.ValueRow
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay

/**
 * The first-run wizard on the TV (docs/redesign Asistente): Vesper's first start with no config opens it instead of an
 * Inicio with nothing to show, and Ajustes › Configuración opens it again ([again]). [onLook]: Bienvenida's mode, saved
 * as Ajustes saves it; [onDone] once Listo's Ir a Inicio is pressed, [onCancel] when Back leaves a run from Ajustes,
 * [onLater] when a first start's Bienvenida says Ahora no (Inicio with the apps alone: [AppsOnly]).
 */
@Composable
fun SetupScreen(again: Boolean, onLook: (Look) -> Unit, onDone: () -> Unit, onCancel: () -> Unit, onLater: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val host = remember { SetupHostAndroid(context) }
    val model = remember { SetupModel(host, scope, again) }
    DisposableEffect(model) { onDispose { model.close() } }
    // Its states in the log, by name alone: what the TV's checks wait for
    val state = if (model.step == Step.JELLYFIN) model.jellyfin.javaClass.simpleName.lowercase() else model.step.name.lowercase()
    LaunchedEffect(state) { Out.i("setup: $state") }
    LaunchedEffect(Unit) {
        awaitFrame()
        Out.ready("setup")
    }
    SetupContent(model, onLook, onDone = {
        model.close()
        onDone()
    }, onCancel = {
        model.close()
        onCancel()
    }, onLater = {
        model.close()
        onLater()
    })
}

/**
 * The wizard as [model] has it: the sky, Vesper's name, the steps down the left and the step on show on the right
 * (the shots draw it with invented states). Back goes a state back; on Bienvenida it is the TV's own Back on a first
 * start (Vesper as the home keeps it), and closes a run from Ajustes. A first start's Bienvenida offers Ahora no ([onLater]).
 */
@Composable
internal fun SetupContent(model: SetupModel, onLook: (Look) -> Unit, onDone: () -> Unit, onCancel: () -> Unit,
                          onLater: () -> Unit = {}) {
    val look = LocalLook.current
    val colors = remember(look) { SetupColors(look) }
    // Whether the wizard took the last Back's press: its release goes the same way, so Android never acts on a Back
    // the wizard used (nor the wizard on one it let go)
    val tookBack = remember { booleanArrayOf(false) }
    // Conectar Trakt's dialog over the wizard (the Trakt step's Conectar): it takes the keys and its own Back
    var traktAsking by remember { mutableStateOf(false) }
    Box(Modifier
        .fillMaxSize()
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            if (event.key != Key.Back) return@onPreviewKeyEvent false
            if (traktAsking) {
                // The dialog's: its release, once it has gone, is the wizard's to swallow
                if (event.type == KeyEventType.KeyDown) tookBack[0] = true
                return@onPreviewKeyEvent false
            }
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent tookBack[0]
            tookBack[0] = when (model.back()) {
                SetupModel.Back.HANDLED -> true
                SetupModel.Back.CLOSE -> {
                    onCancel()
                    true
                }
                SetupModel.Back.LEAVE -> false
            }
            tookBack[0]
        }) {
        SkyGround()
        Row(Modifier.offset(120.dp, 72.dp).height(54.dp), verticalAlignment = Alignment.CenterVertically) {
            Wordmark(54, 9, 13f, 8, colors.title, glow = StarGlow(10f, 2f, .75f), light = look.light)
            Spacer(Modifier.width(18.dp))
            BasicText(stringResource(R.string.setup_title), style = inter(22, 560, colors.title.copy(alpha = .7f)), maxLines = 1)
        }
        Steps(model, colors)
        Box(Modifier
            .offset(660.dp, 176.dp)
            .size(1140.dp, 820.dp)
            .drawBehind { glass(look, 36.dp.toPx()) }
            .focusGroup()) {
            val kind = if (model.step == Step.JELLYFIN) model.jellyfin.javaClass.name else model.step.name
            key(kind) {
                Arrive {
                    when (model.step) {
                        Step.WELCOME -> Welcome(model, onLook, onLater)
                        Step.JELLYFIN -> Jellyfin(model)
                        Step.KEYS -> Keys(model)
                        Step.TRAKT -> TraktStep(model, traktAsking, onConnect = { traktAsking = true })
                        Step.PHONE -> PhoneStep(model)
                        Step.DONE -> Done(model, onDone)
                    }
                }
            }
        }
        if (traktAsking) TraktDialog(TraktAsk.SIGN_IN) { traktAsking = false }
    }
}

/** The steps down the left, and the word that everything can change later. */
@Composable
private fun Steps(model: SetupModel, colors: SetupColors) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val config = model.config
    val signedIn = model.signedIn != null || (model.again && config != null)
    val keys = KeyKind.entries.count { it.of(config) != null }
    val context = LocalContext.current
    val trakt = remember { VesperApp.of(context).trakt }
    val traktOn = remember(trakt.version, model.step) { trakt.shown().state == TraktShown.State.CONNECTED }
    val phone by PhoneService.state.collectAsState()
    val mode = stringResource(when (look.mode) {
        Mode.OSCURO -> R.string.mode_oscuro
        Mode.NEGRO -> R.string.mode_negro
        Mode.CLARO -> R.string.mode_claro
    })
    Box(Modifier
        .offset(120.dp, 176.dp)
        .size(500.dp, 820.dp)
        .drawBehind { glass(look, 36.dp.toPx()) }
        .padding(start = 22.dp, end = 22.dp, top = 30.dp, bottom = 30.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val step = model.step
            StepRow(1, stringResource(R.string.setup_step_welcome),
                if (step > Step.WELCOME) stringResource(R.string.setup_step_welcome_done, mode) else stringResource(R.string.setup_step_welcome_sub),
                done = step > Step.WELCOME, current = step == Step.WELCOME, colors = colors)
            StepRow(2, stringResource(R.string.setup_step_jellyfin),
                stringResource(if (signedIn && step > Step.WELCOME) R.string.setup_step_jellyfin_done else R.string.setup_step_jellyfin_sub),
                done = step > Step.JELLYFIN, current = step == Step.JELLYFIN, colors = colors)
            StepRow(3, stringResource(R.string.setup_step_keys),
                if (step > Step.KEYS) stringResource(R.string.setup_step_keys_done, keys, KeyKind.entries.size)
                else stringResource(R.string.setup_step_keys_sub),
                done = step > Step.KEYS, current = step == Step.KEYS, colors = colors)
            // Trakt and the phone: checked when done, numbered and "in Ajustes" when passed by
            StepRow(4, stringResource(R.string.setup_step_trakt), stringResource(when {
                traktOn -> R.string.setup_step_trakt_done
                step > Step.TRAKT -> R.string.setup_step_later
                else -> R.string.setup_step_trakt_sub
            }), done = traktOn && step > Step.TRAKT, current = step == Step.TRAKT, colors = colors)
            StepRow(5, stringResource(R.string.setup_step_phone), stringResource(when {
                phone.paired > 0 -> R.string.setup_step_phone_done
                step > Step.PHONE -> R.string.setup_step_later
                else -> R.string.setup_step_phone_sub
            }), done = phone.paired > 0 && step > Step.PHONE, current = step == Step.PHONE, colors = colors)
            StepRow(6, stringResource(R.string.setup_step_done), stringResource(R.string.setup_step_done_sub),
                done = false, current = step == Step.DONE, colors = colors)
        }
        BasicText(stringResource(R.string.setup_later), style = styles.sheetNote.copy(color = colors.quiet),
            modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 20.dp))
    }
}

/** A state's content coming in: from nothing and 12 px lower, in 220 ms. */
@Composable
private fun Arrive(content: @Composable () -> Unit) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(220, easing = FastOutSlowInEasing)) }
    Box(Modifier.fillMaxSize().graphicsLayer {
        alpha = shown.value
        translationY = 12.dp.toPx() * (1f - shown.value)
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) { content() }
}

/** The right side's frame: the step's line, its title, what to do; then [body], and the buttons at its foot. */
@Composable
private fun Page(eyebrow: String, title: String, text: String?, buttons: @Composable () -> Unit,
                 body: @Composable ColumnScope.() -> Unit = {}) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val colors = remember(look) { SetupColors(look) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = 64.dp, end = 64.dp, top = 56.dp)) {
            BasicText(eyebrow.uppercase(), style = styles.eyebrow.copy(color = colors.meta), maxLines = 1)
            Spacer(Modifier.height(14.dp))
            BasicText(title, style = inter(54, 720, colors.title, line = 62, tracking = -0.02f), maxLines = 2)
            if (text != null) {
                Spacer(Modifier.height(16.dp))
                BasicText(text, style = inter(25, 420, colors.body, line = 36), modifier = Modifier.width(900.dp))
            }
            body()
        }
        Row(Modifier.align(Alignment.BottomStart).padding(start = 64.dp, bottom = 56.dp).focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(16.dp)) { buttons() }
    }
}

/** Takes the focus to [requester] a frame after this state is drawn. */
@Composable
private fun FocusFirst(requester: FocusRequester) {
    LaunchedEffect(requester) {
        awaitFrame()
        runCatching { requester.requestFocus() }
    }
}

@Composable
private fun eyebrow(step: Step): String = stringResource(R.string.setup_eyebrow, step.ordinal + 1, Step.entries.size,
    stringResource(when (step) {
        Step.WELCOME -> R.string.setup_step_welcome
        Step.JELLYFIN -> R.string.setup_step_jellyfin
        Step.KEYS -> R.string.setup_step_keys
        Step.TRAKT -> R.string.setup_step_trakt
        Step.PHONE -> R.string.setup_step_phone
        Step.DONE -> R.string.setup_step_done
    }))

/**
 * Bienvenida: what the wizard does, and the mode, which every screen follows at once. On a first start, Ahora no beside
 * Empezar: Inicio with the apps alone, for a day the household's Jellyfin cannot be reached ([onLater], [AppsOnly]); a run
 * from Ajustes has Back for it.
 */
@Composable
private fun Welcome(model: SetupModel, onLook: (Look) -> Unit, onLater: () -> Unit) {
    val look = LocalLook.current
    val colors = remember(look) { SetupColors(look) }
    val start = remember { FocusRequester() }
    FocusFirst(start)
    Page(eyebrow(Step.WELCOME), stringResource(R.string.setup_welcome_title), stringResource(R.string.setup_welcome_body),
        buttons = {
            PillButton(stringResource(R.string.setup_start), null, onClick = model::begin, modifier = Modifier.focusRequester(start))
            if (!model.again) PillButton(stringResource(R.string.setup_not_now), null, onClick = onLater)
        }) {
        Spacer(Modifier.height(44.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            for ((mode, label) in listOf(Mode.OSCURO to R.string.mode_oscuro, Mode.NEGRO to R.string.mode_negro,
                    Mode.CLARO to R.string.mode_claro)) {
                PillButton(stringResource(label), if (look.mode == mode) Icons.check else null,
                    onClick = { onLook(Look(mode, look.accentName)) },
                    iconColor = if (look.mode == mode) look.accent else null)
            }
        }
        if (!model.again) {
            Spacer(Modifier.height(48.dp))
            BasicText(stringResource(R.string.ahora_welcome_note), style = inter(21, 520, colors.meta, line = 30),
                modifier = Modifier.width(900.dp))
        }
    }
}

/** The Jellyfin step, by its state. */
@Composable
private fun Jellyfin(model: SetupModel) {
    when (val state = model.jellyfin) {
        is JellyfinState.Finding -> Finding(model, state)
        is JellyfinState.Typing -> Typing(model, state)
        is JellyfinState.Phone -> Phone(model, state)
        is JellyfinState.Checking -> Waiting(stringResource(R.string.setup_checking), Addresses.hostOf(state.address))
        is JellyfinState.Problem -> Problem(model, state)
        is JellyfinState.Code -> Code(model, state)
        is JellyfinState.Password -> Password(model, state)
        is JellyfinState.SigningIn -> Waiting(stringResource(R.string.setup_signing_in), state.server.info.name.ifEmpty { null })
        is JellyfinState.SignedIn -> SignedIn(model, state)
        is JellyfinState.Current -> Current(model, state)
    }
}

@Composable
private fun Finding(model: SetupModel, state: JellyfinState.Finding) {
    val look = LocalLook.current
    val colors = remember(look) { SetupColors(look) }
    val first = remember { FocusRequester() }
    val type = remember { FocusRequester() }
    FocusFirst(if (state.found.isNotEmpty()) first else type)
    val text = when {
        state.searching -> stringResource(R.string.setup_find_searching)
        state.found.isEmpty() -> stringResource(R.string.setup_find_none)
        else -> stringResource(R.string.setup_find_found)
    }
    Page(eyebrow(Step.JELLYFIN), stringResource(R.string.setup_find_title), text, buttons = {
        PillButton(stringResource(R.string.setup_type), null, onClick = model::type, modifier = Modifier.focusRequester(type))
        PillButton(stringResource(R.string.setup_from_phone), Icons.phone, onClick = { model.phone(PhoneAsk.ADDRESS) })
        if (!state.searching) PillButton(stringResource(R.string.setup_search_again), Icons.search, onClick = model::find)
    }) {
        Spacer(Modifier.height(40.dp))
        if (state.searching) {
            Box(Modifier.size(900.dp, 160.dp), contentAlignment = Alignment.CenterStart) {
                LoadingMark(true, Modifier.size(56.dp), size = MarkSize.MEDIUM, color = colors.title)
            }
        }
        Column(Modifier.width(900.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            state.found.take(4).forEachIndexed { index, server ->
                ValueRow(server.name.ifEmpty { stringResource(R.string.setup_found_unnamed) }, Addresses.hostOf(server.address),
                    (if (index == 0) Modifier.focusRequester(first) else Modifier).focusProperties {
                        if (index == 0) up = FocusRequester.Cancel
                    }) { model.pick(server) }
            }
        }
    }
}

@Composable
private fun Typing(model: SetupModel, state: JellyfinState.Typing) {
    var address by remember { mutableStateOf(state.last) }
    val field = remember { FocusRequester() }
    FocusFirst(field)
    Page(eyebrow(Step.JELLYFIN), stringResource(R.string.setup_type_title), stringResource(R.string.setup_type_body), buttons = {
        PillButton(stringResource(R.string.setup_connect), null, onClick = { model.connect(address) })
        PillButton(stringResource(R.string.setup_from_phone), Icons.phone, onClick = { model.phone(PhoneAsk.ADDRESS) })
    }) {
        Spacer(Modifier.height(44.dp))
        SetupField(address, { address = it }, stringResource(R.string.setup_phone_address_label),
            stringResource(R.string.setup_address_hint), focus = field, uri = true, onDone = { model.connect(address) })
    }
}

@Composable
private fun Phone(model: SetupModel, state: JellyfinState.Phone) {
    val look = LocalLook.current
    val colors = remember(look) { SetupColors(look) }
    val first = remember { FocusRequester() }
    FocusFirst(first)
    val page = state.page
    val title = when {
        state.locked -> stringResource(R.string.setup_phone_locked_title)
        page == null -> stringResource(R.string.setup_phone_none_title)
        state.ask == PhoneAsk.ACCOUNT -> stringResource(R.string.setup_phone_title_account)
        else -> stringResource(R.string.setup_phone_title_address)
    }
    val text = when {
        state.locked -> stringResource(R.string.setup_phone_locked_body)
        page == null -> stringResource(R.string.setup_phone_none_body)
        else -> stringResource(R.string.setup_phone_body)
    }
    Page(eyebrow(Step.JELLYFIN), title, text, buttons = {
        if (state.locked) {
            PillButton(stringResource(R.string.setup_phone_new_page), Icons.phone, onClick = { model.phone(state.ask) },
                modifier = Modifier.focusRequester(first))
        }
        PillButton(stringResource(R.string.setup_type_here), Icons.keyboard,
            onClick = { if (state.ask == PhoneAsk.ACCOUNT) model.password() else model.type() },
            modifier = if (state.locked) Modifier else Modifier.focusRequester(first))
    }) {
        if (page != null && !state.locked) {
            Spacer(Modifier.height(40.dp))
            PhoneBlock(page, colors)
        }
    }
}

/** The phone's page: its QR code, its address to type, the code, and the wait. */
@Composable
private fun PhoneBlock(page: PhoneShown, colors: SetupColors) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        QrTile(page.url, side = 300)
        Spacer(Modifier.width(48.dp))
        Column {
            BasicText(page.address.removePrefix("http://"), style = inter(30, 600, colors.title, tabular = true), maxLines = 1)
            Spacer(Modifier.height(18.dp))
            BasicText(stringResource(R.string.setup_phone_code, page.code.chunked(3).joinToString(" ")),
                style = inter(44, 700, colors.title, tabular = true, tracking = .04f), maxLines = 1)
            Spacer(Modifier.height(28.dp))
            StatusLine(stringResource(R.string.setup_phone_waiting), colors)
        }
    }
}

/** A wait with nothing to press: what is happening, and the loading mark. */
@Composable
private fun Waiting(title: String, about: String?) {
    val look = LocalLook.current
    val colors = remember(look) { SetupColors(look) }
    Page(eyebrow(Step.JELLYFIN), title, about, buttons = {}) {
        Spacer(Modifier.height(48.dp))
        LoadingMark(true, Modifier.size(56.dp), size = MarkSize.MEDIUM, color = colors.title)
    }
}

@Composable
private fun Problem(model: SetupModel, state: JellyfinState.Problem) {
    val first = remember { FocusRequester() }
    FocusFirst(first)
    val host = Addresses.hostOf(state.address)
    val (title, text) = when (state.trouble) {
        Trouble.INVALID -> R.string.setup_problem_invalid to stringResource(R.string.setup_problem_invalid_body)
        Trouble.OFFLINE -> R.string.setup_problem_offline to stringResource(R.string.setup_problem_offline_body)
        Trouble.NOT_FOUND -> R.string.setup_problem_not_found to stringResource(R.string.setup_problem_not_found_body, host)
        Trouble.NOT_JELLYFIN -> R.string.setup_problem_not_jellyfin to stringResource(R.string.setup_problem_not_jellyfin_body, host)
        Trouble.INSECURE -> R.string.setup_problem_insecure to stringResource(R.string.setup_problem_insecure_body)
        Trouble.CERTIFICATE -> R.string.setup_problem_certificate to stringResource(R.string.setup_problem_certificate_body, host)
        Trouble.SERVER -> R.string.setup_problem_server to stringResource(R.string.setup_problem_server_body)
    }
    Page(eyebrow(Step.JELLYFIN), stringResource(title), text, buttons = {
        if (state.trouble != Trouble.INVALID && state.trouble != Trouble.INSECURE) {
            PillButton(stringResource(R.string.setup_try_again), null, onClick = { model.connect(state.address) },
                modifier = Modifier.focusRequester(first))
        }
        PillButton(stringResource(R.string.setup_change_address), null, onClick = model::type,
            modifier = if (state.trouble == Trouble.INVALID || state.trouble == Trouble.INSECURE) Modifier.focusRequester(first) else Modifier)
        PillButton(stringResource(R.string.setup_from_phone), Icons.phone, onClick = { model.phone(PhoneAsk.ADDRESS) })
    })
}

/** Quick Connect (the board itself): the code in its tiles, its life, and the wait. */
@Composable
private fun Code(model: SetupModel, state: JellyfinState.Code) {
    val look = LocalLook.current
    val colors = remember(look) { SetupColors(look) }
    val first = remember { FocusRequester() }
    FocusFirst(first)
    // The code's minutes left, read again each second
    val now by produceState(model.now(), state.expiresAt) {
        while (true) {
            value = model.now()
            delay(1_000)
        }
    }
    val title = if (state.expired) R.string.setup_code_expired_title else R.string.setup_code_title
    val text = stringResource(if (state.expired) R.string.setup_code_expired_body else R.string.setup_code_body)
    Page(eyebrow(Step.JELLYFIN), stringResource(title), text, buttons = {
        if (state.expired) {
            PillButton(stringResource(R.string.setup_new_code), null, onClick = model::quickConnect, modifier = Modifier.focusRequester(first))
        }
        PillButton(stringResource(R.string.setup_other_address), null, onClick = model::find,
            modifier = if (state.expired) Modifier else Modifier.focusRequester(first))
        PillButton(stringResource(R.string.setup_use_password), Icons.user, onClick = model::password)
    }) {
        if (state.expired) return@Page
        Spacer(Modifier.height(44.dp))
        Box {
            CodeTiles(state.code, colors)
            if (state.code == null) {
                Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
                    LoadingMark(true, Modifier.size(56.dp), size = MarkSize.MEDIUM, color = colors.title)
                }
            }
        }
        Spacer(Modifier.height(34.dp))
        if (state.code != null) {
            val left = (state.expiresAt - now).coerceAtLeast(0L)
            val minutes = (left / 60_000L).toInt()
            ExpiryLine(left / QuickConnect.CODE_LIFE_MS.toFloat(),
                if (minutes >= 1) stringResource(R.string.setup_code_expires, minutes) else stringResource(R.string.setup_code_expires_soon),
                colors)
            Spacer(Modifier.height(22.dp))
            val name = state.server.info.name
            StatusLine(when {
                state.trouble -> stringResource(R.string.setup_code_trouble)
                name.isEmpty() -> stringResource(R.string.setup_code_status_home)
                else -> stringResource(R.string.setup_code_status, name)
            }, colors, trouble = state.trouble)
        } else {
            StatusLine(stringResource(R.string.setup_code_asking), colors)
        }
    }
}

/** The user name and password, where Quick Connect is off or not wanted; [PASSWORD_TRIES] wrong ones at most. */
@Composable
private fun Password(model: SetupModel, state: JellyfinState.Password) {
    val look = LocalLook.current
    val colors = remember(look) { SetupColors(look) }
    var user by remember { mutableStateOf(state.user) }
    var password by remember { mutableStateOf("") }
    val userField = remember { FocusRequester() }
    val passwordField = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    FocusFirst(if (state.locked) first else if (state.refused) passwordField else userField)
    if (state.locked) {
        Page(eyebrow(Step.JELLYFIN), stringResource(R.string.setup_password_locked_title),
            stringResource(R.string.setup_password_locked_body), buttons = {
                if (!state.quickOff) {
                    PillButton(stringResource(R.string.setup_use_quick), null, onClick = model::quickConnect,
                        modifier = Modifier.focusRequester(first))
                }
                PillButton(stringResource(R.string.setup_other_address), null, onClick = model::find,
                    modifier = if (state.quickOff) Modifier.focusRequester(first) else Modifier)
            })
        return
    }
    val text = stringResource(if (state.quickOff) R.string.setup_password_body_off else R.string.setup_password_body)
    Page(eyebrow(Step.JELLYFIN), stringResource(R.string.setup_password_title), text, buttons = {
        PillButton(stringResource(R.string.setup_sign_in), null, onClick = { model.signIn(user, password) })
        PillButton(stringResource(R.string.setup_from_phone), Icons.phone, onClick = { model.phone(PhoneAsk.ACCOUNT) })
        if (!state.quickOff) PillButton(stringResource(R.string.setup_use_quick), null, onClick = model::quickConnect)
    }) {
        Spacer(Modifier.height(30.dp))
        SetupField(user, { user = it }, stringResource(R.string.setup_user), "", focus = userField, last = false)
        Spacer(Modifier.height(18.dp))
        SetupField(password, { password = it }, stringResource(R.string.setup_password), "", focus = passwordField,
            password = true, onDone = { model.signIn(user, password) })
        Spacer(Modifier.height(24.dp))
        if (state.refused) StatusLine(stringResource(R.string.setup_password_refused), colors, trouble = true)
        else StatusLine(stringResource(R.string.setup_password_warning), colors)
    }
}

@Composable
private fun SignedIn(model: SetupModel, state: JellyfinState.SignedIn) {
    val first = remember { FocusRequester() }
    FocusFirst(first)
    val title = if (state.user.isEmpty()) stringResource(R.string.setup_signed_title_plain)
        else stringResource(R.string.setup_signed_title, state.user)
    val server = state.server.info.name.ifEmpty { Addresses.hostOf(state.server.base) }
    Page(eyebrow(Step.JELLYFIN), title, stringResource(R.string.setup_signed_body, server), buttons = {
        PillButton(stringResource(R.string.setup_next), null, onClick = model::keys, modifier = Modifier.focusRequester(first))
    })
}

@Composable
private fun Current(model: SetupModel, state: JellyfinState.Current) {
    val first = remember { FocusRequester() }
    FocusFirst(first)
    Page(eyebrow(Step.JELLYFIN), stringResource(R.string.setup_current_title),
        stringResource(R.string.setup_current_body, state.host), buttons = {
            PillButton(stringResource(R.string.setup_next), null, onClick = model::keys, modifier = Modifier.focusRequester(first))
            PillButton(stringResource(R.string.setup_sign_in_again), null, onClick = model::again)
            PillButton(stringResource(R.string.setup_other_address), null, onClick = model::find)
        })
}

/** The keys, from the phone: its page's QR code and code on the left, each key's state on the right. */
@Composable
private fun Keys(model: SetupModel) {
    val look = LocalLook.current
    val colors = remember(look) { SetupColors(look) }
    val first = remember { FocusRequester() }
    FocusFirst(first)
    val config = model.config
    val any = KeyKind.entries.any { it.of(config) != null }
    Page(eyebrow(Step.KEYS), stringResource(R.string.setup_keys_title), stringResource(R.string.setup_keys_body), buttons = {
        PillButton(stringResource(if (any) R.string.setup_next else R.string.setup_not_now), null, onClick = model::toTrakt,
            modifier = Modifier.focusRequester(first))
        if (model.keysLocked) PillButton(stringResource(R.string.setup_phone_new_page), Icons.phone, onClick = model::keysAgain)
    }) {
        Spacer(Modifier.height(36.dp))
        Row(verticalAlignment = Alignment.Top) {
            val page = model.keysPage
            if (page != null) {
                Column {
                    QrTile(page.url, side = 280)
                    Spacer(Modifier.height(18.dp))
                    BasicText(page.address.removePrefix("http://"), style = inter(24, 600, colors.title, tabular = true), maxLines = 1)
                    Spacer(Modifier.height(6.dp))
                    BasicText(stringResource(R.string.setup_phone_code, page.code.chunked(3).joinToString(" ")),
                        style = inter(30, 700, colors.title, tabular = true, tracking = .04f), maxLines = 1)
                }
                Spacer(Modifier.width(56.dp))
            } else {
                Column(Modifier.width(336.dp)) {
                    BasicText(stringResource(if (model.keysLocked) R.string.setup_keys_locked else R.string.setup_keys_phone_none),
                        style = inter(21, 520, colors.meta, line = 30))
                }
                Spacer(Modifier.width(56.dp))
            }
            Column {
                for (kind in KeyKind.entries) {
                    val has = kind.of(config) != null
                    val fresh = kind in model.freshKeys
                    val (name, purpose) = when (kind) {
                        KeyKind.TMDB -> R.string.setup_key_tmdb to R.string.setup_key_tmdb_for
                        KeyKind.GEMINI -> R.string.setup_key_gemini to R.string.setup_key_gemini_for
                        KeyKind.TRAKT -> R.string.setup_key_trakt to R.string.setup_key_trakt_for
                        KeyKind.OPENSUBTITLES -> R.string.setup_key_opensubtitles to R.string.setup_key_opensubtitles_for
                    }
                    // OpenSubtitles' account beside its key
                    val account = kind == KeyKind.OPENSUBTITLES && config?.openSubtitlesUser != null
                    KeyLine(stringResource(name), stringResource(purpose), stringResource(when {
                        fresh -> R.string.setup_key_new
                        has && account -> R.string.setup_key_account
                        has -> R.string.setup_key_set
                        else -> R.string.setup_key_missing
                    }), has, fresh, colors)
                }
                if (page != null) {
                    Spacer(Modifier.height(18.dp))
                    StatusLine(stringResource(R.string.setup_phone_waiting), colors)
                }
            }
        }
    }
}

/** Listo: where Vesper signs in, and with which keys; Ir a Inicio. */
@Composable
private fun Done(model: SetupModel, onDone: () -> Unit) {
    val first = remember { FocusRequester() }
    FocusFirst(first)
    val config = model.config
    val signed = model.signedIn
    val server = signed?.server?.info?.name?.ifEmpty { null } ?: config?.server?.let(Addresses::hostOf).orEmpty()
    val user = signed?.user.orEmpty()
    val names = KeyKind.entries.filter { it.of(config) != null }.map { kind ->
        stringResource(when (kind) {
            KeyKind.TMDB -> R.string.setup_key_tmdb
            KeyKind.GEMINI -> R.string.setup_key_gemini
            KeyKind.TRAKT -> R.string.setup_key_trakt
            KeyKind.OPENSUBTITLES -> R.string.setup_key_opensubtitles
        })
    }
    val text = (if (user.isEmpty()) stringResource(R.string.setup_done_body_plain, server)
        else stringResource(R.string.setup_done_body, server, user)) + " " +
        (if (names.isEmpty()) stringResource(R.string.setup_done_no_keys) else stringResource(R.string.setup_done_keys, names.joinToString(", ")))
    Page(eyebrow(Step.DONE), stringResource(R.string.setup_done_title), text, buttons = {
        PillButton(stringResource(R.string.setup_go_home), Icons.home, onClick = onDone, modifier = Modifier.focusRequester(first))
    })
}

/**
 * Trakt (Kodyfin's wizard's Trakt step): with the app's Client ID (the keys' step), Conectar opens Ajustes › Trakt's own
 * dialog over the wizard ([onConnect], [asking]): the code to type at Trakt's address, polled until it is approved. Connected,
 * whether to sync what is watched both ways, asked once (Ajustes › Trakt keeps the switch). Without the Client ID it says
 * where it goes, and Seguir. Everything here is Ajustes › Trakt's too, for later.
 */
@Composable
private fun TraktStep(model: SetupModel, asking: Boolean, onConnect: () -> Unit) {
    val context = LocalContext.current
    val trakt = remember { VesperApp.of(context).trakt }
    val first = remember { FocusRequester() }
    val shown = remember(trakt.version, model.config) { trakt.shown() }
    // The first button whenever the state changes, and back from the dialog
    LaunchedEffect(shown.state, asking) {
        if (asking) return@LaunchedEffect
        awaitFrame()
        runCatching { first.requestFocus() }
    }
    val line = eyebrow(Step.TRAKT)
    when (shown.state) {
        TraktShown.State.NO_APP -> Page(line, stringResource(R.string.setup_trakt_title),
            stringResource(R.string.setup_trakt_no_app), buttons = {
                PillButton(stringResource(R.string.setup_next), null, onClick = model::toPhone, modifier = Modifier.focusRequester(first))
            })
        TraktShown.State.NONE, TraktShown.State.LOST -> Page(line, stringResource(R.string.setup_trakt_title),
            stringResource(R.string.setup_trakt_body), buttons = {
                PillButton(stringResource(R.string.setup_trakt_connect), null, onClick = onConnect,
                    modifier = Modifier.focusRequester(first))
                PillButton(stringResource(R.string.setup_not_now), null, onClick = model::toPhone)
            })
        TraktShown.State.CONNECTED -> {
            val who = if (shown.name.isEmpty()) stringResource(R.string.setup_trakt_account_plain)
                else stringResource(R.string.setup_trakt_account, shown.name)
            Page(line, stringResource(R.string.setup_trakt_connected_title),
                who + " " + stringResource(if (shown.sync) R.string.setup_trakt_syncing else R.string.setup_trakt_sync_question),
                buttons = {
                    if (shown.sync) {
                        PillButton(stringResource(R.string.setup_next), null, onClick = model::toPhone,
                            modifier = Modifier.focusRequester(first))
                    } else {
                        // The household's yes turns the switch on: what Trakt watched comes to Jellyfin, and the other way
                        PillButton(stringResource(R.string.setup_trakt_sync_yes), null, onClick = {
                            trakt.setSync(true)
                            model.toPhone()
                        }, modifier = Modifier.focusRequester(first))
                        PillButton(stringResource(R.string.setup_not_now), null, onClick = model::toPhone)
                    }
                })
        }
    }
}

/**
 * El móvil (Kodyfin's wizard ended on its Mando en el móvil): Vesper en el móvil's QR code, which pairs the phone as its
 * camera reads it, the address and the code for a phone that types them, and what the page does; a phone paired here
 * says so. A code opens as the step shows and closes as it goes, as in Ajustes › Vesper en el móvil, where it stays.
 */
@Composable
private fun PhoneStep(model: SetupModel) {
    val look = LocalLook.current
    val colors = remember(look) { SetupColors(look) }
    val first = remember { FocusRequester() }
    FocusFirst(first)
    val state by PhoneService.state.collectAsState()
    // A phone paired while the step shows: the count from when it opened
    val before = remember { state.paired }
    DisposableEffect(Unit) {
        PhoneService.pair()
        onDispose { PhoneService.stopPairing() }
    }
    // A code that ran out (its ten minutes) gives way to a new one
    LaunchedEffect(Unit) {
        while (true) {
            delay(5_000)
            PhoneService.keepPairing()
        }
    }
    val url = PhoneService.pairingUrl(state)
    val paired = state.paired > before
    Page(eyebrow(Step.PHONE), stringResource(R.string.setup_phone_step_title), stringResource(R.string.setup_phone_step_body),
        buttons = {
            PillButton(stringResource(if (paired) R.string.setup_next else R.string.setup_not_now), null, onClick = model::toDone,
                modifier = Modifier.focusRequester(first))
        }) {
        Spacer(Modifier.height(36.dp))
        Row(verticalAlignment = Alignment.Top) {
            if (PhoneService.on && url != null && !state.locked) {
                Column {
                    QrTile(url, side = 280)
                    Spacer(Modifier.height(18.dp))
                    BasicText(state.address.orEmpty().removePrefix("http://"), style = inter(24, 600, colors.title, tabular = true),
                        maxLines = 1)
                    Spacer(Modifier.height(6.dp))
                    BasicText(stringResource(R.string.setup_phone_code, state.code.orEmpty().chunked(3).joinToString(" ")),
                        style = inter(30, 700, colors.title, tabular = true, tracking = .04f), maxLines = 1)
                }
            } else {
                Column(Modifier.width(336.dp)) {
                    BasicText(stringResource(when {
                        !PhoneService.on -> R.string.setup_phone_step_off
                        state.locked -> R.string.setup_phone_step_locked
                        else -> R.string.setup_phone_step_no_network
                    }), style = inter(21, 520, colors.meta, line = 30))
                }
            }
            Spacer(Modifier.width(56.dp))
            Column {
                KeyLine(stringResource(R.string.setup_phone_step_remote), stringResource(R.string.setup_phone_step_remote_for), "",
                    has = false, fresh = false, colors = colors)
                KeyLine(stringResource(R.string.setup_phone_step_type), stringResource(R.string.setup_phone_step_type_for), "",
                    has = false, fresh = false, colors = colors)
                KeyLine(stringResource(R.string.setup_phone_step_send), stringResource(R.string.setup_phone_step_send_for), "",
                    has = false, fresh = false, colors = colors)
                if (url != null && PhoneService.on && !state.locked) {
                    Spacer(Modifier.height(18.dp))
                    StatusLine(stringResource(if (paired) R.string.setup_phone_step_paired else R.string.setup_phone_step_waiting),
                        colors)
                }
            }
        }
    }
}
