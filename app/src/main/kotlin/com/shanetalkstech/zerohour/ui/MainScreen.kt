package com.shanetalkstech.zerohour.ui

import com.shanetalkstech.zerohour.log.ErrorLog
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import com.shanetalkstech.zerohour.R
import com.shanetalkstech.zerohour.data.DatabaseHolder
import com.shanetalkstech.zerohour.data.DataChanges
import com.shanetalkstech.zerohour.data.PullSyncAction
import com.shanetalkstech.zerohour.data.SyncRunner
import com.shanetalkstech.zerohour.data.SyncState
import com.shanetalkstech.zerohour.data.explanation
import com.shanetalkstech.zerohour.data.nowText
import com.shanetalkstech.zerohour.data.pullSyncAction
import com.shanetalkstech.zerohour.reminders.ReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.zerohour_ffi.ColorSlot
import uniffi.zerohour_ffi.CompleteOutcome
import uniffi.zerohour_ffi.Database
import uniffi.zerohour_ffi.FfiException
import uniffi.zerohour_ffi.ItemForm
import uniffi.zerohour_ffi.ItemKind
import uniffi.zerohour_ffi.MainScreen
import uniffi.zerohour_ffi.StatsScreen
import uniffi.zerohour_ffi.SyncStatus
import uniffi.zerohour_ffi.UndoOutcome

/**
 * Below this many columns the screen uses the short texts and drops the
 * secondary columns. The same limit as the terminal app's narrow mode; a phone
 * held upright (about 40 to 45 columns) is always narrow.
 */
private const val NARROW_COLUMNS = 60

/**
 * How long `[ undo ]` stays in the bottom row after a Done or a delete, in
 * milliseconds. Afterwards the message stays, without it.
 */
private const val UNDO_MILLIS = 6_000L

/** From this many columns up, the date column is shown (as in the terminal app). */
private const val DATE_COLUMNS = 90

/**
 * The banner only shows when the screen is at least this many rows tall, so it
 * never squeezes the Tasks and Events boxes (the terminal app's rule; a phone
 * held upright has room, one turned sideways usually does not).
 */
private const val BANNER_MIN_ROWS = 30

/**
 * What the main screen is showing right now.
 *
 * A `sealed interface` is a closed set of cases: the compiler knows every
 * kind of `LoadState`, so a `when` over it needs no `else` branch.
 */
private sealed interface LoadState {
    /** The database is still being opened. */
    data object Loading : LoadState

    /**
     * The content, ready to draw: the main [screen] (header, lists, tab bar
     * icons), the [stats] for the Stats tab and the [sync] status for the
     * header's indicator. All are read together, so switching tabs never
     * waits for the database.
     */
    data class Loaded(val screen: MainScreen, val stats: StatsScreen, val sync: SyncStatus) : LoadState

    /** Reading failed; [message] says why. */
    data class Failed(val message: String) : LoadState

    /**
     * The database could not even be opened (for example a migration after
     * an update failed); [message] is the reason in core's words. Shown on its
     * own screen with only "try again": nothing there can delete or reset
     * data (see [OpenFailedScreen]).
     */
    data class OpenFailed(val message: String) : LoadState
}

/**
 * A message in the bottom row of the main screen ("Added "Call mum"") and the
 * colour slot it is drawn in: "ok" by default, danger for errors (as in the
 * terminal app), warn for a sync that could not reach the server, muted for
 * "Already syncing…".
 *
 * [undo] is set after a Done or a delete: the row then ends in a tappable
 * `[ undo ]` that takes the change back. It goes after [UNDO_MILLIS], when
 * another message replaces this one, when a sync starts, or when the app
 * goes to the background ([withoutUndo] keeps the message without it).
 */
private data class Status(val text: String, val slot: ColorSlot = ColorSlot.OK, val undo: UndoOffer? = null) {
    /** The same message, no longer offering undo. */
    fun withoutUndo(): Status = copy(undo = null)
}

/**
 * What `[ undo ]` would take back: the item's [id] and its [title] (for the
 * "Reopened" or "Restored" message). A `sealed interface` is a closed list
 * of types, so a `when` over it must handle each one, like an enum whose
 * cases carry their own values.
 */
private sealed interface UndoOffer {
    /** The item's ID. */
    val id: String

    /** The item's title as typed. */
    val title: String

    /** A task swiped done (and, if it repeats, given its next instance). */
    data class Complete(override val id: String, override val title: String) : UndoOffer

    /** An item deleted from the delete box. */
    data class Delete(override val id: String, override val title: String) : UndoOffer
}

/**
 * The add/edit form while it is open: the Rust-side [form] object, whether it
 * was opened to add (start at "Task or Event?") or to edit, and the edited
 * item's [editingId] (null when adding), for the edit screen's daily-reminder
 * line.
 */
private data class OpenForm(val form: ItemForm, val adding: Boolean, val editingId: String? = null)

/** A line swiped left, waiting for "delete" or "keep": its [id] and [title]. */
private data class PendingDelete(val id: String, val title: String)

/** Which full page is showing: the main screen with its tabs, settings, sync, reminders, About, licenses or the error log. */
private enum class Page {
    /** The main screen (header, the chosen tab, the tab bar). */
    MAIN,

    /** The settings page, opened with the gear in the header. */
    SETTINGS,

    /** The sync page, opened from "Sync ›" on the settings page. */
    SYNC,

    /** The reminders page, opened from "Reminders ›" on the settings page. */
    REMINDERS,

    /** The About page, opened from "About ›" on the settings page. */
    ABOUT,

    /** The open source licenses page, opened from the About page. */
    LICENSES,

    /** The error log page, opened from the About page. */
    LOGS,
}

/**
 * The app's one route: the main screen (a row with the app name and the date,
 * the banner and tagline, the box of the chosen tab and the tab bar), or, in
 * its place, the add/edit form or the settings page while one is open.
 *
 * It works out how many character columns and rows fit on the screen, asks the
 * Rust side for the content (on a background thread), and draws it. The
 * content is fetched again at the start of every minute, so "in 3h" and the
 * countdowns stay current while the app is open, and straight after anything
 * changes.
 *
 * Touch: the tab bar switches between Tasks, Events and Stats; the sync
 * indicator in the header (when sync is on) runs "Sync now", asking once
 * first if this phone has never synced but already has items; "+ add"
 * above the tab bar opens a new form; one tap on a line opens it for editing, and
 * one on its "more" icon shows its whole location and note; swiping
 * a line right completes it; swiping it left asks whether to delete it. The
 * back gesture on the Events or Stats tab goes back to Tasks, and only on
 * Tasks leaves the app.
 */
@Composable
fun MainRoute() {
    val context = LocalContext.current
    // Strings that are looked up in a callback (after a save, swipe or sync)
    // come from `LocalResources` rather than `context.getString`: Compose
    // re-reads it when the phone's configuration (such as its language)
    // changes, so the texts never come from out-of-date resources.
    val resources = LocalResources.current
    // Before the database is read there is no saved theme yet; use core's
    // default for the loading screen.
    val fallbackTheme = remember { defaultTheme() }
    val cell = rememberCellMetrics(BaseTextStyle)
    // `mutableStateOf` holds a value Compose watches: assigning a new one
    // redraws whatever read it. `by` lets us read and write it like a plain
    // variable; `remember` keeps it across redraws.
    var state by remember { mutableStateOf<LoadState>(LoadState.Loading) }
    // Bumped after every change to the data, which makes the loading loop
    // below start over and read the new content at once.
    var reloads by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<Status?>(null) }
    var openForm by remember { mutableStateOf<OpenForm?>(null) }
    var pendingDelete by remember { mutableStateOf<PendingDelete?>(null) }
    // The ID of the item whose details box is open. `rememberSaveable` keeps
    // it open if Android recreates the screen (a foldable being unfolded).
    var detailsId by rememberSaveable { mutableStateOf<String?>(null) }
    // The item count to show in the first-sync question while it is open.
    var askFirstSync by remember { mutableStateOf<Int?>(null) }
    // Where "Sync now" stands. `collectAsState` redraws whatever reads it
    // each time the app-wide runner reports something new.
    val syncState by SyncRunner.state.collectAsState()
    val syncResults = syncResultLines(syncState)
    val alreadySyncing = stringResource(R.string.sync_already_running)
    // The bottom-row messages for a pull that can't sync (see `onPull` below).
    val syncOffPull = stringResource(R.string.pull_sync_off)
    val demoNoSync = stringResource(R.string.sync_demo_note)
    // True while the list's pull line should stay as "syncing…": set when a
    // pull starts a sync or finds one running, cleared as soon as no sync
    // runs. A tap on the header or the launch sync never sets it, so those
    // don't move the list.
    var pullHeld by remember { mutableStateOf(false) }
    // The tab on show. `rememberSaveable` also keeps it if Android recreates
    // the screen (for example after the system language changes), not only
    // across redraws.
    var tab by rememberSaveable { mutableStateOf(Tab.TASKS) }
    // The page on show; also kept if Android recreates the screen.
    var page by rememberSaveable { mutableStateOf(Page.MAIN) }
    // Runs the Rust calls that change things; they end when the screen goes.
    val scope = rememberCoroutineScope()

    // Runs [action] against the database on a background thread, then shows
    // the status it returns (if any) and reloads the screen. A failure
    // shows Rust's explanation instead, in the danger colour.
    fun runChange(action: (Database) -> Status?) {
        scope.launch {
            status = try {
                withContext(Dispatchers.IO) { action(DatabaseHolder.get(context)) }
            } catch (e: FfiException) {
                ErrorLog.record("main screen action", e)
                Status(e.explanation(), ColorSlot.DANGER)
            }
            reloads++
            // A completed or deleted task must lose its reminder alarms (and
            // a repeating one's next instance gets its own).
            ReminderScheduler.replanSoon(context)
        }
    }

    // A line was swiped right: complete it, and say so the way the terminal
    // app does, offering undo (or say that events can't be completed).
    fun complete(id: String) = runChange { db ->
        when (val outcome = db.completeTask(id, nowText())) {
            CompleteOutcome.NotATask -> Status(resources.getString(R.string.status_event_not_done))
            is CompleteOutcome.Done -> {
                val text = outcome.nextDue?.let {
                    resources.getString(R.string.status_done_next, outcome.title, it)
                } ?: resources.getString(R.string.status_done, outcome.title)
                Status(text, undo = UndoOffer.Complete(id, outcome.title))
            }
        }
    }

    // `[ undo ]` was tapped: ask core to take the change back. Only
    // "Undone" changed anything; core refuses once the change has synced
    // (the next sync would bring it straight back), and says so muted.
    // `runChange` reloads the screen and re-plans the reminders, so a
    // reopened task gets its alarms back.
    fun undo(offer: UndoOffer) = runChange { db ->
        val outcome = when (offer) {
            is UndoOffer.Complete -> db.undoComplete(offer.id, nowText())
            is UndoOffer.Delete -> db.undoDelete(offer.id, nowText())
        }
        when (outcome) {
            UndoOutcome.UNDONE -> {
                val done = if (offer is UndoOffer.Complete) R.string.status_reopened else R.string.status_restored
                Status(resources.getString(done, offer.title))
            }
            UndoOutcome.ALREADY_SYNCED -> Status(resources.getString(R.string.undo_already_synced), ColorSlot.MUTED)
            // NotFound cannot happen from here (the offer is for an item
            // this screen just changed); it reads like "changed since".
            UndoOutcome.CHANGED_SINCE, UndoOutcome.NOT_FOUND ->
                Status(resources.getString(R.string.undo_changed_since), ColorSlot.MUTED)
        }
    }

    // The 6-second limit on `[ undo ]`. `LaunchedEffect(offer)` starts the
    // block each time a new offer appears, and cancels a running one when
    // the offer changes or goes, so only the newest offer's timer counts.
    // When it runs out, the message stays, without `[ undo ]`.
    val offer = status?.undo
    LaunchedEffect(offer) {
        if (offer == null) return@LaunchedEffect
        delay(UNDO_MILLIS)
        status = status?.withoutUndo()
    }

    // The app going to the background ends the offer too: whoever comes
    // back later should not find a stale `[ undo ]`. An observer on the
    // activity's lifecycle hears "stopped" (no longer visible). A
    // `DisposableEffect` adds it when the screen appears and removes it
    // in `onDispose` when the screen goes, so it never outlives the screen.
    // The activity is a `LifecycleOwner`; `as?` is a cast that gives null
    // instead of failing, so a missing activity simply skips this.
    val lifecycle = (LocalActivity.current as? LifecycleOwner)?.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) status = status?.withoutUndo()
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    // Opens a form made by [make] (a new one, or one filled in from an item).
    fun openFormWith(adding: Boolean, editingId: String? = null, make: (Database) -> ItemForm) {
        status = null
        scope.launch {
            try {
                val form = withContext(Dispatchers.IO) { make(DatabaseHolder.get(context)) }
                openForm = OpenForm(form, adding, editingId)
            } catch (e: FfiException) {
                ErrorLog.record("open form", e)
                status = Status(e.explanation(), ColorSlot.DANGER)
                reloads++
            }
        }
    }

    // Starts "Sync now", unless one is running: then it only says so (a
    // second sync is never queued).
    fun startSync() {
        status = if (SyncRunner.start(context)) null else Status(alreadySyncing, ColorSlot.MUTED)
    }

    // When a sync finishes: show its most important message in the bottom
    // row, and read everything again so pulled changes appear at once. It
    // runs each time the runner reports a new result.
    LaunchedEffect(syncState) {
        val state = syncState
        // Any state but "running" ends the pull's "syncing…" line.
        if (state != SyncState.Running) pullHeld = false
        // A sync starting (from any tap, a pull, or the launch sync) ends
        // the undo offer: what it pushes can no longer be taken back.
        if (state == SyncState.Running) status = status?.withoutUndo()
        // `when` with a type check (`is`) gives a value for each case: the
        // sync's `atLaunch` flag, or null while nothing has finished.
        val atLaunch = when (state) {
            is SyncState.Done -> state.atLaunch
            is SyncState.Offline -> state.atLaunch
            is SyncState.Failed -> state.atLaunch
            SyncState.Idle, SyncState.Running -> null
        }
        if (atLaunch != null) {
            // The automatic sync at app start keeps the bottom row quiet: a
            // failure shows only in the header indicator, and a success only
            // speaks up for something to act on (items that need a newer
            // zerohour, a clock that is off), never for the routine "Synced:
            // N in, M out." (the one line in the ok colour).
            val line = if (atLaunch) {
                syncResults.firstOrNull()?.takeIf { state is SyncState.Done && it.slot != ColorSlot.OK }
            } else {
                syncResults.firstOrNull()
            }
            line?.let { status = Status(it.text, it.slot) }
            reloads++
        }
    }

    // Changes made outside this screen (a reminder's "Done" button while the
    // app is open) read everything again too. The first value is skipped:
    // the screen loads on its own when it opens.
    val outsideChanges by DataChanges.version.collectAsState()
    var seenChanges by remember { mutableIntStateOf(outsideChanges) }
    LaunchedEffect(outsideChanges) {
        if (outsideChanges != seenChanges) {
            seenChanges = outsideChanges
            reloads++
        }
    }

    // Back on the Events or Stats tab returns to Tasks. While the form or the
    // delete box is open, their own back handling applies instead.
    BackHandler(
        enabled = tab != Tab.TASKS && page == Page.MAIN && openForm == null &&
            pendingDelete == null && detailsId == null && askFirstSync == null,
    ) {
        tab = Tab.TASKS
    }

    // The theme colours: the saved theme once loaded, the default before.
    val palette = (state as? LoadState.Loaded)?.screen?.settings?.theme?.colors
        ?: fallbackTheme.colors
    val look = TuiLook(palette, BaseTextStyle, cell)

    // Paint the whole screen, including behind the status and navigation
    // bars, with the theme background...
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(look.color(ColorSlot.BACKGROUND)),
    ) {
        // ...but keep the content out from under the bars and the camera
        // cut-out (`safeDrawing`). `BoxWithConstraints` tells its content how
        // much room it has (`maxWidth`, `maxHeight`).
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            // Dividing one `Dp` by another gives a plain number; `toInt()`
            // drops the part of a cell that does not fit.
            val columns = (maxWidth / cell.width).toInt()
            val rows = (maxHeight / cell.height).toInt()
            val narrow = columns < NARROW_COLUMNS

            // Runs when this screen appears, and again if `narrow` changes
            // (the phone is turned) or something was changed (`reloads`). It
            // is cancelled when the screen goes away, which also ends the loop.
            LaunchedEffect(narrow, reloads) {
                while (true) {
                    state = load(context, narrow)
                    delay(millisUntilNextMinute())
                }
            }

            // `val s = state` takes one snapshot, so the branches below all see
            // the same value (and Kotlin can tell which case it is).
            val form = openForm
            when (val s = state) {
                LoadState.Loading -> MessageScreen(look, stringResource(R.string.loading), ColorSlot.MUTED)
                is LoadState.Failed -> MessageScreen(look, s.message, ColorSlot.DANGER)
                is LoadState.OpenFailed -> OpenFailedScreen(look, s.message, onRetry = { reloads++ })
                is LoadState.Loaded -> if (form != null) {
                    // The form takes the whole screen until it closes. Its
                    // Rust object is freed by the garbage collector once
                    // nothing refers to it.
                    FormScreen(
                        look = look,
                        form = form.form,
                        chooseKindFirst = form.adding,
                        editingId = form.editingId,
                        taskIcon = s.screen.taskIcon,
                        eventIcon = s.screen.eventIcon,
                        // "+ add" on the Events tab suggests an event.
                        preselectedKind = if (tab == Tab.EVENTS) ItemKind.EVENT else ItemKind.TASK,
                        onClose = { message ->
                            openForm = null
                            status = message?.let { Status(it) }
                            reloads++
                            // A message means it was saved: an added or edited
                            // task may need new or moved reminders.
                            if (message != null) ReminderScheduler.replanSoon(context)
                        },
                    )
                } else if (page == Page.SETTINGS) {
                    SettingsPage(
                        look = look,
                        settingsIcon = s.screen.settingsIcon,
                        // Read everything again, so a new theme, icon set,
                        // time format or database shows at once.
                        // Re-plan too: the 12/24-hour setting changes the
                        // reminders' texts.
                        onChanged = {
                            reloads++
                            ReminderScheduler.replanSoon(context)
                        },
                        // The other database: read everything again, and drop
                        // the bottom row's message (such as "Synced: 0 in, 23
                        // out."), which was about the database just left. Its
                        // reminders replace the old ones (none on the demo).
                        onDataSwitched = {
                            status = null
                            reloads++
                            ReminderScheduler.replanSoon(context)
                        },
                        onOpenSync = { page = Page.SYNC },
                        onOpenReminders = { page = Page.REMINDERS },
                        onOpenAbout = { page = Page.ABOUT },
                        onClose = { page = Page.MAIN },
                    )
                } else if (page == Page.ABOUT) {
                    // Closing goes back to the settings page it came from.
                    AboutPage(
                        look = look,
                        onOpenLicenses = { page = Page.LICENSES },
                        onOpenLogs = { page = Page.LOGS },
                        onClose = { page = Page.SETTINGS },
                    )
                } else if (page == Page.LOGS) {
                    // Closing goes back to the About page it came from.
                    LogsPage(look = look, onClose = { page = Page.ABOUT })
                } else if (page == Page.LICENSES) {
                    // Closing goes back to the About page it came from.
                    LicensesPage(look = look, onClose = { page = Page.ABOUT })
                } else if (page == Page.REMINDERS) {
                    // Closing goes back to the settings page it came from.
                    // The page saves and re-plans each change itself.
                    ReminderPage(
                        look = look,
                        columns = columns,
                        onClose = { page = Page.SETTINGS },
                    )
                } else if (page == Page.SYNC) {
                    // Closing goes back to the settings page it came from,
                    // and reads everything again, so the header's sync
                    // indicator follows the details just saved.
                    SyncPage(
                        look = look,
                        onClose = {
                            page = Page.SETTINGS
                            reloads++
                        },
                    )
                } else {
                    MainScreenContent(
                        look = look,
                        screen = s.screen,
                        stats = s.stats,
                        columns = columns,
                        rows = rows,
                        narrow = narrow,
                        status = status,
                        onUndo = { offered ->
                            // The offer is used up by the tap.
                            status = null
                            undo(offered)
                        },
                        tab = tab,
                        onSelectTab = { tab = it },
                        onOpenSettings = {
                            status = null
                            page = Page.SETTINGS
                        },
                        syncLine = syncIndicator(s.sync, syncState),
                        onSync = {
                            // Ask once before the first sync of a phone that
                            // already has items; otherwise sync straight away.
                            if (s.sync.firstSyncWarning && syncState != SyncState.Running) {
                                askFirstSync = s.sync.localItems.toInt()
                            } else {
                                startSync()
                            }
                        },
                        onAdd = { openFormWith(adding = true) { it.newForm() } },
                        onDetails = { detailsId = it },
                        onEdit = { id -> openFormWith(adding = false, editingId = id) { it.editForm(id) } },
                        onComplete = ::complete,
                        onDelete = { id, title ->
                            status = null
                            pendingDelete = PendingDelete(id, title)
                        },
                        pull = ListPull(
                            syncIcon = s.sync.icons.sync,
                            syncing = pullHeld && syncState == SyncState.Running,
                            // A pull let go past the threshold: core's sync
                            // settings decide what it does (`pullSyncAction`,
                            // checked by PullSyncTest). The header tap's paths
                            // are reused, so both behave the same.
                            onRelease = {
                                val action = pullSyncAction(
                                    syncOn = s.sync.enabled,
                                    demo = s.sync.demo,
                                    firstSyncWarning = s.sync.firstSyncWarning,
                                    running = syncState == SyncState.Running,
                                )
                                when (action) {
                                    PullSyncAction.START -> {
                                        pullHeld = true
                                        startSync()
                                    }
                                    PullSyncAction.SHOW_RUNNING -> pullHeld = true
                                    PullSyncAction.ASK_FIRST -> askFirstSync = s.sync.localItems.toInt()
                                    PullSyncAction.OFF -> status = Status(syncOffPull, ColorSlot.MUTED)
                                    PullSyncAction.DEMO -> status = Status(demoNoSync, ColorSlot.MUTED)
                                }
                            },
                        ),
                    )
                    val openId = detailsId
                    if (openId != null) {
                        val details = s.screen.detailsOf(openId)
                        if (details == null) {
                            // The item left the lists (a sync, or a reminder's
                            // "Done"): forget it, so the box doesn't come back
                            // by itself if the item does. State is changed in
                            // an effect, never in the middle of drawing.
                            LaunchedEffect(openId) { detailsId = null }
                        } else {
                            // Back means "close".
                            BackHandler { detailsId = null }
                            // The same tap-swallowing layer as the delete box.
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clickable(interactionSource = null, indication = null, onClick = {}),
                                contentAlignment = Alignment.Center,
                            ) {
                                DetailsBox(
                                    look = look,
                                    columns = columns,
                                    details = details,
                                    locationIcon = s.screen.locationIcon,
                                    noteIcon = s.screen.noteIcon,
                                    onEdit = {
                                        detailsId = null
                                        openFormWith(adding = false, editingId = openId) { it.editForm(openId) }
                                    },
                                    onClose = { detailsId = null },
                                )
                            }
                        }
                    }
                    val pending = pendingDelete
                    if (pending != null) {
                        // Back means "keep", like the terminal app's n / Esc.
                        BackHandler { pendingDelete = null }
                        // A layer over the screen that swallows taps, so only
                        // the box reacts while it is open.
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable(interactionSource = null, indication = null, onClick = {}),
                            contentAlignment = Alignment.Center,
                        ) {
                            ConfirmDeleteBox(
                                look = look,
                                columns = columns,
                                title = pending.title,
                                onDelete = {
                                    pendingDelete = null
                                    runChange { db ->
                                        db.deleteItem(pending.id, nowText())
                                        Status(
                                            resources.getString(R.string.status_deleted, pending.title),
                                            undo = UndoOffer.Delete(pending.id, pending.title),
                                        )
                                    }
                                },
                                onKeep = { pendingDelete = null },
                            )
                        }
                    }
                    val items = askFirstSync
                    if (items != null) {
                        // Back means "cancel".
                        BackHandler { askFirstSync = null }
                        // The same tap-swallowing layer as the delete box.
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable(interactionSource = null, indication = null, onClick = {}),
                            contentAlignment = Alignment.Center,
                        ) {
                            FirstSyncBox(
                                look = look,
                                columns = columns,
                                items = items,
                                onContinue = {
                                    askFirstSync = null
                                    startSync()
                                },
                                onCancel = { askFirstSync = null },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Reads the main screen, the stats and the sync status from the database,
 * all as of the same moment, on `Dispatchers.IO` (the pool of
 * background threads meant for disk and network work), so the UI never
 * freezes. `suspend` means the caller waits without blocking its thread.
 */
private suspend fun load(context: Context, narrow: Boolean): LoadState =
    withContext(Dispatchers.IO) {
        // Opening first, on its own, so a database that can't be opened (a
        // failed migration) gets its own screen. `DatabaseHolder` keeps no
        // half-open database, so "try again" really opens it again.
        val db = try {
            DatabaseHolder.get(context)
        } catch (e: FfiException) {
            ErrorLog.record("open database", e)
            return@withContext LoadState.OpenFailed(e.explanation())
        }
        try {
            val now = nowText()
            LoadState.Loaded(db.mainScreen(now, narrow), db.statsScreen(now), db.syncStatus(now))
        } catch (e: FfiException) {
            ErrorLog.record("load main screen", e)
            LoadState.Failed(e.explanation())
        }
    }

/** Milliseconds from now until the clock next reaches a whole minute. */
private fun millisUntilNextMinute(): Long {
    val minute = 60_000L
    return minute - System.currentTimeMillis() % minute
}

/**
 * The loaded main screen, laid out like the terminal app's main screen, but
 * with one box at a time and a tab bar to switch:
 *
 * ```
 *   zerohour · demo        Thu Oct 22 2026
 *       ▀▀█ █▀▀ █▀█ █▀█ █ █ ...
 *         5 days to Lake trip
 * ╭ ☐ Tasks (8) ─────────────────────────╮
 * │ ☐ ▲ Send project update      3h      │
 * │ ...                                  │
 * ╰──────────────────────────────────────╯
 *   Added "Call mum"                + add
 * ╭────────────┬────────────┬────────────╮
 * │  ☐ Tasks   │  ◷ Events  │  ▤ Stats   │
 * ╰────────────┴────────────┴────────────╯
 * ```
 *
 * Unlike the terminal app there is no frame around the whole screen: on a
 * phone every column counts, so the boxes run to the edges. The header and
 * the bottom row keep their text where the frame's edges had it.
 *
 * The Tasks and Events tabs each show their box, filling all the height
 * there is (so the terminal app's "split" and "fit" layouts, which share the
 * height between the two boxes, do not apply here), with the banner above.
 * The Stats tab has no banner and no "+ add" row, as the terminal app's stats
 * screen has neither.
 *
 * [stats] is what the Stats tab shows. [columns] and [rows] are how many
 * character cells fit on the screen. [status] is the message for the bottom row, if any; without one, the row
 * shows the gesture hint ("→ done  ← delete  tap edit"). When the status
 * offers undo, the row ends in `[ undo ]`, and tapping it runs [onUndo]
 * with the offer. [tab] is the tab on
 * show, and [onSelectTab] runs when another one is tapped. [onOpenSettings]
 * runs when the gear in the header is tapped. [syncLine] is the header's
 * sync indicator (null: none), and [onSync] runs when it is tapped. [onAdd] runs when
 * "+ add" is tapped, [onEdit] when a line is tapped (with the item's ID),
 * [onDetails] when a line's "more" icon is tapped (with the ID too),
 * [onComplete] when one is swiped right, [onDelete] when one is swiped left
 * (with its ID and title). [pull] is passed to the Tasks and Events boxes for
 * pulling the list down to sync.
 */
@Composable
private fun MainScreenContent(
    look: TuiLook,
    screen: MainScreen,
    stats: StatsScreen,
    columns: Int,
    rows: Int,
    narrow: Boolean,
    status: Status?,
    onUndo: (UndoOffer) -> Unit,
    tab: Tab,
    onSelectTab: (Tab) -> Unit,
    onOpenSettings: () -> Unit,
    syncLine: SyncLine?,
    onSync: () -> Unit,
    onAdd: () -> Unit,
    onDetails: (String) -> Unit,
    onEdit: (String) -> Unit,
    onComplete: (String) -> Unit,
    onDelete: (id: String, title: String) -> Unit,
    pull: ListPull,
) {
    val settings = screen.settings
    // The banner needs: a list tab, the setting on, room for its letters with
    // a column to spare on each side, and a tall enough screen.
    val bannerShown = tab != Tab.STATS &&
        settings.showBanner &&
        columns >= bannerColumns(screen.banner) + 2 &&
        rows >= BANNER_MIN_ROWS

    Column(modifier = Modifier.fillMaxSize()) {
        HeaderRow(
            look = look,
            title = headerTitle(look, screen.demo),
            today = screen.today,
            settingsIcon = screen.settingsIcon,
            onOpenSettings = onOpenSettings,
            syncLine = syncLine,
            onSync = onSync,
            // Drawn on top of what is below it, so the gear's enlarged tap
            // area wins where it reaches down over the banner or a box.
            modifier = Modifier.zIndex(1f),
        )
        if (bannerShown) {
            BannerView(look, screen.banner)
        }

        // Both lists draw the details under the titles the same way.
        val detailLook = DetailLook(
            locationIcon = screen.locationIcon,
            noteIcon = screen.noteIcon,
            moreIcon = screen.detailsIcon,
            showNotes = settings.showNoteLine,
        )
        // The chosen tab's content takes all the height the rows around it
        // leave (`weight(1f)`: the whole share of the free space).
        val fill = Modifier
            .weight(1f)
            .fillMaxWidth()
        when (tab) {
            Tab.TASKS -> TasksBox(
                look = look,
                tasks = screen.tasks,
                taskIcon = screen.taskIcon,
                narrow = narrow,
                showDates = columns >= DATE_COLUMNS,
                detailLook = detailLook,
                onDetails = onDetails,
                onEdit = onEdit,
                onComplete = onComplete,
                onDelete = onDelete,
                pull = pull,
                modifier = fill,
            )
            Tab.EVENTS -> EventsBox(
                look = look,
                events = screen.events,
                eventIcon = screen.eventIcon,
                narrow = narrow,
                showDates = columns >= DATE_COLUMNS,
                detailLook = detailLook,
                onDetails = onDetails,
                onEdit = onEdit,
                onComplete = onComplete,
                onDelete = onDelete,
                pull = pull,
                modifier = fill,
            )
            Tab.STATS -> StatsTab(
                look = look,
                stats = stats,
                columns = columns,
                narrow = narrow,
                modifier = fill,
            )
        }
        if (tab != Tab.STATS) {
            FooterRow(
                look = look,
                // A status message when there is one, the gesture hint otherwise.
                message = status?.let {
                    AnnotatedString(
                        it.text,
                        SpanStyle(color = look.color(it.slot)),
                    )
                } ?: gestureHint(look),
                // `[ undo ]` while the status offers it. `let` runs the block
                // only when there is an offer, giving the tap's callback.
                onUndo = status?.undo?.let { offered -> { onUndo(offered) } },
                onAdd = onAdd,
                // Drawn on top of its neighbours, so its enlarged "+ add" tap
                // area wins where it reaches over the box's bottom line above
                // and the tab bar's top line below.
                modifier = Modifier.zIndex(1f),
            )
        }
        TabBar(
            look = look,
            columns = columns,
            selected = tab,
            taskIcon = screen.taskIcon,
            eventIcon = screen.eventIcon,
            statsIcon = screen.statsIcon,
            onSelect = onSelectTab,
        )
    }
}

/**
 * The top row of the main screen: [title] on the left, then the sync
 * indicator ([syncLine], when sync is on), [today]'s date, muted, and the
 * gear ([settingsIcon], accent) on the right, one column in from each edge
 * (where the terminal app's frame sets its title into its top border).
 * Tapping the indicator runs [onSync] ("Sync now"), tapping the gear
 * [onOpenSettings]; both tap areas are at least 48dp each way without moving
 * the text. [modifier] is for the caller's drawing order.
 */
@Composable
private fun HeaderRow(
    look: TuiLook,
    title: AnnotatedString,
    today: String,
    settingsIcon: String,
    onOpenSettings: () -> Unit,
    syncLine: SyncLine?,
    onSync: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val gearDescription = stringResource(R.string.open_settings)
    val syncDescription = stringResource(R.string.sync_now_description)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = look.cell.columns(1)),
    ) {
        // `weight(1f)` gives the title whatever the date leaves, so on a very
        // narrow screen the title is cut, never the date.
        BasicText(
            text = title,
            style = look.text,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
            modifier = Modifier.weight(1f),
        )
        if (syncLine != null) {
            LargeTapArea(
                onClick = onSync,
                modifier = Modifier.semantics { contentDescription = syncDescription },
            ) {
                BasicText(
                    text = " ${syncLine.text}",
                    style = look.text.copy(color = look.color(syncLine.slot)),
                    maxLines = 1,
                )
            }
        }
        BasicText(
            text = " $today ",
            style = look.text.copy(color = look.color(ColorSlot.MUTED)),
            maxLines = 1,
        )
        // `semantics` gives the gear a name for screen readers, which would
        // otherwise read out the icon's private-use character.
        LargeTapArea(
            onClick = onOpenSettings,
            modifier = Modifier.semantics { contentDescription = gearDescription },
        ) {
            BasicText(
                text = "$settingsIcon ",
                style = look.text.copy(color = look.color(ColorSlot.ACCENT), fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
        }
    }
}

/**
 * "→ done  ← delete  tap edit": what the gestures on a line do, styled like
 * the terminal app's key-hint footer (each key in the accent colour and bold,
 * its word muted, two spaces between pairs).
 */
@Composable
private fun gestureHint(look: TuiLook): AnnotatedString {
    // Read the texts here: `stringResource` only works in a composable, and
    // the string builder below is not one.
    val pairs = listOf(
        stringResource(R.string.hint_done_key) to stringResource(R.string.hint_done),
        stringResource(R.string.hint_delete_key) to stringResource(R.string.hint_delete),
        stringResource(R.string.hint_edit_key) to stringResource(R.string.hint_edit),
    )
    return buildAnnotatedString {
        // `forEachIndexed` also gives each pair's position, so the gap goes
        // only between pairs, not after the last one.
        pairs.forEachIndexed { index, (key, word) ->
            if (index > 0) append("  ")
            withStyle(SpanStyle(color = look.color(ColorSlot.ACCENT), fontWeight = FontWeight.Bold)) {
                append(key)
            }
            withStyle(SpanStyle(color = look.color(ColorSlot.MUTED))) { append(" $word") }
        }
    }
}

/**
 * The bottom row of the main screen: [message] on the left (it ends in "…"
 * if it is too long), and the tappable "+ add" on the right, which runs
 * [onAdd]. Both sit one column in from the edges, where the terminal app's
 * frame shows them in its bottom border. When [onUndo] is set, a tappable
 * `[ undo ]` sits between them; it is never cut, so a long title shortens
 * the message instead. [modifier] is for the caller's drawing order.
 */
@Composable
private fun FooterRow(
    look: TuiLook,
    message: AnnotatedString,
    onUndo: (() -> Unit)?,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = look.cell.columns(1)),
    ) {
        // The message gets the width "+ add" leaves, less one blank column
        // between them. The leading space matches the header's title.
        BasicText(
            text = AnnotatedString(" ") + message,
            style = look.text,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = look.cell.columns(1)),
        )
        // `[ undo ]`, in the accent colour like "+ add", with the same
        // enlarged tap area, and one blank column before "+ add".
        if (onUndo != null) {
            LargeTapArea(onClick = onUndo) {
                BasicText(
                    text = stringResource(R.string.undo_button),
                    style = look.text.copy(color = look.color(ColorSlot.ACCENT), fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(look.cell.columns(1)))
        }
        // One text row is too short for a finger: the tap area is made at
        // least 48dp each way, the text stays where it is.
        LargeTapArea(onClick = onAdd) {
            BasicText(
                text = stringResource(R.string.add_button),
                style = look.text.copy(color = look.color(ColorSlot.ACCENT), fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
        }
    }
}

/**
 * The header's title, " zerohour · demo ": the app name in the accent colour,
 * bold, and " · demo" muted when the demo database is showing.
 */
@Composable
private fun headerTitle(look: TuiLook, demo: Boolean): AnnotatedString {
    // `stringResource` can only be called from a composable, so the texts are
    // read here, before the (non-composable) string builder runs.
    val name = stringResource(R.string.app_name)
    val demoSuffix = stringResource(R.string.demo_suffix)
    return buildAnnotatedString {
        append(" ")
        withStyle(SpanStyle(color = look.color(ColorSlot.ACCENT), fontWeight = FontWeight.Bold)) {
            append(name)
        }
        if (demo) {
            withStyle(SpanStyle(color = look.color(ColorSlot.MUTED))) { append(demoSuffix) }
        }
        append(" ")
    }
}

/**
 * A full-screen frame with one message in it: "Loading…" while the database
 * opens, or the explanation in the danger colour if it could not be read.
 */
@Composable
private fun MessageScreen(look: TuiLook, message: String, slot: ColorSlot) {
    MessageBox(look, message, slot)
}

/**
 * The screen shown when the database can't be opened: core's reason, what it
 * means for the data, and one button, "try again". On purpose there is no
 * button that deletes, resets or replaces anything: a migration runs each step
 * in a transaction, so a failed one leaves the file as it was, and the safe
 * thing is to keep it until the cause is known (an update, or help from the
 * issue tracker).
 */
@Composable
private fun OpenFailedScreen(look: TuiLook, message: String, onRetry: () -> Unit) {
    MessageBox(look, stringResource(R.string.open_failed_text, message), ColorSlot.DANGER) {
        Spacer(Modifier.height(look.cell.rows(1)))
        TapText(look, stringResource(R.string.open_failed_retry), look.color(ColorSlot.ACCENT), onClick = onRetry)
    }
}

/**
 * A full-screen box with [message] in the [slot] colour (an error title for
 * the danger colour), and anything [below] it, such as a button.
 */
@Composable
private fun MessageBox(look: TuiLook, message: String, slot: ColorSlot, below: @Composable () -> Unit = {}) {
    val isError = slot == ColorSlot.DANGER
    TuiBox(
        look = look,
        borderColor = look.color(if (isError) ColorSlot.DANGER else ColorSlot.BORDER),
        modifier = Modifier.fillMaxSize(),
        title = if (isError) {
            AnnotatedString(
                stringResource(R.string.error_title),
                SpanStyle(color = look.color(ColorSlot.DANGER), fontWeight = FontWeight.Bold),
            )
        } else {
            null
        },
    ) {
        Column {
            BasicText(text = message, style = look.text.copy(color = look.color(slot)))
            below()
        }
    }
}
