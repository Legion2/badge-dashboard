package io.github.legion2.badge_dashboard.data

import io.github.legion2.badge_dashboard.dashboard.BADGE_PROGRAM_DASHBOARD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val targetsConfigKey = "stream_targets"

/** Leaves a connection attempt time to succeed: on Android the next attempt cancels the one before. */
internal class ConnectAttempts(
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    private val last = mutableMapOf<String, TimeMark>()

    fun mayConnect(uuid: String): Boolean {
        if (last[uuid]?.let { it.elapsedNow() < 5.seconds } == true) return false
        last[uuid] = timeSource.markNow()
        return true
    }

    /** After a connection was lost the next attempt need not wait. */
    fun connected(uuid: String) {
        last -= uuid
    }
}

private const val pausedConfigKey = "stream_paused"
private const val sentConfigKey = "program_sent"

/** The badge shows a frame for this long before it goes back to its own program. */
private val FRAME_SHOWN = 2.seconds

class StreamManager : KoinComponent {
    private val ble: BLE by inject()
    private val dashboardManager: DashboardManager by inject()
    private val persistentConfig: PersistentConfig by inject()
    private val coroutineScope: CoroutineScope by inject()
    private val library: ProgramLibrary by inject()

    val targets =
        persistentConfig
            .getConfigAsFlow(targetsConfigKey)
            .map { it?.let { Json.decodeFromString<Set<String>>(it) }.orEmpty() }

    suspend fun setTargets(targets: Set<String>) {
        persistentConfig.setConfig(targetsConfigKey, Json.encodeToString(targets))
    }

    /**
     * True while no frames are sent, so that the badge keeps showing the program it was sent. It stays so
     * over a restart of the app: frames only go out again when the user asks for that.
     */
    val paused = MutableStateFlow(persistentConfig.getConfig(pausedConfigKey) == "true")

    /** The badges that frames go to and that are ready to be written to. */
    val connectedTargets: Flow<List<Peripheral>> =
        combine(targets, ble.peripherals) { targets, peripherals ->
            peripherals.filter { it.uuid in targets && it.isConnected && CHARACTERISTIC_UUID in it.characteristics }
        }

    private val lastFrame = MutableStateFlow(emptyMap<String, TimeMark>())

    /** The badges a frame really went out to within the last two seconds, looked at twice a second. */
    val streamingTo: Flow<Set<String>> =
        combine(lastFrame, intervalFlow(500.milliseconds)) { marks, _ -> marks.filterValues { it.elapsedNow() < FRAME_SHOWN }.keys }
            .distinctUntilChanged()

    private val askAgain = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * What each connected badge says about its program, asked every few seconds while someone looks at it.
     * This is the badge's own word, so it also sees a program sent from elsewhere.
     */
    val reports: Flow<Map<String, BadgeReport>> =
        connectedTargets
            // Also when the characteristics of a badge change: Android discovers its two services one after
            // the other, and the report can only be read once the Device Information one is there.
            .distinctUntilChangedBy { badges -> badges.map { badge -> badge.uuid to badge.characteristics.keys } }
            .transformLatest<List<Peripheral>, Map<String, BadgeReport>> { badges ->
                emit(emptyMap())
                while (badges.isNotEmpty()) {
                    emit(badges.associate { it.uuid to ble.readProgramReport(it) })
                    withTimeoutOrNull(3.seconds) { askAgain.first() }
                }
            }.shareIn(coroutineScope, SharingStarted.WhileSubscribed(1000), replay = 1)

    /** The program this app last sent to each badge, and the badge confirmed. */
    val sent: Flow<Map<String, SentProgram>> =
        persistentConfig.getConfigAsFlow(sentConfigKey).map { text ->
            try {
                text?.let { Json.decodeFromString<Map<String, SentProgram>>(it) }.orEmpty()
            } catch (_: SerializationException) {
                emptyMap()
            } catch (_: IllegalArgumentException) {
                emptyMap()
            }
        }

    /** The programs of the library with the checksums a badge reports for them. */
    val knownPrograms: Flow<List<KnownProgram>> get() = library.known

    /** What the first selected badge shows, worked out from the frames that go out and from the badge's own report. */
    val shows: Flow<BadgeShows> =
        combine(
            combine(targets, connectedTargets, streamingTo, ::Triple),
            combine(dashboardManager.activeDashboardName, library.selectedId, library.all, ::Triple),
            reports,
            sent,
            library.known,
        ) { (targets, connected, streaming), (dashboard, selected, programs), reports, sent, known ->
            val badge = connected.firstOrNull()?.uuid
            badgeShows(
                BadgeFacts(
                    chosen = targets.isNotEmpty(),
                    connected = badge != null,
                    framesGoing = badge != null && badge in streaming,
                    dashboard = dashboardManager.dashboardDisplayNames[dashboard] ?: dashboard,
                    dashboardProgram = programs.find { it.id == selected }?.name.takeIf { dashboard == BADGE_PROGRAM_DASHBOARD },
                    report = reports[badge] ?: BadgeReport.NotRead,
                    sent = sent[badge],
                    library = known,
                ),
            )
        }.distinctUntilChanged()

    /**
     * Sends [wasm] to the connected badges. Afterwards frames are held back until [paused] is cleared,
     * because the badge shows a frame it is sent instead of its program.
     *
     * @param program the program of the library [wasm] was compiled from, to name it later
     */
    suspend fun sendProgram(
        wasm: ByteArray,
        program: Program? = null,
        onProgress: (Float) -> Unit = {},
    ): UploadResult {
        val badges = connectedTargets.first()
        if (badges.isEmpty()) return UploadResult.Failed("No badge is connected. Select your badge on the Dashboard tab first.")
        // No frame may follow the program: the badge would show it instead. A failed upload changes nothing.
        val before = paused.value
        paused.value = true
        val results = badges.map { it.uuid to ble.sendProgram(wasm, it, onProgress) }
        val arrived = results.filter { it.second is UploadResult.Running }.map { it.first }
        if (arrived.isEmpty()) paused.value = before
        if (arrived.isNotEmpty() && program != null) {
            val label = SentProgram(program.id, program.name, crc32(wasm).asCrcText())
            persistentConfig.setConfig(sentConfigKey, Json.encodeToString(sent.first() + arrived.associateWith { label }))
        }
        askAgain.tryEmit(Unit)
        return results.map { it.second }.firstOrNull { it is UploadResult.Failed } ?: UploadResult.Running
    }

    /**
     * Streams the program [id] to the badge as frames: makes it the program of the Badge Program dashboard
     * as [source], selects that dashboard and lets frames go out again.
     */
    suspend fun streamProgram(
        id: String,
        source: String,
    ) {
        library.select(id, source)
        dashboardManager.setDashboardSelectionOverride(BADGE_PROGRAM_DASHBOARD)
        paused.value = false
    }

    private val connectAttempts = ConnectAttempts()

    init {
        paused
            .drop(1)
            .onEach { if (it) persistentConfig.setConfig(pausedConfigKey, "true") else persistentConfig.unsetConfig(pausedConfigKey) }
            .launchIn(coroutineScope)

        combine(targets, paused, ::Pair)
            .transformLatest<Pair<Set<String>, Boolean>, Unit> { (targets, paused) ->
                // While paused the badges are still kept connected, to send programs to them and to ask what they run
                val frames: Flow<FullScreenBitMap?> =
                    if (paused) intervalFlow(1.seconds).map { null } else dashboardManager.dashboard
                frames.collect { frame ->
                    for (target in targets) {
                        val peripheral = ble.peripherals.first().find { it.uuid == target }
                        if (peripheral != null) {
                            if (!peripheral.isConnected) {
                                if (connectAttempts.mayConnect(peripheral.uuid)) {
                                    println("Connecting to ${peripheral.uuid}")
                                    ble.blueFalcon.connect(peripheral.peripheral)
                                }
                            } else {
                                connectAttempts.connected(peripheral.uuid)
                                if (frame != null && CHARACTERISTIC_UUID in peripheral.characteristics) {
                                    ble.sendDataStream(frame.bitmap, peripheral)
                                    lastFrame.update { it + (peripheral.uuid to TimeSource.Monotonic.markNow()) }
                                }
                            }
                        }
                    }
                    delay(25.milliseconds)
                }
            }.backoff(1.seconds, 100.milliseconds) { cause, backoff ->
                println("Retrying stream after $backoff due to: ${cause.message}")
            }.launchIn(coroutineScope)
    }
}
