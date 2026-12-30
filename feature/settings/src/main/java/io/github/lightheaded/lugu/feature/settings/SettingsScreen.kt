package io.github.lightheaded.lugu.feature.settings

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.IntentSender
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.PackageInfoCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lightheaded.lugu.core.model.AutoPlay
import io.github.lightheaded.lugu.core.model.AutoPlayDevice
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.model.PodcastTrim
import io.github.lightheaded.lugu.core.model.SmartRewind
import io.github.lightheaded.lugu.core.model.StorageCapText
import io.github.lightheaded.lugu.core.model.WebClient
import io.github.lightheaded.lugu.core.model.formatSpeed
import io.github.lightheaded.lugu.core.sync.AudioSettings
import io.github.lightheaded.lugu.core.sync.DownloadSettings
import io.github.lightheaded.lugu.core.sync.HeadsetAction
import io.github.lightheaded.lugu.core.sync.NotificationPersistence
import io.github.lightheaded.lugu.core.sync.PlayerSettings
import io.github.lightheaded.lugu.core.sync.ShelfKind
import io.github.lightheaded.lugu.core.sync.SleepSettings
import io.github.lightheaded.lugu.core.sync.SpeedSettings
import io.github.lightheaded.lugu.core.sync.StartTab
import io.github.lightheaded.lugu.core.sync.StreamSettings
import io.github.lightheaded.lugu.core.sync.TransportButton
import io.github.lightheaded.lugu.core.ui.OTHER_CAP_LABEL
import io.github.lightheaded.lugu.core.ui.ReservedMessage
import io.github.lightheaded.lugu.core.ui.StorageCapDialog
import kotlinx.coroutines.flow.StateFlow

/**
 * Settings, grouped by what the listener is trying to change rather than by which
 * subsystem implements it — and searchable, because categories stop helping somewhere
 * around the third screenful.
 *
 * Every setting is declared as an entry with its own synonyms rather than written
 * inline, so adding one automatically makes it findable. The alternative — a search
 * index maintained separately from the UI — goes stale the first time someone adds a
 * setting and forgets, and a search that silently omits a setting is worse than none.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onSignedOut: () -> Unit,
    onOpenLicenses: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenPlaybackRecord: () -> Unit = {},
    onOpenStats: () -> Unit = {},
    onOpenAccounts: () -> Unit = {},
    onOpenFeedback: () -> Unit = {},
    onOpenConnection: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val signOut by viewModel.signOutState.collectAsStateWithLifecycle()
    // Here rather than beside the button, which a scroll can take out of composition.
    LaunchedEffect(signOut.done) {
        if (signOut.done) onSignedOut()
    }
    val entries = settingEntries(
        state = state,
        signOut = signOut,
        viewModel = viewModel,
        onOpenLicenses = onOpenLicenses,
        onOpenPlaybackRecord = onOpenPlaybackRecord,
        onOpenStats = onOpenStats,
        onOpenAccounts = onOpenAccounts,
        onOpenFeedback = onOpenFeedback,
        onOpenConnection = onOpenConnection,
    )
    val visible = SettingsIndex.filter(entries, state.query)

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                label = { Text("Search settings") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onQueryChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )

            if (visible.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.TopCenter) {
                    Text(
                        "Nothing matches “${state.query}”.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                return@Column
            }

            LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
                // Headers come from the entries themselves, so filtering can never leave
                // a category heading with nothing under it.
                items(visible, key = { it.id }) { entry ->
                    val isFirstOfCategory = visible.first { it.category == entry.category }.id == entry.id
                    if (isFirstOfCategory) SectionHeader(entry.category)
                    entry.content()
                }
            }
        }
    }
}

/**
 * Every download setting, for the sheet on the Downloads screen.
 *
 * Taken from the same list as the settings screen, so a new download setting appears in
 * both places. It draws a column and no lazy list, because the sheet scrolls.
 */
@Composable
fun DownloadSettingsList(viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val entries = settingEntries(
        state = state,
        signOut = SignOutState(),
        viewModel = viewModel,
        onOpenLicenses = {},
        onOpenPlaybackRecord = {},
        onOpenStats = {},
        onOpenAccounts = {},
        onOpenFeedback = {},
        onOpenConnection = {},
    )
    Column {
        entries.filter { it.category == DOWNLOADS_CATEGORY }.forEach { entry ->
            key(entry.id) { entry.content() }
        }
    }
}

/**
 * The whole settings surface, declared once.
 *
 * Kept as data rather than as a hand-written column so that search, ordering and
 * rendering all read from the same list.
 *
 * In the order a listener looks for things: how it plays first (speed, skipping, the sleep
 * timer, sound), then what plays next and podcast trimming, then the library, downloads,
 * streaming, headphones and the car, notices and notifications, and last the account,
 * diagnostics and About. Each category is declared in one piece; `SettingsBehaviourTest`
 * fails when one is split.
 */
@Composable
internal fun settingEntries(
    state: SettingsUiState,
    signOut: SignOutState,
    viewModel: SettingsViewModel,
    onOpenLicenses: () -> Unit,
    onOpenPlaybackRecord: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenFeedback: () -> Unit,
    onOpenConnection: () -> Unit,
): List<SettingEntry> {
    val settings = state.settings
    val rewind = settings.resumeRewind
    val downloads = state.downloads
    val queue = state.queue
    val library = state.library

    // Wrapped because a phone with no browser installed throws rather than declining, and a
    // link to a web page is not worth crashing the settings screen over.
    val uriHandler = LocalUriHandler.current
    val openLink: (String) -> Unit = { address -> runCatching { uriHandler.openUri(address) } }

    return buildList {
        add(
            SettingEntry(
                id = "speed-default",
                category = "Speed",
                title = "Default speed",
                keywords = "tempo rate faster slower 1.5x 2x pace",
            ) {
                SpeedRow(
                    title = "Default speed",
                    speed = settings.speed.defaultSpeed,
                    onChange = viewModel::setDefaultSpeed,
                )
            },
        )
        add(
            SettingEntry(
                id = "speed-podcast-separate",
                category = "Speed",
                title = "Separate speed for podcasts",
                keywords = "podcast rate tempo different pace",
            ) {
                SwitchRow(
                    title = "Separate speed for podcasts",
                    subtitle = "Podcasts often suit a different pace to books",
                    checked = settings.speed.separatePodcastSpeed,
                    onChange = viewModel::setSeparatePodcastSpeed,
                )
            },
        )
        if (settings.speed.separatePodcastSpeed) {
            add(
                SettingEntry(
                    id = "speed-podcast-default",
                    category = "Speed",
                    title = "Default podcast speed",
                    keywords = "podcast rate tempo pace",
                ) {
                    SpeedRow(
                        title = "Default podcast speed",
                        speed = settings.speed.defaultPodcastSpeed,
                        onChange = viewModel::setDefaultPodcastSpeed,
                    )
                },
            )
        }
        add(
            SettingEntry(
                id = "speed-remember-book",
                category = "Speed",
                title = "Remember speed per book",
                keywords = "per book narrator remember sticky",
            ) {
                SwitchRow(
                    title = "Remember speed per book",
                    subtitle = null,
                    checked = settings.speed.rememberPerBook,
                    onChange = viewModel::setRememberPerBook,
                )
            },
        )
        add(
            SettingEntry(
                id = "speed-remember-podcast",
                category = "Speed",
                title = "Remember speed per podcast",
                keywords = "per podcast series episode narrator remember sticky",
            ) {
                SwitchRow(
                    title = "Remember speed per podcast",
                    subtitle = "Kept for the whole podcast, not one episode — the narrator is the same",
                    checked = settings.speed.rememberPerPodcast,
                    onChange = viewModel::setRememberPerPodcast,
                )
            },
        )
        add(
            SettingEntry(
                id = "speed-presets",
                category = "Speed",
                title = "Speed presets",
                keywords = "presets choices chips one tap 1.5x 2x custom",
            ) {
                PresetEditor(
                    presets = settings.speed.presets,
                    onAdd = viewModel::addSpeedPreset,
                    onRemove = viewModel::removeSpeedPreset,
                )
            },
        )

        add(
            SettingEntry(
                id = "skip-back",
                category = "Skipping and buttons",
                title = "Skip back",
                keywords = "rewind back seconds jump replay again re-listen missed",
            ) {
                ChoiceRow(
                    title = "Skip back",
                    subtitle = "Used most often, to re-hear something missed",
                    options = PlayerSettings.SKIP_CHOICES,
                    selected = settings.skipBackSec,
                    format = ::formatSeconds,
                    onSelect = viewModel::setSkipBack,
                )
            },
        )
        add(
            SettingEntry(
                id = "skip-forward",
                category = "Skipping and buttons",
                title = "Skip forward",
                keywords = "forward fast skip ahead seconds jump",
            ) {
                ChoiceRow(
                    title = "Skip forward",
                    subtitle = null,
                    options = PlayerSettings.SKIP_CHOICES,
                    selected = settings.skipForwardSec,
                    format = ::formatSeconds,
                    onSelect = viewModel::setSkipForward,
                )
            },
        )
        add(
            SettingEntry(
                id = "buttons-player",
                category = "Skipping and buttons",
                title = "Buttons in the player",
                keywords = "controls transport chapter layout screen show hide",
            ) {
                ButtonPicker(
                    title = "In the player",
                    subtitle = "The skip pair is always shown. Choose what else appears.",
                    selected = settings.playerButtons,
                    onToggle = viewModel::togglePlayerButton,
                )
            },
        )

        add(
            SettingEntry(
                id = "resume-rewind",
                category = "Rewind after a pause",
                title = "Rewind after a pause",
                keywords = "smart rewind resume play again back seconds missed interruption pause",
            ) {
                SwitchRow(
                    title = "Rewind after a pause",
                    subtitle = "Play goes back a little, more after a longer pause, " +
                        "so you hear the start of the sentence again",
                    checked = rewind.enabled,
                    onChange = viewModel::setResumeRewindEnabled,
                )
            },
        )
        if (rewind.enabled) {
            val shortPause = formatMillis(rewind.shortPauseUnderMs)
            add(
                SettingEntry(
                    id = "resume-rewind-short-under",
                    category = "Rewind after a pause",
                    title = "Short pause",
                    keywords = "smart rewind short pause length threshold under seconds headset blip",
                ) {
                    AmountRow(
                        title = "Short pause",
                        subtitle = "A pause shorter than this gets the short pause rewind",
                        presets = SmartRewind.Settings.SHORT_PAUSE_UNDER_CHOICES,
                        selected = rewind.shortPauseUnderMs,
                        range = SmartRewind.MIN_SHORT_PAUSE_UNDER_MS..SmartRewind.MAX_SHORT_PAUSE_UNDER_MS,
                        onSelect = viewModel::setShortPauseUnderMs,
                    )
                },
            )
            add(
                SettingEntry(
                    id = "resume-rewind-short",
                    category = "Rewind after a pause",
                    title = "Short pause rewind",
                    keywords = "smart rewind short pause blip headset glitch second resume back",
                ) {
                    AmountRow(
                        title = "Short pause rewind",
                        subtitle = "After a pause of less than $shortPause. Off if a headset pauses by itself",
                        presets = SmartRewind.Settings.SHORT_PAUSE_CHOICES,
                        selected = rewind.shortPauseRewindMs,
                        range = 0..MAX_TYPED_REWIND_MS,
                        offAtZero = true,
                        onSelect = viewModel::setShortPauseRewindMs,
                    )
                },
            )
            add(
                SettingEntry(
                    id = "resume-rewind-min",
                    category = "Rewind after a pause",
                    title = "Minimum rewind",
                    keywords = "smart rewind minimum least smallest resume back seconds",
                ) {
                    AmountRow(
                        title = "Minimum rewind",
                        subtitle = "After a pause of $shortPause. Longer pauses rewind more",
                        presets = SmartRewind.Settings.MIN_CHOICES,
                        selected = rewind.minRewindMs,
                        range = 0..MAX_TYPED_REWIND_MS,
                        onSelect = viewModel::setMinRewindMs,
                    )
                },
            )
            add(
                SettingEntry(
                    id = "resume-rewind-max",
                    category = "Rewind after a pause",
                    title = "Maximum rewind",
                    keywords = "smart rewind maximum most largest resume back seconds long pause",
                ) {
                    AmountRow(
                        title = "Maximum rewind",
                        subtitle = "After the longest pauses. Never less than the minimum",
                        presets = SmartRewind.Settings.MAX_CHOICES,
                        selected = rewind.maxRewindMs,
                        range = 0..MAX_TYPED_REWIND_MS,
                        onSelect = viewModel::setMaxRewindMs,
                    )
                },
            )
            add(
                SettingEntry(
                    id = "resume-rewind-full-after",
                    category = "Rewind after a pause",
                    title = "Full rewind after",
                    keywords = "smart rewind full maximum pause length hour minutes long",
                ) {
                    ChoiceRow(
                        title = "Full rewind after",
                        subtitle = "A pause this long, or longer, gets the maximum rewind",
                        options = SmartRewind.Settings.FULL_AFTER_CHOICES,
                        selected = rewind.fullRewindAfterMs,
                        format = { formatPauseLength(it / 1_000) },
                        onSelect = viewModel::setFullRewindAfterMs,
                    )
                },
            )
        }

        add(
            SettingEntry(
                id = "sleep-survives-pause",
                category = "Sleep timer",
                title = "Keep the timer through a pause",
                keywords = "sleep timer pause cancel keep armed resume interruption",
            ) {
                SwitchRow(
                    title = "Keep the timer through a pause",
                    subtitle = "A pause is usually an interruption, not a decision to stay awake",
                    checked = settings.sleep.survivesPause,
                    onChange = viewModel::setSleepSurvivesPause,
                )
            },
        )
        add(
            SettingEntry(
                id = "sleep-fade",
                category = "Sleep timer",
                title = "Fade out before stopping",
                keywords = "sleep timer fade volume gentle wake stop night bed",
            ) {
                ChoiceRow(
                    title = "Fade out before stopping",
                    subtitle = "Stopping dead wakes people up, which rather defeats the point",
                    options = SleepSettings.FADE_CHOICES,
                    selected = settings.sleep.fadeSeconds,
                    format = { if (it == 0) "No fade" else formatSeconds(it) },
                    onSelect = viewModel::setSleepFadeSeconds,
                )
            },
        )
        add(
            SettingEntry(
                id = "sleep-rewind",
                category = "Sleep timer",
                title = "Rewind when you come back",
                keywords = "sleep timer rewind back missed asleep resume night",
            ) {
                ChoiceRow(
                    title = "Rewind when you come back",
                    subtitle = "Whatever played in the last minutes before sleep was not " +
                        "really heard",
                    options = SleepSettings.REWIND_CHOICES,
                    selected = settings.sleep.rewindOnWakeSec,
                    format = { if (it == 0) "Off" else formatSeconds(it) },
                    onSelect = viewModel::setRewindOnWakeSec,
                )
            },
        )
        add(
            SettingEntry(
                id = "sleep-shake",
                category = "Sleep timer",
                title = "Shake to add more time",
                keywords = "sleep timer shake extend accelerometer motion dark night more",
            ) {
                SwitchRow(
                    title = "Shake to add more time",
                    subtitle = "Buys more time without finding the screen in the dark",
                    checked = settings.sleep.shakeToExtend,
                    onChange = viewModel::setShakeToExtend,
                )
            },
        )
        if (settings.sleep.shakeToExtend) {
            add(
                SettingEntry(
                    id = "sleep-shake-sensitivity",
                    category = "Sleep timer",
                    title = "How hard to shake",
                    keywords = "sleep timer shake sensitivity threshold accidental",
                ) {
                    ChoiceRow(
                        title = "How hard to shake",
                        subtitle = "Too sensitive and rolling over resets the timer",
                        options = SleepSettings.SENSITIVITY_CHOICES,
                        selected = settings.sleep.shakeSensitivity,
                        format = { level -> listOf("A firm shake", "Normal", "A nudge")[level - 1] },
                        onSelect = viewModel::setShakeSensitivity,
                    )
                },
            )
        }
        // Always shown: the sleep sheet's "Add" chip uses this value with shake off too.
        add(
            SettingEntry(
                id = "sleep-extend",
                category = "Sleep timer",
                title = "How much time a shake adds",
                keywords = "sleep timer extend minutes shake more time add",
            ) {
                ChoiceRow(
                    title = "How much time a shake adds",
                    subtitle = "The sleep timer's Add button adds the same time",
                    options = SleepSettings.EXTEND_CHOICES,
                    selected = settings.sleep.extendMinutes,
                    format = { "$it min" },
                    onSelect = viewModel::setSleepExtendMinutes,
                )
            },
        )

        add(
            SettingEntry(
                id = "skip-silence",
                category = "Sound",
                title = "Skip silence",
                keywords = "silence gaps pauses trim shorten faster podcast dead air",
            ) {
                SwitchRow(
                    title = "Skip silence",
                    subtitle = "Shortens long gaps. Saves real time on a badly mastered " +
                        "recording, and clips pauses a narrator meant to be there.",
                    checked = settings.audio.skipSilence,
                    onChange = viewModel::setSkipSilence,
                )
            },
        )
        add(
            SettingEntry(
                id = "volume-boost",
                category = "Sound",
                title = "Volume boost",
                keywords = "volume loud quiet gain boost car bluetooth headphones louder amplify",
            ) {
                ChoiceRow(
                    title = "Volume boost",
                    subtitle = "For quiet recordings. Past a point this is distortion rather " +
                        "than volume, so the range is deliberately short.",
                    options = AudioSettings.BOOST_CHOICES_DB,
                    selected = settings.audio.volumeBoostDb,
                    format = { if (it == 0) "Off" else "+${it} dB" },
                    onSelect = viewModel::setVolumeBoostDb,
                )
            },
        )
        add(
            SettingEntry(
                id = "duck-on-interruption",
                category = "Sound",
                title = "Lower the volume for interruptions",
                keywords = "duck ducking interruption notification navigation satnav lower quieter pause",
            ) {
                SwitchRow(
                    title = "Lower the volume for interruptions",
                    subtitle = "A navigation prompt lowers the book rather than cutting it. " +
                        "Off, anything short pauses instead.",
                    checked = settings.audio.duckOnInterruption,
                    onChange = viewModel::setDuckOnInterruption,
                )
            },
        )

        add(
            SettingEntry(
                id = "queue-continue-series",
                category = "Up next",
                title = "Carry on with a series",
                keywords = "queue series next book autoplay continue automatic end",
            ) {
                SwitchRow(
                    title = "Carry on with a series",
                    subtitle = "When the queue is empty, follow a finished book with the next " +
                        "unstarted one in its series",
                    checked = queue.continueSeries,
                    onChange = viewModel::setContinueSeries,
                )
            },
        )
        add(
            SettingEntry(
                id = "queue-continue-podcast",
                category = "Up next",
                title = "Carry on with a podcast",
                keywords = "queue podcast next episode autoplay continue automatic end",
            ) {
                SwitchRow(
                    title = "Carry on with a podcast",
                    subtitle = "Follow a finished episode with the next one published",
                    checked = queue.continuePodcast,
                    onChange = viewModel::setContinuePodcast,
                )
            },
        )
        add(
            SettingEntry(
                id = "podcast-order",
                category = "Up next",
                title = "Which way a podcast runs",
                keywords = "podcast order oldest newest first serial chronological episodes " +
                    "autoplay sequence",
            ) {
                ChoiceRow(
                    title = "Which way a podcast runs",
                    subtitle = "Newest suits a news show, oldest a serial. Any podcast can be " +
                        "set differently from its own page.",
                    options = listOf(false, true),
                    selected = queue.podcastOldestFirst,
                    format = { oldest -> if (oldest) "Oldest first" else "Newest first" },
                    onSelect = viewModel::setPodcastOldestFirst,
                )
            },
        )
        add(
            SettingEntry(
                id = "queue-ask-first",
                category = "Up next",
                title = "Ask before starting something new",
                keywords = "queue confirm ask pause prompt autoplay stop end of book",
            ) {
                SwitchRow(
                    title = "Ask before starting something new",
                    subtitle = "Only applies to lugu's own suggestions — anything you queued " +
                        "yourself always plays",
                    checked = queue.askBeforeSuggestion,
                    onChange = viewModel::setAskBeforeSuggestion,
                )
            },
        )

        add(
            SettingEntry(
                id = "trim-intro",
                category = "Podcast trimming",
                title = "Skip the intro",
                keywords = "podcast intro sting theme tune opening skip trim seconds start jingle",
            ) {
                ChoiceRow(
                    title = "Skip the intro",
                    // The one line that stops this reading as broken. A listener who sets
                    // 15s here, then hears a show's full intro, has to be able to work out
                    // why without filing a bug about it.
                    subtitle = "Where a podcast starts from. Each show can be set differently " +
                        "from its own page.",
                    options = PodcastTrim.TRIM_CHOICES_SEC,
                    selected = settings.skip.defaultTrim.introSec,
                    format = { if (it == 0) "Off" else formatSeconds(it) },
                    onSelect = viewModel::setDefaultTrimIntro,
                )
            },
        )
        add(
            SettingEntry(
                id = "trim-outro",
                category = "Podcast trimming",
                title = "Skip the outro",
                keywords = "podcast outro credits ending closing skip trim seconds end signoff",
            ) {
                ChoiceRow(
                    title = "Skip the outro",
                    subtitle = null,
                    options = PodcastTrim.TRIM_CHOICES_SEC,
                    selected = settings.skip.defaultTrim.outroSec,
                    format = { if (it == 0) "Off" else formatSeconds(it) },
                    onSelect = viewModel::setDefaultTrimOutro,
                )
            },
        )
        add(
            SettingEntry(
                id = "trim-adverts",
                category = "Podcast trimming",
                title = "Skip marked adverts",
                keywords = "podcast advert ads advertising sponsor commercial promo skip chapters marked",
            ) {
                SwitchRow(
                    title = "Skip marked adverts",
                    subtitle = "Only where the episode says where they are, with a chapter " +
                        "named as advertising. An unmarked advert is not found.",
                    checked = settings.skip.defaultTrim.skipMarkedAdverts,
                    onChange = viewModel::setDefaultTrimAdverts,
                )
            },
        )
        add(
            SettingEntry(
                id = "announce-skips",
                category = "Podcast trimming",
                title = "Say when something was skipped",
                keywords = "podcast skip notice announce undo silent tell notification trim advert",
            ) {
                SwitchRow(
                    title = "Say when something was skipped",
                    subtitle = "A silent skip and a lost minute of audio look the same. The " +
                        "notice carries an Undo.",
                    checked = settings.skip.announceSkips,
                    onChange = viewModel::setAnnounceSkips,
                )
            },
        )

        add(
            SettingEntry(
                id = "library-media-types",
                category = "Library",
                title = "What to show",
                keywords = "hide podcasts books media type tabs disable remove show library",
            ) {
                MediaTypePicker(
                    hidden = library.hiddenMediaTypes,
                    onToggle = { type, hidden -> viewModel.setMediaTypeHidden(type, hidden) },
                )
            },
        )
        add(
            SettingEntry(
                id = "library-start-tab",
                category = "Library",
                title = "Which tab opens first",
                keywords = "start home library default tab open launch first screen",
            ) {
                ChoiceRow(
                    title = "Which tab opens first",
                    subtitle = "Home is the shelves and one-tap resume; Library is the whole grid",
                    options = StartTab.entries,
                    selected = library.startTab,
                    format = { it.label },
                    onSelect = viewModel::setStartTab,
                )
            },
        )
        add(
            SettingEntry(
                id = "library-shelves",
                category = "Library",
                title = "Shelves on Home",
                keywords = "shelves home order reorder hide show continue downloaded series " +
                    "arrange move rows",
            ) {
                ShelfEditor(
                    order = library.arrangeShelves(ShelfKind.entries) { it.name },
                    hidden = library.hiddenShelves,
                    onToggle = { kind, hidden -> viewModel.setShelfHidden(kind.name, hidden) },
                    onMove = { kind, up -> viewModel.moveShelf(kind.name, up) },
                )
            },
        )
        add(
            SettingEntry(
                id = "library-shelves-scope",
                category = "Library",
                title = "Shelves follow the library picker",
                keywords = "shelves home library filter scope continue listening podcasts mixed",
            ) {
                SwitchRow(
                    title = "Shelves follow the library picker",
                    subtitle = "On, the shelves show only the library you picked. Off, they " +
                        "span everything you are part-way through.",
                    checked = library.shelvesFollowLibrary,
                    onChange = viewModel::setShelvesFollowLibrary,
                )
            },
        )
        add(
            SettingEntry(
                id = "stats",
                category = "Library",
                title = "Listening stats",
                keywords = "stats statistics history hours time listened streak total " +
                    "how much progress record chart week year most",
            ) {
                LinkRow(
                    title = "Listening stats",
                    subtitle = "Hours, days in a row and what you have listened to most, " +
                        "counted from lugu's own record rather than the server's",
                    onClick = onOpenStats,
                )
            },
        )

        add(
            SettingEntry(
                id = "download-wifi",
                category = DOWNLOADS_CATEGORY,
                title = "Download on Wi-Fi only",
                keywords = "wifi mobile data cellular metered offline allowance roaming",
            ) {
                SwitchRow(
                    title = "Wi-Fi only",
                    subtitle = "A book is often a gigabyte or two",
                    checked = downloads.wifiOnly,
                    onChange = viewModel::setWifiOnly,
                )
            },
        )
        add(
            SettingEntry(
                id = "download-charging",
                category = DOWNLOADS_CATEGORY,
                title = "Only while charging",
                keywords = "charging battery power plugged offline",
            ) {
                SwitchRow(
                    title = "Only while charging",
                    subtitle = null,
                    checked = downloads.requiresCharging,
                    onChange = viewModel::setRequiresCharging,
                )
            },
        )
        add(
            SettingEntry(
                id = "download-cap",
                category = DOWNLOADS_CATEGORY,
                title = "Storage cap",
                keywords = "storage space limit size gb full disk offline",
            ) {
                StorageCapRow(downloads.storageCapBytes, onSetCap = { viewModel.setStorageCap(it) })
            },
        )
        add(
            SettingEntry(
                id = "download-auto-delete",
                category = DOWNLOADS_CATEGORY,
                title = "Delete books you have listened to",
                keywords = "auto delete cleanup finished listened complete reclaim space tidy",
            ) {
                // "Remove finished downloads" was ambiguous in the one way that matters:
                // finished *downloading* would mean deleting things the moment they
                // arrive. Say which finished is meant, and spell out the intervals.
                ChoiceRow(
                    title = "Delete books you have listened to",
                    subtitle = "Applies once you reach the end. Deletes the files only; your " +
                        "position and history are kept.",
                    options = DownloadSettings.AUTO_DELETE_CHOICES_DAYS,
                    selected = downloads.autoDeleteFinishedAfterDays,
                    format = ::formatAutoDeleteDelay,
                    onSelect = viewModel::setAutoDeleteFinishedAfterDays,
                )
            },
        )
        add(
            SettingEntry(
                id = "auto-download-queue",
                category = DOWNLOADS_CATEGORY,
                title = DownloadSettings.AUTO_DOWNLOAD_QUEUE_TITLE,
                keywords = "download what is queued downloading ahead auto download queue ahead offline " +
                    "automatic prefetch wifi unmetered up next",
            ) {
                SwitchRow(
                    title = DownloadSettings.AUTO_DOWNLOAD_QUEUE_TITLE,
                    subtitle = downloads.autoDownloadQueueNote,
                    checked = downloads.autoDownloadQueue,
                    onChange = viewModel::setAutoDownloadQueue,
                )
            },
        )
        add(
            SettingEntry(
                id = "auto-download-series",
                category = DOWNLOADS_CATEGORY,
                title = "Keep the next in a series ready",
                keywords = "downloading ahead auto download series next book ahead offline automatic",
            ) {
                ChoiceRow(
                    title = "Keep the next in a series ready",
                    subtitle = "Only for series you have already started",
                    options = DownloadSettings.AUTO_DOWNLOAD_COUNT_CHOICES,
                    selected = downloads.autoDownloadNextInSeries,
                    format = { if (it == 0) "Off" else "$it" },
                    onSelect = viewModel::setAutoDownloadNextInSeries,
                )
            },
        )
        add(
            SettingEntry(
                id = "auto-download-episodes",
                category = DOWNLOADS_CATEGORY,
                title = "Keep recent episodes ready",
                keywords = "downloading ahead auto download podcast episodes latest ahead offline " +
                    "automatic",
            ) {
                ChoiceRow(
                    title = "Keep recent episodes ready",
                    subtitle = "Only for podcasts you are listening to. To get every new episode of " +
                        "one podcast, use the switch on its page",
                    options = DownloadSettings.AUTO_DOWNLOAD_COUNT_CHOICES,
                    selected = downloads.autoDownloadLatestEpisodes,
                    format = { if (it == 0) "Off" else "$it" },
                    onSelect = viewModel::setAutoDownloadLatestEpisodes,
                )
            },
        )

        add(
            SettingEntry(
                id = "stream-buffer",
                category = "Streaming",
                title = "Read ahead while streaming",
                keywords = "stream buffer ahead tunnel lift dropout signal network data lag stall " +
                    "underground offline gap",
            ) {
                ChoiceRow(
                    title = "Read ahead while streaming",
                    subtitle = "How long a gap in the signal a book can play through. Spoken " +
                        "word is small, so minutes cost a couple of megabytes.",
                    options = StreamSettings.BUFFER_CHOICES_MIN,
                    selected = settings.stream.bufferAheadMinutes,
                    format = { "$it min" },
                    onSelect = viewModel::setBufferAheadMinutes,
                )
            },
        )
        add(
            SettingEntry(
                id = "stream-retain",
                category = "Streaming",
                title = "Keep what you have streamed",
                keywords = "stream cache keep disk storage retain replay reuse space megabytes " +
                    "temporary scratch offline",
            ) {
                ChoiceRow(
                    title = "Keep what you have streamed",
                    // Said plainly because the two look identical on disk and are not the
                    // same promise: a download was asked for and is kept until it is
                    // deleted, this is scratch space that disappears on its own.
                    subtitle = "Disposable, and never a download. The oldest goes first when " +
                        "this fills, and nothing you downloaded is deleted to make room.",
                    options = StreamSettings.RETAIN_CHOICES_MB,
                    selected = settings.stream.retainStreamedMb,
                    format = ::formatRetainedAudio,
                    onSelect = viewModel::setRetainStreamedMb,
                )
            },
        )

        add(
            SettingEntry(
                id = "headset-next",
                category = "Headphones and car",
                title = "What the next button does",
                keywords = "headset buttons headphones headset bluetooth remote watch next forward " +
                    "button press " +
                    "avrcp car controls",
            ) {
                ChoiceRow(
                    title = "What the next button does",
                    subtitle = "A book has no tracks, so \"next\" has to mean something chosen",
                    options = HeadsetAction.entries,
                    selected = settings.headset.nextAction,
                    format = { it.label },
                    onSelect = viewModel::setHeadsetNextAction,
                )
            },
        )
        add(
            SettingEntry(
                id = "headset-previous",
                category = "Headphones and car",
                title = "What the previous button does",
                keywords = "headset buttons headphones headset bluetooth remote watch previous back " +
                    "button press " +
                    "avrcp car controls rewind",
            ) {
                ChoiceRow(
                    title = "What the previous button does",
                    subtitle = "Android's own default here seeks to zero on a single-file book, " +
                        "which is how a forty-hour book loses its place to one press",
                    options = HeadsetAction.entries,
                    selected = settings.headset.previousAction,
                    format = { it.label },
                    onSelect = viewModel::setHeadsetPreviousAction,
                )
            },
        )
        add(
            SettingEntry(
                id = "route-pause",
                category = "Headphones and car",
                title = "Pause when headphones disconnect",
                keywords = "bluetooth headphones unplug disconnect pause car noisy",
            ) {
                SwitchRow(
                    title = "Pause when headphones disconnect",
                    subtitle = "Otherwise a book carries on playing to an empty room",
                    checked = settings.route.pauseOnDisconnect,
                    onChange = viewModel::setPauseOnDisconnect,
                )
            },
        )
        add(
            SettingEntry(
                id = "route-resume-headphones",
                category = "Headphones and car",
                title = "Resume when headphones reconnect",
                keywords = "bluetooth headphones reconnect resume continue automatic",
            ) {
                SwitchRow(
                    title = "Resume when headphones reconnect",
                    subtitle = "Off by default: reconnecting headphones does not always mean " +
                        "carry on right now",
                    checked = settings.route.resumeOnHeadphones,
                    onChange = viewModel::setResumeOnHeadphones,
                )
            },
        )
        add(
            SettingEntry(
                id = "route-resume-car",
                category = "Headphones and car",
                title = "Resume when the car connects",
                keywords = "bluetooth car resume drive automatic engine android auto",
            ) {
                SwitchRow(
                    title = "Resume when the car connects",
                    subtitle = "A car connecting usually means the engine just started",
                    checked = settings.route.resumeInCar,
                    onChange = viewModel::setResumeInCar,
                )
            },
        )
        if (viewModel.autoPlaySupported) {
            add(
                SettingEntry(
                    id = "auto-play",
                    category = "Headphones and car",
                    title = "Start playing when a device connects",
                    keywords = "auto play automatic start headphones bluetooth connect resume " +
                        "tasker automation begin",
                ) {
                    SwitchRow(
                        title = "Start playing when a device connects",
                        subtitle = "Picks up the last thing you were listening to, even with " +
                            "the app closed. Only for the devices you choose below",
                        checked = settings.autoPlay.enabled,
                        onChange = viewModel::setAutoPlayEnabled,
                    )
                },
            )
            add(
                SettingEntry(
                    id = "auto-play-devices",
                    category = "Headphones and car",
                    title = "Devices that start a book",
                    keywords = "device headphones earbuds car choose pick add remove pair " +
                        "bluetooth which auto play",
                ) {
                    AutoPlayDevices(
                        devices = settings.autoPlay.devices,
                        usesSystemPicker = viewModel.usesSystemDevicePicker,
                        message = state.autoPlayMessage,
                        pending = viewModel.devicePicker,
                        onChoose = viewModel::chooseAutoPlayDevice,
                        onPickerLaunched = viewModel::devicePickerLaunched,
                        onPicked = viewModel::onDevicePicked,
                        pairedDevices = viewModel::pairedDevices,
                        onAdd = viewModel::addAutoPlayDevice,
                        onRemove = viewModel::removeAutoPlayDevice,
                        onDismissMessage = viewModel::dismissAutoPlayMessage,
                    )
                },
            )
            add(
                SettingEntry(
                    id = "auto-play-wait",
                    category = "Headphones and car",
                    title = "Extra wait before it starts",
                    keywords = "wait delay seconds auto play start pause before begin " +
                        "immediately switch over route",
                ) {
                    ChoiceRow(
                        title = "Extra wait before it starts",
                        subtitle = "It already waits for the audio to move to the device. " +
                            "Add a moment on top if the first words still get clipped",
                        options = AutoPlay.WAIT_CHOICES_SEC,
                        selected = settings.autoPlay.waitSec,
                        format = { if (it == 0) "None" else formatSeconds(it) },
                        onSelect = viewModel::setAutoPlayWaitSec,
                    )
                },
            )
        }

        add(
            SettingEntry(
                id = "notice-duration",
                category = "Notices and notifications",
                title = "How long a notice stays up",
                keywords = "toast snackbar popup message rewound jumped undo timeout dismiss duration",
            ) {
                ChoiceRow(
                    title = "How long a notice stays up",
                    subtitle = "Applies to the rewound and jumped notices, which carry an Undo",
                    options = PlayerSettings.NOTICE_CHOICES,
                    selected = settings.noticeSeconds,
                    format = ::formatSeconds,
                    onSelect = viewModel::setNoticeSeconds,
                )
            },
        )
        add(
            SettingEntry(
                id = "buttons-notification",
                category = "Notices and notifications",
                title = "Buttons in the notification",
                keywords = "notification lock screen controls headphones bluetooth chapter show " +
                    "hide order arrange icons position",
            ) {
                OrderedButtonPicker(
                    title = "In the notification",
                    subtitle = "Tap in the order you want them. Space is tight here; fewer is " +
                        "usually better.",
                    selected = settings.notificationButtons,
                    onToggle = viewModel::toggleNotificationButton,
                )
            },
        )
        add(
            SettingEntry(
                id = "notification-persistence",
                category = "Notices and notifications",
                title = "How long the notification stays",
                keywords = "buttons notification persistent disappears vanishes resume ready lock " +
                    "screen paused shade sticky always",
            ) {
                ChoiceRow(
                    title = "How long the notification stays",
                    subtitle = "\"Always ready\" also loads the last thing you played when " +
                        "lugu opens, so a headset button works straight away. It never " +
                        "starts playing on its own.",
                    options = NotificationPersistence.entries,
                    selected = settings.notification,
                    format = { it.label },
                    onSelect = viewModel::setNotificationPersistence,
                )
            },
        )
        add(
            SettingEntry(
                id = "notify-new-episodes",
                category = "Notices and notifications",
                title = "Tell me about new episodes",
                keywords = "downloading ahead notification podcast new episode alert notify",
            ) {
                SwitchRow(
                    title = "Tell me about new episodes",
                    // The second sentence exists because without it this feature looks
                    // broken for its first six hours. New is decided by comparing a
                    // podcast's episode ids before and after a refresh, so the first
                    // refresh after switching this on establishes the baseline and
                    // reports nothing — which is indistinguishable from a switch that
                    // does not work.
                    subtitle = "One quiet notification for the batch, for podcasts you are " +
                        "listening to or that download new episodes. The first check after switching this on only takes " +
                        "stock — anything new arrives from the one after it.",
                    checked = downloads.notifyNewEpisodes,
                    onChange = viewModel::setNotifyNewEpisodes,
                )
            },
        )
        add(
            SettingEntry(
                id = "notify-new-books",
                category = "Notices and notifications",
                title = "Tell me about new books",
                keywords = "downloading ahead notification new book audiobook added arrived library " +
                    "alert notify",
            ) {
                SwitchRow(
                    title = "Tell me about new books",
                    // The second sentence for the reason the episode row gives: a first
                    // sync that only takes stock must not read as a broken switch.
                    subtitle = "A quiet notification when a book arrives in a library you " +
                        "have opened. The first sync after signing in or changing account " +
                        "only takes stock.",
                    checked = downloads.notifyNewBooks,
                    onChange = viewModel::setNotifyNewBooks,
                )
            },
        )

        add(
            SettingEntry(
                id = "account",
                category = "Account",
                title = "Account",
                // The Connection link lives in this entry, so its words are here too: people
                // arrive at it with "proxy", "header" or "certificate", not "account".
                keywords = "server sign out log out user session address web client browser " +
                    "website open in browser audiobookshelf connection network local home " +
                    "wifi second address proxy header headers custom cloudflare access " +
                    "certificate client certificate mtls tls",
            ) {
                state.account?.let { account ->
                    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                        Text(account.username, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            account.baseUrl,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                LinkRow(
                    title = "Connection",
                    subtitle = "A second address for your own network, custom headers for a " +
                        "proxy, and a client certificate",
                    onClick = onOpenConnection,
                )
                state.account?.let { account ->
                    LinkRow(
                        title = "Open the web client",
                        subtitle = if (state.webClientReachable) {
                            "Everything lugu cannot do yet, on the same server, in your " +
                                "browser. You may have to sign in there."
                        } else {
                            "Opens your server in your browser. The custom header or client " +
                                "certificate set up here stays in lugu, so the browser may " +
                                "be turned away before it reaches Audiobookshelf."
                        },
                        onClick = { openLink(WebClient.home(account.baseUrl)) },
                    )
                }
                // Two taps rather than a dialog; see [SignOutButton]. The screen leaves
                // when the sign-out has finished, not when it starts.
                SignOutButton(
                    onSignOut = viewModel::signOut,
                    busy = signOut.busy,
                    problem = signOut.problem,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            },
        )
        add(
            SettingEntry(
                id = "accounts",
                category = "Account",
                title = "Accounts",
                keywords = "account accounts server servers switch add second another " +
                    "multiple user sign in out login logout profile",
            ) {
                LinkRow(
                    title = "Accounts",
                    subtitle = "Add a second server, and switch between them. Each keeps " +
                        "its own library, progress and downloads",
                    onClick = onOpenAccounts,
                )
            },
        )

        add(
            SettingEntry(
                id = "crash-reporting",
                category = "Diagnostics",
                title = "Send crash reports",
                keywords = "crash reports diagnostics telemetry analytics privacy bug error sentry data",
            ) {
                SwitchRow(
                    title = "Send crash reports",
                    subtitle = "Off by default. When on, a crash sends its stack trace, " +
                        "app version and device model — no account details, and nothing " +
                        "about what you were listening to.",
                    checked = state.crashReporting,
                    onChange = viewModel::setCrashReporting,
                )
            },
        )
        add(
            SettingEntry(
                id = "playback-record",
                category = "Diagnostics",
                title = "Why playback stopped",
                keywords = "stopped stopping paused itself crash log record diagnose bug " +
                    "playback halted silent debug",
            ) {
                // The record is local and always on — crash reporting is opt-in and off by
                // default, and a diagnosis that only works for people who switched on
                // telemetry is no diagnosis at all.
                LinkRow(
                    title = "Why playback stopped",
                    subtitle = "A local record of starts, stops, errors and the app being " +
                        "killed. Never sent anywhere on its own.",
                    onClick = onOpenPlaybackRecord,
                )
            },
        )
        add(
            SettingEntry(
                id = "feedback",
                category = "Diagnostics",
                title = "Send feedback",
                keywords = "feedback bug report problem contact suggest tell issue crash",
            ) {
                LinkRow(
                    title = "Send feedback",
                    subtitle = "Say what went wrong, and see exactly what gets sent before " +
                        "it goes",
                    onClick = onOpenFeedback,
                )
            },
        )

        add(
            SettingEntry(
                id = "version",
                category = "About",
                title = "Version",
                keywords = "version build number release which update installed about",
            ) {
                // A bug report needs it word for word, so a tap copies it. Android 13 and
                // later confirm a copy themselves, so nothing is added here.
                val version = installedVersion()
                val context = LocalContext.current
                InfoRow(
                    title = "Version",
                    value = version,
                    onClickLabel = "Copy the version",
                    onClick = { copyToClipboard(context, "lugu version", version) },
                )
            },
        )
        state.updates.newVersion?.let { version ->
            add(
                SettingEntry(
                    id = "new-version",
                    category = "About",
                    title = "New version",
                    keywords = "update upgrade release download apk github latest",
                ) {
                    LinkRow(
                        title = "Version $version is out",
                        subtitle = "Opens the download page on GitHub",
                        onClick = { state.updates.releaseUrl?.let(openLink) },
                    )
                },
            )
        }
        add(
            SettingEntry(
                id = "update-check",
                category = "About",
                title = "Look for new versions",
                keywords = "update upgrade check release notify github latest automatic privacy",
            ) {
                SwitchRow(
                    title = "Look for new versions",
                    subtitle = "Off by default. When on, lugu asks GitHub once a day, and GitHub sees " +
                        "your IP address. Nothing about you or your library is sent.",
                    checked = state.updates.enabled,
                    onChange = viewModel::setUpdateCheck,
                )
            },
        )
        add(
            SettingEntry(
                id = "licenses",
                category = "About",
                title = "Open source licenses",
                keywords = "about legal attribution credits notices libraries oss apache gpl",
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenLicenses)
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                ) {
                    Text("Open source licenses", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "The libraries lugu is built on, and their licenses",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )
    }
}

private const val DOWNLOADS_CATEGORY = "Downloads"

@Composable
private fun SectionHeader(title: String) {
    // A heading to TalkBack too, so a swipe by headings jumps category to category.
    Column(Modifier.semantics { heading() }) {
        Spacer(Modifier.height(16.dp))
        HorizontalDivider()
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 24.dp, top = 16.dp, bottom = 8.dp),
        )
    }
}

/**
 * A setting that is on or off.
 *
 * The whole row is the switch, for the reason [LinkRow] gives: the switch alone is a small
 * target at the far edge. The switch has no handler of its own, so the row is one control
 * and TalkBack reads the title, the subtitle and the state together, once.
 */
@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // A switch with no handler drops its 48 dp minimum, which would make every
        // one-line row shorter. The modifier keeps the size, so nothing on screen moves.
        Switch(
            checked = checked,
            onCheckedChange = null,
            modifier = Modifier.minimumInteractiveComponentSize(),
        )
    }
}

@Composable
private fun <T> ChoiceRow(
    title: String,
    subtitle: String?,
    options: List<T>,
    selected: T,
    format: (T) -> String,
    onSelect: (T) -> Unit,
    /** A last chip that opens something, for a value that is not in [options]. */
    otherLabel: String? = null,
    onOther: () -> Unit = {},
) {
    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        subtitle?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        // One choice of many, and each chip says which setting it belongs to: alone, "30 s,
        // selected" does not tell a screen-reader user what is thirty seconds.
        FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { option ->
                val label = format(option)
                FilterChip(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    label = { Text(label, maxLines = 1, softWrap = false) },
                    modifier = Modifier.semantics { contentDescription = "$title, $label" },
                )
            }
            otherLabel?.let { label ->
                AssistChip(
                    onClick = onOther,
                    label = { Text(label, maxLines = 1, softWrap = false) },
                    modifier = Modifier.semantics { contentDescription = "$title, $label" },
                )
            }
        }
    }
}

/** The ready caps, the listener's own number among them, and a chip to type any other. */
@Composable
internal fun StorageCapRow(capBytes: Long, onSetCap: (Long) -> Unit) {
    var typing by rememberSaveable { mutableStateOf(false) }
    ChoiceRow(
        title = "Storage cap",
        subtitle = "Downloads stop before this; nothing is ever deleted to make room",
        options = StorageCapText.choices(DownloadSettings.CAP_CHOICES_BYTES, capBytes),
        selected = capBytes,
        format = StorageCapText::label,
        onSelect = onSetCap,
        otherLabel = OTHER_CAP_LABEL,
        onOther = { typing = true },
    )
    if (typing) StorageCapDialog(capBytes, onSetCap, onDismiss = { typing = false })
}

/**
 * An amount in seconds: preset chips and a field for any other value, in one row. The chip
 * that matches the field is selected, also while the listener types. A typed value is saved
 * on Done or when the field loses focus, never on each key: "0" on the way to "0.25" would
 * otherwise save Off, and on the minimum it would push the short rewind down with it.
 *
 * The field accepts "0.5" and "0,5". Under one second it keeps two decimals, from one second
 * up whole seconds ([SmartRewind.snapMs]). A value out of range clamps. Text that is not a
 * number is not saved, and says so in reserved space under the field, so nothing below moves.
 */
@Composable
private fun AmountRow(
    title: String,
    subtitle: String?,
    presets: List<Int>,
    selected: Int,
    range: IntRange,
    onSelect: (Int) -> Unit,
    offAtZero: Boolean = false,
) {
    // The field's own text, fed by the field alone. A new stored value (a chip, a typed
    // value after snapping, or a push from another row) starts it again.
    var text by rememberSaveable(selected) { mutableStateOf(SmartRewind.formatSecondsText(selected)) }
    var message by remember(selected) { mutableStateOf<String?>(null) }
    var focused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val shown = readTypedAmount(text, range) ?: selected
    val label: (Int) -> String = { if (offAtZero && it == 0) "Off" else formatMillis(it) }

    fun commit() {
        val value = readTypedAmount(text, range)
        if (value == null) {
            message = "Type a number of seconds, for example 0.5 or 2"
            return
        }
        message = null
        if (value != selected) onSelect(value) else text = SmartRewind.formatSecondsText(value)
    }

    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        subtitle?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            presets.forEach { option ->
                val chip = label(option)
                FilterChip(
                    selected = option == shown,
                    onClick = {
                        text = SmartRewind.formatSecondsText(option)
                        message = null
                        onSelect(option)
                    },
                    label = { Text(chip, maxLines = 1, softWrap = false) },
                    modifier = Modifier.semantics { contentDescription = "$title, $chip" },
                )
            }
        }
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                message = null
            },
            label = { Text("Other amount") },
            suffix = { Text("s") },
            singleLine = true,
            isError = message != null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                commit()
                focusManager.clearFocus()
            }),
            modifier = Modifier
                .padding(top = 4.dp)
                .width(180.dp)
                .semantics { contentDescription = "$title, other amount in seconds" }
                .onFocusChanged { state ->
                    if (focused && !state.isFocused) commit()
                    focused = state.isFocused
                },
        )
        ReservedMessage(message = message, lines = 1, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun ButtonPicker(
    title: String,
    subtitle: String? = null,
    selected: Set<TransportButton>,
    onToggle: (TransportButton) -> Unit,
) {
    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        subtitle?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TransportButton.entries.forEach { button ->
                FilterChip(
                    selected = button in selected,
                    onClick = { onToggle(button) },
                    label = { Text(button.label, maxLines = 1, softWrap = false) },
                )
            }
        }
    }
}

/**
 * The notification's buttons, and the order they sit in.
 *
 * The tap order *is* the order, with the position shown on each chip. A separate reorder
 * control would be a second interaction for a list of four things, and a drag handle on a
 * chip is a gesture nobody discovers — this way the setting answers both questions with
 * one gesture, at the cost of having to remove and re-add to reshuffle.
 */
@Composable
private fun OrderedButtonPicker(
    title: String,
    subtitle: String?,
    selected: List<TransportButton>,
    onToggle: (TransportButton) -> Unit,
) {
    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        subtitle?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TransportButton.entries.forEach { button ->
                val position = selected.indexOf(button)
                FilterChip(
                    selected = position >= 0,
                    onClick = { onToggle(button) },
                    label = {
                        val label = if (position >= 0) "${position + 1}. ${button.label}" else button.label
                        Text(label, maxLines = 1, softWrap = false)
                    },
                )
            }
        }
        if (selected.isEmpty()) {
            Text(
                "With none chosen the notification keeps play and pause only.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/**
 * Which shelves appear on Home, and in what order.
 *
 * Up and down rather than drag: this list is six rows long and lives inside a scrolling
 * settings page, where a drag gesture fights the scroll it is nested in.
 */
@Composable
private fun ShelfEditor(
    order: List<ShelfKind>,
    hidden: Set<String>,
    onToggle: (ShelfKind, Boolean) -> Unit,
    onMove: (ShelfKind, Boolean) -> Unit,
) {
    // Hidden shelves are dropped by arrangeShelves, so they are listed after the visible
    // ones rather than vanishing — a switch you cannot find again is not a switch.
    val hiddenKinds = ShelfKind.entries.filter { it.name in hidden }

    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text("Shelves on Home", style = MaterialTheme.typography.bodyLarge)
        Text(
            "In the order they appear. Switch off the ones you never use.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        order.forEachIndexed { index, kind ->
            ShelfRow(
                kind = kind,
                visible = true,
                canMoveUp = index > 0,
                canMoveDown = index < order.lastIndex,
                onToggle = onToggle,
                onMove = onMove,
            )
        }
        hiddenKinds.forEach { kind ->
            ShelfRow(
                kind = kind,
                visible = false,
                canMoveUp = false,
                canMoveDown = false,
                onToggle = onToggle,
                onMove = onMove,
            )
        }
    }
}

@Composable
private fun ShelfRow(
    kind: ShelfKind,
    visible: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onToggle: (ShelfKind, Boolean) -> Unit,
    onMove: (ShelfKind, Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            kind.label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (visible) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { onMove(kind, true) }, enabled = canMoveUp) {
            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Move ${kind.label} up")
        }
        IconButton(onClick = { onMove(kind, false) }, enabled = canMoveDown) {
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Move ${kind.label} down")
        }
        Switch(
            checked = visible,
            onCheckedChange = { onToggle(kind, !it) },
            modifier = Modifier.semantics { contentDescription = "Show ${kind.label} on Home" },
        )
    }
}

@Composable
private fun SpeedRow(title: String, speed: Float, onChange: (Float) -> Unit) {
    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(8.dp))
        FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SpeedSettings.DEFAULT_PRESETS.forEach { option ->
                val label = formatSpeed(option)
                FilterChip(
                    selected = kotlin.math.abs(option - speed) < 0.01f,
                    onClick = { onChange(option) },
                    label = { Text(label, maxLines = 1, softWrap = false) },
                    modifier = Modifier.semantics { contentDescription = "$title, $label" },
                )
            }
        }
    }
}

@Composable
private fun PresetEditor(presets: List<Float>, onAdd: (Float) -> Unit, onRemove: (Float) -> Unit) {
    val candidates = listOf(0.8f, 0.9f, 1.0f, 1.1f, 1.2f, 1.3f, 1.4f, 1.5f, 1.6f, 1.8f, 2.0f, 2.5f, 3.0f)
    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text("Speed presets", style = MaterialTheme.typography.bodyLarge)
        Text(
            "Shown as one-tap options in the player",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            candidates.forEach { speed ->
                val chosen = presets.any { kotlin.math.abs(it - speed) < 0.01f }
                FilterChip(
                    selected = chosen,
                    onClick = { if (chosen) onRemove(speed) else onAdd(speed) },
                    label = { Text(formatSpeed(speed), maxLines = 1, softWrap = false) },
                )
            }
        }
    }
}

/**
 * The devices a connection from which starts a book.
 *
 * Two ways of choosing one, decided by what the phone supports rather than by a preference.
 * On Android 12 and later the system shows its own picker — lugu never sees the other
 * devices, and no Bluetooth permission is asked for. Before that there is no such picker, so
 * the paired devices are listed here instead, which is free on those versions.
 *
 * The device has to be switched on and in range for the system picker to offer it, and that
 * is said on screen rather than left to be discovered: "my headphones are not in the list"
 * otherwise looks exactly like a broken feature.
 */
@Composable
private fun AutoPlayDevices(
    devices: List<AutoPlayDevice>,
    usesSystemPicker: Boolean,
    message: String?,
    pending: StateFlow<IntentSender?>,
    onChoose: () -> Unit,
    onPickerLaunched: () -> Unit,
    onPicked: () -> Unit,
    pairedDevices: () -> List<AutoPlayDevice>,
    onAdd: (AutoPlayDevice) -> Unit,
    onRemove: (AutoPlayDevice) -> Unit,
    onDismissMessage: () -> Unit,
) {
    val picker by pending.collectAsStateWithLifecycle()
    var showPaired by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) onPicked()
    }

    LaunchedEffect(picker) {
        picker?.let {
            runCatching { launcher.launch(IntentSenderRequest.Builder(it).build()) }
            onPickerLaunched()
        }
    }

    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text("Devices that start a book", style = MaterialTheme.typography.bodyLarge)
        Text(
            if (devices.isEmpty()) {
                "Nothing chosen yet, so nothing starts by itself"
            } else {
                "Only these. Any other device connecting is ignored"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        AutoPlay.group(devices).forEach { group ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(group.name, style = MaterialTheme.typography.bodyMedium)
                    if (group.isPair) {
                        Text(
                            "Both sides",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = { group.devices.forEach(onRemove) }) {
                    Icon(Icons.Default.Close, contentDescription = "Remove ${group.name}")
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        TextButton(onClick = { if (usesSystemPicker) onChoose() else showPaired = true }) {
            Text(if (devices.isEmpty()) "Choose a device" else "Add another device")
        }

        /*
         * Earbuds are the case this warns about and it is not a rare one. Each side is its own
         * device with its own address, and on most of them either side can be worn alone — so
         * a pair chosen once starts a book from one ear and does nothing from the other, which
         * looks exactly like a feature that works intermittently.
         */
        Text(
            if (usesSystemPicker) {
                "Android shows the list. Have the device switched on and connected first, or " +
                    "it will not be in it. Earbuds appear once per side, under the same name — " +
                    "add both if either ear should start a book"
            } else {
                "Earbuds appear once per side, under the same name. Add both if either ear " +
                    "should start a book"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Reserved rather than added. There is no top bar to draw over from inside a
        // settings row, and the message is about the control directly above it, so it
        // takes rule 2: always composed, the same height whether or not there is anything
        // to say, and never the reason the rows below this one move.
        ReservedMessage(
            message = message,
            // Tappable only while there is something to put away. Reserved space that
            // answers a tap is a target that usually does nothing.
            modifier = Modifier
                .padding(top = 4.dp)
                .then(
                    if (message != null) {
                        Modifier.clickable(onClick = onDismissMessage)
                    } else {
                        Modifier
                    },
                ),
        )
    }

    if (showPaired) {
        val paired = remember { pairedDevices() }
        val chosen = devices.map { it.key }.toSet()
        AlertDialog(
            onDismissRequest = { showPaired = false },
            title = { Text("Paired devices") },
            text = {
                if (paired.isEmpty()) {
                    Text("Nothing is paired, or Bluetooth is switched off")
                } else {
                    Column {
                        paired.forEach { device ->
                            TextButton(
                                onClick = {
                                    onAdd(device)
                                    showPaired = false
                                },
                                enabled = device.key !in chosen,
                            ) {
                                Text(device.name)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPaired = false }) { Text("Done") }
            },
        )
    }
}

/**
 * A setting that is only ever read, with its value where a control would otherwise be.
 */
@Composable
private fun InfoRow(
    title: String,
    value: String,
    onClickLabel: String? = null,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClickLabel = onClickLabel, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}

/**
 * The version of the app that is actually installed, as `1.4 (7)`.
 *
 * Read from the package manager rather than from `BuildConfig`. This module has a
 * `BuildConfig` of its own, but it is the library's and carries no version at all — and
 * even in the app module the constant is what was compiled rather than what is installed.
 * The package manager answers the question a bug report is really asking.
 *
 * The name already carries `-debug` on a debug build, through `versionNameSuffix`, so the
 * two installs identify themselves without anything extra here.
 */
@Composable
private fun installedVersion(): String {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val code = PackageInfoCompat.getLongVersionCode(info)
            "${info.versionName} ($code)"
        }.getOrDefault("unknown")
    }
}

/**
 * A row that opens somewhere else.
 *
 * The whole row is the target rather than a trailing chevron: a settings list is scanned
 * and tapped at arm's length, and a small hit area at the far edge is the one that gets
 * missed.
 */
@Composable
private fun LinkRow(title: String, subtitle: String?, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        subtitle?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Which kinds of thing this listener keeps.
 *
 * Framed as what to *show* rather than what to hide, because that is the way round people
 * think about it — and the last one cannot be switched off, since an app showing nothing
 * is not a preference anyone means.
 */
@Composable
private fun MediaTypePicker(hidden: Set<MediaType>, onToggle: (MediaType, Boolean) -> Unit) {
    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text("What to show", style = MaterialTheme.typography.bodyLarge)
        Text(
            "Switching one off removes it everywhere: the tabs, the shelves, search and " +
                "the car. Nothing is deleted, and switching it back on is instant.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MediaType.entries.forEach { type ->
                val shown = type !in hidden
                FilterChip(
                    selected = shown,
                    onClick = { onToggle(type, shown) },
                    label = { Text(mediaTypeLabel(type), maxLines = 1, softWrap = false) },
                )
            }
        }
    }
}

private fun mediaTypeLabel(type: MediaType): String = when (type) {
    MediaType.BOOK -> "Audiobooks"
    MediaType.PODCAST -> "Podcasts"
}

/**
 * "Keep none" rather than "0 MB", and gigabytes once there are whole ones.
 *
 * Zero is the choice most likely to be misread: a chip reading "0 MB" looks like a figure
 * that failed to load rather than a decision, and this is the one option that changes what
 * the setting does rather than how much of it there is.
 */
internal fun formatRetainedAudio(megabytes: Int): String = when {
    megabytes <= 0 -> "Keep none"
    megabytes % 1024 == 0 -> "${megabytes / 1024} GB"
    else -> "$megabytes MB"
}

/**
 * One way to write a number of seconds on a chip: "30 s", and whole minutes from a minute
 * up ("2 min"), so that "300s" next to "10 min" never asks the listener to do sums.
 */
internal fun formatSeconds(seconds: Int): String =
    if (seconds >= 60 && seconds % 60 == 0) "${seconds / 60} min" else "$seconds s"

/**
 * An amount in milliseconds on a chip: "0.25 s", "0.5 s", "1 s", "30 s", "2 min". Fractions
 * only under a second, because [SmartRewind.snapMs] keeps whole seconds above it. Whole
 * seconds take [formatSeconds], so whole minutes read as minutes there too.
 */
internal fun formatMillis(ms: Int): String =
    if (ms % 1_000 == 0) formatSeconds(ms / 1_000) else "${SmartRewind.formatSecondsText(ms)} s"

/** The longest rewind that the text field accepts: ten minutes, as the store allows. */
internal const val MAX_TYPED_REWIND_MS = 600_000

/**
 * What a typed amount becomes: the snapped and clamped milliseconds, or null when the text
 * is not a number. Out of range is not an error: it clamps, and the field then shows the
 * value that was kept.
 */
internal fun readTypedAmount(text: String, range: IntRange): Int? =
    SmartRewind.parseSecondsInput(text)?.let { SmartRewind.snapMs(it.coerceIn(range)) }

/** "15 min", "1 h", "2 h": a pause length, which runs to hours. */
internal fun formatPauseLength(seconds: Int): String =
    if (seconds >= 3_600 && seconds % 3_600 == 0) "${seconds / 3_600} h" else formatSeconds(seconds)

/** "After a week" rather than "After 7d" — a setting should read like a sentence. */
internal fun formatAutoDeleteDelay(days: Int): String = when (days) {
    0 -> "Never"
    1 -> "After a day"
    7 -> "After a week"
    14 -> "After two weeks"
    30 -> "After a month"
    else -> "After $days days"
}
