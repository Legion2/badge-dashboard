package io.github.legion2.badge_dashboard.data

import io.github.legion2.badge_dashboard.wasm.ExamplePrograms
import io.github.legion2.badge_dashboard.wasm.NEW_PROGRAM_SOURCE
import io.github.legion2.badge_dashboard.wasm.compileWat
import io.github.legion2.badge_dashboard.wasm.encodeProgram
import io.github.legion2.badge_dashboard.wasm.hostileSources
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ProgramLibraryTest {
    private val config = InMemoryPersistentConfig()

    @AfterTest
    fun tearDown() = stopKoin()

    private fun TestScope.library(): ProgramLibrary {
        stopKoin()
        startKoin {
            modules(
                module {
                    single<CoroutineScope> { backgroundScope }
                    single<PersistentConfig> { config }
                },
            )
        }
        return ProgramLibrary().also { runCurrent() }
    }

    @Test
    fun startsWithTheExamplesAndTheFirstOneSelected() =
        runTest {
            val library = library()
            assertEquals(listOf("Ripple", "Life", "Rain"), library.all.first().map { it.name })
            assertTrue(library.all.first().all { it.builtIn })
            assertContentEquals(ExamplePrograms.ripple, library.selectedWasm.first())
        }

    @Test
    fun ownProgramsAreKeptAndCanBeCopiedRenamedAndChanged() =
        runTest {
            val library = library()
            val created = library.create()
            assertEquals("New program", created.name)
            assertEquals(NEW_PROGRAM_SOURCE, created.source)
            assertEquals("New program 2", library.create().name)

            val copy = library.duplicate(BUILT_IN_PROGRAMS[1])
            assertEquals("Life copy", copy.name)
            assertEquals(BUILT_IN_PROGRAMS[1].source, copy.source)
            assertNotEquals(BUILT_IN_PROGRAMS[1].id, copy.id)

            library.rename(copy.id, "My life")
            library.setSource(copy.id, NEW_PROGRAM_SOURCE)
            library.select(copy.id)

            // A new library on the same configuration is the app after a restart
            val again = library()
            assertEquals(listOf("New program", "New program 2", "My life"), again.own.first().map { it.name })
            assertContentEquals(compileWat(NEW_PROGRAM_SOURCE).wasm, again.selectedWasm.first())
        }

    @Test
    fun aDeletedProgramCanBePutBack() =
        runTest {
            val library = library()
            val first = library.create()
            val second = library.create()
            val third = library.create()
            library.select(second.id)
            library.delete(second.id)
            assertEquals(listOf(first.id, third.id), library.own.first().map { it.id })
            assertEquals(BUILT_IN_PROGRAMS.first().id, library.selectedId.first())
            library.restore(second, 1)
            library.restore(second, 1)
            assertEquals(listOf(first, second, third), library.own.first())
        }

    @Test
    fun aProgramThatDoesNotCompileLeavesTheDashboardOnTheFirstExample() =
        runTest {
            val library = library()
            val broken = library.create()
            library.setSource(broken.id, "(module (func")
            library.select(broken.id)
            assertContentEquals(ExamplePrograms.ripple, library.selectedWasm.first())
        }

    @Test
    fun theProgramOfAnEarlierVersionBecomesAProgramOfTheLibrary() =
        runTest {
            val wasm = compileWat(hostileSources.getValue("hostile_trap")).wasm
            config.setConfig("badge_program", encodeProgram(wasm))
            val library = library()
            val imported = library.own.first().single()
            assertEquals("Imported program", imported.name)
            assertContentEquals(wasm, compileWat(imported.source).wasm)
            assertEquals(imported.id, library.selectedId.first())
            assertNull(config.getConfig("badge_program"))
            // And only once
            assertEquals(1, library().own.first().size)
        }

    @Test
    fun anExampleSetInAnEarlierVersionStaysSelectedWithoutACopy() =
        runTest {
            config.setConfig("badge_program", encodeProgram(ExamplePrograms.rain))
            val library = library()
            assertEquals(emptyList(), library.own.first())
            assertEquals("example-rain", library.selectedId.first())
        }

    @Test
    fun aProgramOfAnEarlierVersionThatIsNoModuleIsKeptAsText() =
        runTest {
            config.setConfig("badge_program", "aGVsbG8=")
            val imported = library().own.first().single()
            assertTrue(";; aGVsbG8=" in imported.source)
            assertNull(config.getConfig("badge_program"))
        }
}
