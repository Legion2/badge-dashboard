package io.github.legion2.badge_dashboard.data

import io.github.legion2.badge_dashboard.wasm.APP_EXAMPLES
import io.github.legion2.badge_dashboard.wasm.EXAMPLE_PROGRAMS
import io.github.legion2.badge_dashboard.wasm.ExamplePrograms
import io.github.legion2.badge_dashboard.wasm.NEW_PROGRAM_SOURCE
import io.github.legion2.badge_dashboard.wasm.WatError
import io.github.legion2.badge_dashboard.wasm.compileWat
import io.github.legion2.badge_dashboard.wasm.decodeProgram
import io.github.legion2.badge_dashboard.wasm.wasmToWat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * A badge program as its text.
 *
 * @property builtIn true for the examples that come with the app, which can be copied but not changed
 */
@Serializable
data class Program(
    val id: String,
    val name: String,
    val source: String,
    val description: String = "",
    val builtIn: Boolean = false,
)

/** A program of the library as the badge knows it: by the checksum of its compiled module. */
data class KnownProgram(
    val id: String,
    val name: String,
    val crc: UInt,
)

private const val programsConfigKey = "programs"
private const val selectedProgramConfigKey = "program_selected"

/** The text of the selected program as it was when the user put it on the dashboard. */
private const val shownSourceConfigKey = "program_shown_source"

// Later versions may keep more with a program than this one knows
private val json = Json { ignoreUnknownKeys = true }

/** Where the one program of earlier versions was kept, compiled and as Base64. */
private const val legacyProgramConfigKey = "badge_program"

val BUILT_IN_PROGRAMS: List<Program> =
    (EXAMPLE_PROGRAMS + APP_EXAMPLES).map { Program(it.id, it.name, it.source, it.description, builtIn = true) }

/** The programs of the user, next to the examples, and which of them the Badge Program dashboard plays. */
@OptIn(ExperimentalUuidApi::class)
class ProgramLibrary : KoinComponent {
    private val config: PersistentConfig by inject()
    private val coroutineScope: CoroutineScope by inject()
    private val mutex = Mutex()

    /** The user's own programs, oldest first. */
    val own: Flow<List<Program>> = config.getConfigAsFlow(programsConfigKey).map(::decode).distinctUntilChanged()

    val all: Flow<List<Program>> = own.map { BUILT_IN_PROGRAMS + it }

    val selectedId: Flow<String> =
        config.getConfigAsFlow(selectedProgramConfigKey).map { it ?: BUILT_IN_PROGRAMS.first().id }.distinctUntilChanged()

    /**
     * The text the Badge Program dashboard plays: the selected program as it was when the user put it there.
     * What is typed or generated afterwards stays in the editor until the user puts it there again, so that
     * a draft never reaches a badge through the stream on its own.
     */
    val shownSource: Flow<String?> =
        combine(config.getConfigAsFlow(shownSourceConfigKey), all, selectedId) { shown, programs, id ->
            // Selections of earlier versions have no copy yet, and examples never change
            shown ?: programs.find { it.id == id }?.source
        }.distinctUntilChanged()

    /** The selected program compiled, or the first example while it does not compile. */
    val selectedWasm: Flow<ByteArray> =
        shownSource
            .map { source ->
                try {
                    source?.let { compileWat(it).wasm } ?: ExamplePrograms.ripple
                } catch (_: WatError) {
                    ExamplePrograms.ripple
                }
            }.flowOn(Dispatchers.Default)

    /** The programs that compile, with the checksums the badge reports for them. */
    val known: Flow<List<KnownProgram>> =
        all
            .map { programs ->
                programs.mapNotNull {
                    try {
                        KnownProgram(it.id, it.name, crc32(compileWat(it.source).wasm))
                    } catch (_: WatError) {
                        null
                    }
                }
            }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    init {
        coroutineScope.launch {
            migrate()
            // A program selected by an earlier version followed its text; from now on it is the text of this moment
            val selected = config.getConfig(selectedProgramConfigKey)
            if (selected != null && config.getConfig(shownSourceConfigKey) == null) {
                find(selected)?.let { config.setConfig(shownSourceConfigKey, it.source) }
            }
        }
    }

    private fun decode(text: String?): List<Program> =
        try {
            text?.let { json.decodeFromString<List<Program>>(it) }.orEmpty()
        } catch (_: SerializationException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }

    private suspend fun change(transform: (List<Program>) -> List<Program>) {
        mutex.withLock {
            config.setConfig(programsConfigKey, Json.encodeToString(transform(decode(config.getConfig(programsConfigKey)))))
        }
    }

    fun find(id: String): Program? = (BUILT_IN_PROGRAMS + decode(config.getConfig(programsConfigKey))).find { it.id == id }

    private fun unusedName(
        wanted: String,
        taken: List<String>,
    ): String = generateSequence(1) { it + 1 }.map { if (it == 1) wanted else "$wanted $it" }.first { it !in taken }

    private suspend fun add(
        name: String,
        source: String,
    ): Program {
        lateinit var created: Program
        change { programs ->
            created = Program(Uuid.random().toString(), unusedName(name, (BUILT_IN_PROGRAMS + programs).map { it.name }), source)
            programs + created
        }
        return created
    }

    suspend fun create(): Program = add("New program", NEW_PROGRAM_SOURCE)

    /** A copy of [program] that can be changed. */
    suspend fun duplicate(program: Program): Program = add("${program.name} copy", program.source)

    suspend fun rename(
        id: String,
        name: String,
    ) = change { programs -> programs.map { if (it.id == id) it.copy(name = name) else it } }

    suspend fun setSource(
        id: String,
        source: String,
    ) = change { programs -> programs.map { if (it.id == id) it.copy(source = source) else it } }

    suspend fun delete(id: String) {
        change { programs -> programs.filterNot { it.id == id } }
        if (config.getConfig(selectedProgramConfigKey) == id) {
            config.unsetConfig(selectedProgramConfigKey)
            config.unsetConfig(shownSourceConfigKey)
        }
    }

    /** Puts a deleted program back where it was. */
    suspend fun restore(
        program: Program,
        index: Int,
    ) = change { programs -> if (programs.any { it.id == program.id }) programs else programs.toMutableList().apply { add(index.coerceIn(0, size), program) } }

    /**
     * Makes the program [id] the one the Badge Program dashboard plays, as [source] or as it is stored now.
     * Later changes to the program do not reach the dashboard until this is called again.
     */
    suspend fun select(
        id: String,
        source: String? = null,
    ) {
        val text = source ?: find(id)?.source ?: return
        config.setConfig(shownSourceConfigKey, text)
        config.setConfig(selectedProgramConfigKey, id)
    }

    /** Turns the program an earlier version kept as Base64 into a program of the library, once. */
    internal suspend fun migrate() {
        val legacy = config.getConfig(legacyProgramConfigKey) ?: return
        val wasm = decodeProgram(legacy)
        val example = wasm?.let { bytes -> BUILT_IN_PROGRAMS.find { compileWat(it.source).wasm.contentEquals(bytes) } }
        when {
            legacy.isBlank() -> Unit
            example != null -> select(example.id)
            else -> {
                val source =
                    try {
                        wasmToWat(requireNotNull(wasm))
                    } catch (_: IllegalArgumentException) {
                        // Kept as it was, so that nothing is lost
                        ";; This program was set as Base64 in an earlier version of the app\n" +
                            ";; and cannot be shown as text, because the badge would not accept it:\n" +
                            legacy.trim().chunked(72).joinToString("\n") { ";; $it" } + "\n"
                    }
                select(add("Imported program", source).id)
            }
        }
        config.unsetConfig(legacyProgramConfigKey)
    }
}
