package com.vesper.tv.setup

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.BuildConfig
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.phone.PhoneService
import com.vesper.tv.trakt.TraktShown
import com.vesper.tv.ui.TraktAsk
import com.vesper.tv.ui.TraktDialog
import com.vesper.tv.ui.look.ActionPill
import com.vesper.tv.ui.look.ArtUnder
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Frost
import com.vesper.tv.ui.look.HelpBar
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalFrost
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalSettingsBar
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.MarkSize
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.PaneGrid
import com.vesper.tv.ui.look.RailBrand
import com.vesper.tv.ui.look.RailEyebrow
import com.vesper.tv.ui.look.RailStatus
import com.vesper.tv.ui.look.RowChevron
import com.vesper.tv.ui.look.RowValue
import com.vesper.tv.ui.look.SettingCard
import com.vesper.tv.ui.look.SettingRow
import com.vesper.tv.ui.look.SettingsBar
import com.vesper.tv.ui.look.SettingsSheet
import com.vesper.tv.ui.look.SheetLine
import com.vesper.tv.ui.look.Theme
import com.vesper.tv.ui.look.ThemeSwatch
import com.vesper.tv.ui.look.glass
import com.vesper.tv.ui.look.helps
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.railGround
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlin.math.pow

/**
 * The first-run wizard on the TV: Vesper's first start with no config opens it instead of an Inicio with nothing to show,
 * and Ajustes › Configuración opens it again ([again]). [onLook]: Bienvenida's theme, saved as Ajustes saves it; [onDone]
 * once Listo's Ir a Inicio is pressed, [onCancel] when Back leaves a run from Ajustes, [onLater] when a first start's
 * Bienvenida says Ahora no (Inicio with the apps alone: [AppsOnly]).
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
 * The wizard as [model] has it, made as Vesper Home makes its own first run (its Ajustes opened on the setup checklist):
 * one glass sheet of Ajustes' measurements, the steps down its rail with the one on show lit, and the step's page on its
 * right under its header, over the bar of help. Its canvas is the artwork Ajustes lay over when it is opened again, and
 * on a first start Vesper's evening, of which its glass shows the blur (the shots draw it with invented states). Back
 * goes a state back; on Bienvenida it is the TV's own Back on a first start (Vesper as the home keeps it), and closes a
 * run from Ajustes. A first start's Bienvenida offers Ahora no ([onLater]).
 */
@Composable
internal fun SetupContent(model: SetupModel, onLook: (Look) -> Unit, onDone: () -> Unit, onCancel: () -> Unit,
                          onLater: () -> Unit = {}) {
    val look = LocalLook.current
    // Whether the wizard took the last Back's press: its release goes the same way, so Android never acts on a Back
    // the wizard used (nor the wizard on one it let go)
    val tookBack = remember { booleanArrayOf(false) }
    // Conectar Trakt's dialog over the wizard (the Trakt step's Conectar): it takes the keys and its own Back
    var traktAsking by remember { mutableStateOf(false) }
    val bar = remember { SettingsBar() }
    // What the bar says where the focused piece has nothing of its own to say
    val later = stringResource(R.string.setup_later)
    LaunchedEffect(later) { bar.section(later, "") }
    // The artwork under Ajustes, else the evening with its own frost: made once, as the wizard opens
    val under = LocalFrost.current
    val sky = remember { if (under?.art == null) Frost().also { it.preset(SetupSky.frost(), null) } else null }
    // The sheet comes as Vesper Home's cards do: from 95 % and nothing, decelerating
    val opened = remember { Animatable(0f) }
    LaunchedEffect(Unit) { opened.animateTo(1f, tween(OPEN_MS, easing = Decelerate16)) }
    CompositionLocalProvider(LocalSettingsBar provides bar, LocalFrost provides (sky ?: under), LocalPageKeys provides pageKeys(model)) {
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
            if (sky != null) SkyGround() else ArtUnder()
            Row(Modifier
                .offset(SettingsSheet.LEFT.dp, SettingsSheet.TOP.dp)
                .size(SettingsSheet.WIDTH.dp, SettingsSheet.HEIGHT.dp)
                .graphicsLayer {
                    val p = opened.value
                    alpha = (p * OPEN_MS / FADE_MS).coerceAtMost(1f)
                    val s = 1f - Motion.zoom(.05f) * (1f - p)
                    scaleX = s
                    scaleY = s
                }
                .glass(SettingsSheet.RADIUS.dp)) {
                Steps(model)
                Spacer(Modifier.width(1.dp).fillMaxHeight().background(SettingsSheet.divider))
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Box(Modifier.weight(1f).fillMaxWidth().focusGroup()) {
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
                        // The header's line stays as the pages come and go under it
                        SheetLine(SettingsSheet.headerLine, Modifier.offset(y = HEAD.dp))
                    }
                    HelpBar()
                }
            }
            if (traktAsking) TraktDialog(TraktAsk.SIGN_IN) { traktAsking = false }
        }
    }
}

/** The sheet's coming: Vesper Home's card's 260 ms, its fade over the first 220 of them. */
private const val OPEN_MS = 260
private const val FADE_MS = 220

/** Android's DecelerateInterpolator(1.6), Vesper Home's cards' coming. */
private val Decelerate16 = Easing { 1f - (1f - it).pow(3.2f) }

/** The page's header (the step's line and the state's title) and the line under it, as Ajustes' pane header. */
private const val HEAD = 136

/** The widest a page's text runs, and the phone's cards: its QR code's, and the code inside it. */
private const val TEXT_W = 980
private const val QR = 268
private const val QR_CARD = QR + 56

/** Quick Connect's tiles fading in over the loading mark as the code comes. */
private const val CODE_FADE_MS = 200

/** The keys the pieces of the page on show take, for the bar's pill: OK's word on each kind, Back's where it goes back. */
private class PageKeys(val choose: String, val type: String, val apply: String, val back: String)

private val LocalPageKeys = compositionLocalOf { PageKeys("", "", "", "") }

/** What Back does on [model]'s page: closes a run from Ajustes on Bienvenida, nothing on a first start's or once signed in. */
@Composable
private fun pageKeys(model: SetupModel): PageKeys {
    val back = when {
        model.step == Step.WELCOME -> if (model.again) stringResource(R.string.settings_hint_close) else ""
        model.step == Step.JELLYFIN && model.jellyfin is JellyfinState.SignedIn -> ""
        else -> stringResource(R.string.setup_hint_back)
    }
    fun with(ok: String) = if (back.isEmpty()) ok else "$ok · $back"
    return PageKeys(with(stringResource(R.string.setup_hint_choose)), with(stringResource(R.string.setup_hint_type)),
        with(stringResource(R.string.setup_hint_apply)), back)
}

/**
 * The steps down the rail (Ajustes' sections' place): the sheet's name and Vesper's version at its head, the six steps
 * under their eyebrow, each with how it went, and at its foot where Vesper stands with Jellyfin. The rail takes no focus.
 */
@Composable
private fun Steps(model: SetupModel) {
    val look = LocalLook.current
    val config = model.config
    val signed = model.signedIn
    val signedIn = signed != null || (model.again && config != null)
    val keys = KeyKind.entries.count { it.of(config) != null }
    val context = LocalContext.current
    val trakt = remember { VesperApp.of(context).trakt }
    val traktOn = remember(trakt.version, model.step) { trakt.shown().state == TraktShown.State.CONNECTED }
    val phone by PhoneService.state.collectAsState()
    val step = model.step
    Column(Modifier.width(SettingsSheet.RAIL.dp).fillMaxHeight().railGround()) {
        RailBrand(stringResource(R.string.setup_title), "v${BuildConfig.VERSION_NAME}",
            Modifier.padding(start = 32.dp, top = 32.dp, end = 28.dp, bottom = 24.dp))
        SheetLine(SettingsSheet.railLine)
        Column(Modifier.weight(1f).fillMaxWidth().padding(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            RailEyebrow(stringResource(R.string.setup_rail_eyebrow), own = true, first = true)
            StepRow(Icons.palette, stringResource(R.string.setup_step_welcome),
                if (step > Step.WELCOME) stringResource(R.string.setup_step_welcome_done, look.theme.title)
                else stringResource(R.string.setup_step_welcome_sub),
                done = step > Step.WELCOME, current = step == Step.WELCOME)
            StepRow(Icons.film, stringResource(R.string.setup_step_jellyfin),
                stringResource(if (signedIn && step > Step.WELCOME) R.string.setup_step_jellyfin_done else R.string.setup_step_jellyfin_sub),
                done = step > Step.JELLYFIN, current = step == Step.JELLYFIN)
            StepRow(Icons.lock, stringResource(R.string.setup_step_keys),
                if (step > Step.KEYS) stringResource(R.string.setup_step_keys_done, keys, KeyKind.entries.size)
                else stringResource(R.string.setup_step_keys_sub),
                done = step > Step.KEYS, current = step == Step.KEYS)
            // Trakt and the phone: ticked when done, "in Ajustes" when passed by
            StepRow(Icons.sync, stringResource(R.string.setup_step_trakt), stringResource(when {
                traktOn -> R.string.setup_step_trakt_done
                step > Step.TRAKT -> R.string.setup_step_later
                else -> R.string.setup_step_trakt_sub
            }), done = traktOn && step > Step.TRAKT, current = step == Step.TRAKT)
            StepRow(Icons.phone, stringResource(R.string.setup_step_phone), stringResource(when {
                phone.paired > 0 -> R.string.setup_step_phone_done
                step > Step.PHONE -> R.string.setup_step_later
                else -> R.string.setup_step_phone_sub
            }), done = phone.paired > 0 && step > Step.PHONE, current = step == Step.PHONE)
            StepRow(Icons.home, stringResource(R.string.setup_step_done), stringResource(R.string.setup_step_done_sub),
                done = false, current = step == Step.DONE)
        }
        SheetLine(SettingsSheet.railLine)
        // Where Vesper stands: the Jellyfin it signed in to, by its name once it has one
        val name = signed?.server?.info?.name.orEmpty()
        RailStatus(when {
            !signedIn -> stringResource(R.string.settings_status_off)
            name.isNotEmpty() -> name
            else -> stringResource(R.string.settings_status_on)
        }, on = signedIn, modifier = Modifier.padding(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 22.dp))
    }
}

/** A state's page coming in: from nothing and 12 px lower (none with Menos animaciones), in 220 ms. */
@Composable
private fun Arrive(content: @Composable () -> Unit) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(220, easing = Decelerate16)) }
    Box(Modifier.fillMaxSize().graphicsLayer {
        alpha = shown.value
        translationY = 12.dp.toPx() * (1f - shown.value) * Motion.moves
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) { content() }
}

/**
 * A step's page: its header (the step's line in the accent's capitals and the state's title, over the frame's line),
 * then what to do, [body], and the buttons after them.
 */
@Composable
private fun Page(eyebrow: String, title: String, text: String?, buttons: @Composable RowScope.() -> Unit,
                 body: @Composable ColumnScope.() -> Unit = {}) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().height(HEAD.dp).padding(start = 48.dp, top = 34.dp, end = 48.dp)) {
            Caps(eyebrow, 21, LocalLook.current.accent)
            BasicText(title, Modifier.padding(top = 8.dp), style = manrope(38, 700, Cinema.text, line = 48), maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        Column(Modifier.fillMaxWidth().weight(1f).padding(start = 48.dp, top = 31.dp, end = 48.dp)) {
            if (text != null) {
                BasicText(text, Modifier.widthIn(max = TEXT_W.dp), style = manrope(24, 400, Cinema.text.copy(alpha = .80f), line = 35))
            }
            body()
            Row(Modifier.padding(top = 40.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(16.dp), content = buttons)
        }
    }
}

/** A page's button: a sheet's action pill ([primary] the step's own), saying its keys and its [help] in the bar. */
@Composable
private fun Pill(label: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false,
                 help: String? = null) {
    ActionPill(label, icon, onClick, modifier.helps(help, LocalPageKeys.current.choose), primary = primary)
}

/** A heading in the page (a section's in Ajustes' panes): its name in the accent's capitals, its value at the right. */
@Composable
private fun Heading(title: String, value: String?, modifier: Modifier = Modifier) {
    val accent = LocalLook.current.accent
    Row(modifier.fillMaxWidth().padding(start = 3.dp, end = 3.dp)) {
        Caps(title, 21, accent, Modifier.weight(1f).alignByBaseline())
        if (value != null) BasicText(value, Modifier.alignByBaseline(), style = manrope(21, 600, accent), maxLines = 1)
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
 * Bienvenida: what the wizard does, and the theme in Ajustes' grid of eight, which every screen follows at once (the bar
 * says so). On a first start, Ahora no beside Empezar: Inicio with the apps alone, for a day the household's Jellyfin
 * cannot be reached ([onLater], [AppsOnly]), its help in the bar; a run from Ajustes has Back for it.
 */
@Composable
private fun Welcome(model: SetupModel, onLook: (Look) -> Unit, onLater: () -> Unit) {
    val look = LocalLook.current
    val bar = LocalSettingsBar.current
    val context = LocalContext.current
    val keys = LocalPageKeys.current
    val start = remember { FocusRequester() }
    FocusFirst(start)
    Page(eyebrow(Step.WELCOME), stringResource(R.string.setup_welcome_title), stringResource(R.string.setup_welcome_body),
        buttons = {
            Pill(stringResource(R.string.setup_start), null, onClick = model::begin, modifier = Modifier.focusRequester(start),
                primary = true)
            if (!model.again) Pill(stringResource(R.string.setup_not_now), null, onClick = onLater,
                help = stringResource(R.string.ahora_welcome_note))
        }) {
        Heading(stringResource(R.string.theme_label), look.theme.title, Modifier.padding(top = 34.dp, bottom = 14.dp))
        PaneGrid(Theme.entries, 4) { _, theme ->
            ThemeSwatch(theme, selected = theme == look.theme,
                onClick = {
                    if (theme != look.theme) onLook(Look(theme))
                    bar.say(context.getString(R.string.settings_said_theme, theme.title))
                },
                modifier = Modifier.weight(1f).helps(stringResource(R.string.accent_preview, theme.title), keys.apply))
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

/**
 * Busca tu Jellyfin: the loading mark where the Jellyfins found will be, then each as a row of Ajustes (its name, its
 * address, OK picks it); with none, writing its address is the step's own button.
 */
@Composable
private fun Finding(model: SetupModel, state: JellyfinState.Finding) {
    val keys = LocalPageKeys.current
    val first = remember { FocusRequester() }
    val type = remember { FocusRequester() }
    FocusFirst(if (state.found.isNotEmpty()) first else type)
    val text = when {
        state.searching -> stringResource(R.string.setup_find_searching)
        state.found.isEmpty() -> stringResource(R.string.setup_find_none)
        else -> stringResource(R.string.setup_find_found)
    }
    Page(eyebrow(Step.JELLYFIN), stringResource(R.string.setup_find_title), text, buttons = {
        Pill(stringResource(R.string.setup_type), Icons.keyboard, onClick = model::type, modifier = Modifier.focusRequester(type),
            primary = state.found.isEmpty())
        Pill(stringResource(R.string.setup_from_phone), Icons.phone, onClick = { model.phone(PhoneAsk.ADDRESS) })
        if (!state.searching) Pill(stringResource(R.string.setup_search_again), Icons.search, onClick = model::find)
    }) {
        if (state.searching && state.found.isEmpty()) {
            Box(Modifier.padding(top = 32.dp).height(66.dp), contentAlignment = Alignment.CenterStart) {
                LoadingMark(true, Modifier.size(56.dp), size = MarkSize.MEDIUM, color = Cinema.text)
            }
        }
        if (state.found.isNotEmpty()) {
            Column(Modifier.padding(top = 28.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                state.found.take(4).forEachIndexed { index, server ->
                    SettingRow(server.name.ifEmpty { stringResource(R.string.setup_found_unnamed) }, onClick = { model.pick(server) },
                        modifier = (if (index == 0) Modifier.focusRequester(first) else Modifier)
                            .focusProperties { if (index == 0) up = FocusRequester.Cancel }
                            .helps(null, keys.choose)) { p ->
                        RowValue(Addresses.hostOf(server.address), p)
                        RowChevron(p)
                    }
                }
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
        Pill(stringResource(R.string.setup_connect), null, onClick = { model.connect(address) }, primary = true)
        Pill(stringResource(R.string.setup_from_phone), Icons.phone, onClick = { model.phone(PhoneAsk.ADDRESS) })
    }) {
        SetupField(address, { address = it }, stringResource(R.string.setup_phone_address_label),
            stringResource(R.string.setup_address_hint), LocalPageKeys.current.type, Modifier.padding(top = 34.dp), focus = field,
            uri = true, onDone = { model.connect(address) })
    }
}

/** The address or the account from the phone: its page's QR code, its address to type and the code, and the wait. */
@Composable
private fun Phone(model: SetupModel, state: JellyfinState.Phone) {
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
            Pill(stringResource(R.string.setup_phone_new_page), Icons.phone, onClick = { model.phone(state.ask) },
                modifier = Modifier.focusRequester(first), primary = true)
        }
        Pill(stringResource(R.string.setup_type_here), Icons.keyboard,
            onClick = { if (state.ask == PhoneAsk.ACCOUNT) model.password() else model.type() },
            modifier = if (state.locked) Modifier else Modifier.focusRequester(first), primary = page == null && !state.locked)
    }) {
        if (page != null && !state.locked) {
            SettingCard(Modifier.padding(top = 28.dp)) {
                QrTile(page.url, side = QR)
                Column(Modifier.padding(start = 44.dp)) {
                    PageAddress(page.address, stringResource(R.string.setup_phone_code, page.code.chunked(3).joinToString(" ")))
                    StatusLine(stringResource(R.string.setup_phone_waiting), modifier = Modifier.padding(top = 26.dp))
                }
            }
        }
    }
}

/** A wait with nothing to press: what is happening, and the loading mark; the bar keeps Back's word. */
@Composable
private fun Waiting(title: String, about: String?) {
    val bar = LocalSettingsBar.current
    val keys = LocalPageKeys.current
    LaunchedEffect(Unit) { bar.point(null, keys.back) }
    Page(eyebrow(Step.JELLYFIN), title, about, buttons = {}) {
        Box(Modifier.padding(top = 32.dp)) {
            LoadingMark(true, Modifier.size(56.dp), size = MarkSize.MEDIUM, color = Cinema.text)
        }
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
    // An address that can never answer has only Cambiar la dirección; the others, Probar otra vez first
    val retry = state.trouble != Trouble.INVALID && state.trouble != Trouble.INSECURE
    Page(eyebrow(Step.JELLYFIN), stringResource(title), text, buttons = {
        if (retry) {
            Pill(stringResource(R.string.setup_try_again), Icons.restart, onClick = { model.connect(state.address) },
                modifier = Modifier.focusRequester(first), primary = true)
        }
        Pill(stringResource(R.string.setup_change_address), Icons.keyboard, onClick = model::type,
            modifier = if (retry) Modifier else Modifier.focusRequester(first), primary = !retry)
        Pill(stringResource(R.string.setup_from_phone), Icons.phone, onClick = { model.phone(PhoneAsk.ADDRESS) })
    })
}

/**
 * Quick Connect: the code in its tiles, its life in the accent, and the wait; until the code comes, the loading mark where
 * the tiles will be, and they fade in over it.
 */
@Composable
private fun Code(model: SetupModel, state: JellyfinState.Code) {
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
            Pill(stringResource(R.string.setup_new_code), Icons.restart, onClick = model::quickConnect,
                modifier = Modifier.focusRequester(first), primary = true)
        }
        Pill(stringResource(R.string.setup_other_address), null, onClick = model::find,
            modifier = if (state.expired) Modifier else Modifier.focusRequester(first))
        Pill(stringResource(R.string.setup_use_password), Icons.user, onClick = model::password)
    }) {
        if (state.expired) return@Page
        Crossfade(state.code, Modifier.padding(top = 34.dp), animationSpec = tween(CODE_FADE_MS), label = "code") { code ->
            if (code != null) CodeTiles(code)
            else Box(Modifier.height(CODE_TILE_H.dp), contentAlignment = Alignment.CenterStart) {
                LoadingMark(true, Modifier.size(56.dp), size = MarkSize.MEDIUM, color = Cinema.text)
            }
        }
        if (state.code != null) {
            val left = (state.expiresAt - now).coerceAtLeast(0L)
            val minutes = (left / 60_000L).toInt()
            ExpiryLine(left / QuickConnect.CODE_LIFE_MS.toFloat(),
                if (minutes >= 1) stringResource(R.string.setup_code_expires, minutes) else stringResource(R.string.setup_code_expires_soon),
                Modifier.padding(top = 30.dp))
            val name = state.server.info.name
            StatusLine(when {
                state.trouble -> stringResource(R.string.setup_code_trouble)
                name.isEmpty() -> stringResource(R.string.setup_code_status_home)
                else -> stringResource(R.string.setup_code_status, name)
            }, trouble = state.trouble, modifier = Modifier.padding(top = 20.dp))
        } else {
            StatusLine(stringResource(R.string.setup_code_asking), modifier = Modifier.padding(top = 30.dp))
        }
    }
}

/** The user name and password, where Quick Connect is off or not wanted; [PASSWORD_TRIES] wrong ones at most. */
@Composable
private fun Password(model: SetupModel, state: JellyfinState.Password) {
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
                    Pill(stringResource(R.string.setup_use_quick), null, onClick = model::quickConnect,
                        modifier = Modifier.focusRequester(first), primary = true)
                }
                Pill(stringResource(R.string.setup_other_address), null, onClick = model::find,
                    modifier = if (state.quickOff) Modifier.focusRequester(first) else Modifier, primary = state.quickOff)
            })
        return
    }
    val keys = LocalPageKeys.current
    val text = stringResource(if (state.quickOff) R.string.setup_password_body_off else R.string.setup_password_body)
    Page(eyebrow(Step.JELLYFIN), stringResource(R.string.setup_password_title), text, buttons = {
        Pill(stringResource(R.string.setup_sign_in), null, onClick = { model.signIn(user, password) }, primary = true)
        Pill(stringResource(R.string.setup_from_phone), Icons.phone, onClick = { model.phone(PhoneAsk.ACCOUNT) })
        if (!state.quickOff) Pill(stringResource(R.string.setup_use_quick), null, onClick = model::quickConnect)
    }) {
        SetupField(user, { user = it }, stringResource(R.string.setup_user), "", keys.type, Modifier.padding(top = 30.dp),
            focus = userField, last = false)
        SetupField(password, { password = it }, stringResource(R.string.setup_password), "", keys.type, Modifier.padding(top = 22.dp),
            focus = passwordField, password = true, onDone = { model.signIn(user, password) })
        if (state.refused) StatusLine(stringResource(R.string.setup_password_refused), trouble = true, modifier = Modifier.padding(top = 26.dp))
        else StatusLine(stringResource(R.string.setup_password_warning), modifier = Modifier.padding(top = 26.dp))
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
        Pill(stringResource(R.string.setup_next), null, onClick = model::keys, modifier = Modifier.focusRequester(first), primary = true)
    })
}

@Composable
private fun Current(model: SetupModel, state: JellyfinState.Current) {
    val first = remember { FocusRequester() }
    FocusFirst(first)
    Page(eyebrow(Step.JELLYFIN), stringResource(R.string.setup_current_title),
        stringResource(R.string.setup_current_body, state.host), buttons = {
            Pill(stringResource(R.string.setup_next), null, onClick = model::keys, modifier = Modifier.focusRequester(first),
                primary = true)
            Pill(stringResource(R.string.setup_sign_in_again), Icons.user, onClick = model::again)
            Pill(stringResource(R.string.setup_other_address), null, onClick = model::find)
        })
}

/** The keys, from the phone: its page's QR code and code on a card at the left, each key's state on a card beside it. */
@Composable
private fun Keys(model: SetupModel) {
    val first = remember { FocusRequester() }
    FocusFirst(first)
    val config = model.config
    val any = KeyKind.entries.any { it.of(config) != null }
    val page = model.keysPage
    Page(eyebrow(Step.KEYS), stringResource(R.string.setup_keys_title), stringResource(R.string.setup_keys_body), buttons = {
        Pill(stringResource(if (any) R.string.setup_next else R.string.setup_not_now), null, onClick = model::toTrakt,
            modifier = Modifier.focusRequester(first), primary = true)
        if (model.keysLocked) Pill(stringResource(R.string.setup_phone_new_page), Icons.phone, onClick = model::keysAgain)
    }) {
        Row(Modifier.padding(top = 28.dp).height(IntrinsicSize.Min)) {
            if (page != null) QrCard(page.url, page.address, page.code)
            else NoPageCard(stringResource(if (model.keysLocked) R.string.setup_keys_locked else R.string.setup_keys_phone_none))
            SettingCard(Modifier.padding(start = 16.dp).fillMaxHeight()) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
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
                        InfoLine(stringResource(name), stringResource(purpose), stringResource(when {
                            fresh -> R.string.setup_key_new
                            has && account -> R.string.setup_key_account
                            has -> R.string.setup_key_set
                            else -> R.string.setup_key_missing
                        }), has, fresh)
                    }
                    if (page != null) StatusLine(stringResource(R.string.setup_phone_waiting), modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

/** The phone's page on a card: its QR code, and under it its address and code to type. */
@Composable
private fun QrCard(url: String, address: String, code: String) {
    SettingCard(Modifier.width(QR_CARD.dp).fillMaxHeight()) {
        Column {
            QrTile(url, side = QR)
            Spacer(Modifier.height(16.dp))
            PageAddress(address, stringResource(R.string.setup_phone_code, code.chunked(3).joinToString(" ")), small = true)
        }
    }
}

/** Where the phone's page would be, with none to open: the phone's mark and why, on a card the QR card's width. */
@Composable
private fun NoPageCard(words: String) {
    SettingCard(Modifier.width(QR_CARD.dp).fillMaxHeight()) {
        Column {
            Icon(Icons.phone, Cinema.text.copy(alpha = .55f), 44.dp)
            BasicText(words, Modifier.padding(top = 16.dp), style = manrope(20, 400, Cinema.text.copy(alpha = .74f), line = 28))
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
        Pill(stringResource(R.string.setup_go_home), Icons.home, onClick = onDone, modifier = Modifier.focusRequester(first),
            primary = true)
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
                Pill(stringResource(R.string.setup_next), null, onClick = model::toPhone, modifier = Modifier.focusRequester(first),
                    primary = true)
            })
        TraktShown.State.NONE, TraktShown.State.LOST -> Page(line, stringResource(R.string.setup_trakt_title),
            stringResource(R.string.setup_trakt_body), buttons = {
                Pill(stringResource(R.string.setup_trakt_connect), Icons.sync, onClick = onConnect,
                    modifier = Modifier.focusRequester(first), primary = true)
                Pill(stringResource(R.string.setup_not_now), null, onClick = model::toPhone)
            })
        TraktShown.State.CONNECTED -> {
            val who = if (shown.name.isEmpty()) stringResource(R.string.setup_trakt_account_plain)
                else stringResource(R.string.setup_trakt_account, shown.name)
            Page(line, stringResource(R.string.setup_trakt_connected_title),
                who + " " + stringResource(if (shown.sync) R.string.setup_trakt_syncing else R.string.setup_trakt_sync_question),
                buttons = {
                    if (shown.sync) {
                        Pill(stringResource(R.string.setup_next), null, onClick = model::toPhone,
                            modifier = Modifier.focusRequester(first), primary = true)
                    } else {
                        // The household's yes turns the switch on: what Trakt watched comes to Jellyfin, and the other way
                        Pill(stringResource(R.string.setup_trakt_sync_yes), Icons.sync, onClick = {
                            trakt.setSync(true)
                            model.toPhone()
                        }, modifier = Modifier.focusRequester(first), primary = true)
                        Pill(stringResource(R.string.setup_not_now), null, onClick = model::toPhone)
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
    val open = PhoneService.on && url != null && !state.locked
    Page(eyebrow(Step.PHONE), stringResource(R.string.setup_phone_step_title), stringResource(R.string.setup_phone_step_body),
        buttons = {
            Pill(stringResource(if (paired) R.string.setup_next else R.string.setup_not_now), null, onClick = model::toDone,
                modifier = Modifier.focusRequester(first), primary = true)
        }) {
        Row(Modifier.padding(top = 28.dp).height(IntrinsicSize.Min)) {
            if (open && url != null) QrCard(url, state.address.orEmpty(), state.code.orEmpty())
            else NoPageCard(stringResource(when {
                !PhoneService.on -> R.string.setup_phone_step_off
                state.locked -> R.string.setup_phone_step_locked
                else -> R.string.setup_phone_step_no_network
            }))
            SettingCard(Modifier.padding(start = 16.dp).fillMaxHeight()) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    InfoLine(stringResource(R.string.setup_phone_step_remote), stringResource(R.string.setup_phone_step_remote_for), "",
                        has = false, fresh = false)
                    InfoLine(stringResource(R.string.setup_phone_step_type), stringResource(R.string.setup_phone_step_type_for), "",
                        has = false, fresh = false)
                    InfoLine(stringResource(R.string.setup_phone_step_send), stringResource(R.string.setup_phone_step_send_for), "",
                        has = false, fresh = false)
                    if (open) {
                        StatusLine(stringResource(if (paired) R.string.setup_phone_step_paired else R.string.setup_phone_step_waiting),
                            modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
    }
}
