package io.github.legion2.badge_dashboard.ai

import io.github.legion2.badge_dashboard.data.InMemoryPersistentConfig
import io.github.legion2.badge_dashboard.data.MemorySecretStore
import io.github.legion2.badge_dashboard.data.PersistentConfig
import io.github.legion2.badge_dashboard.data.ProgramLibrary
import io.github.legion2.badge_dashboard.data.RunStore
import io.github.legion2.badge_dashboard.data.SecretStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

/** The conversations the assistant keeps about the programs of the library. */
class ProgramAssistantTest {
    private val config = InMemoryPersistentConfig()
    private var scope: CoroutineScope? = null

    @AfterTest
    fun tearDown() {
        scope?.cancel()
        stopKoin()
    }

    private fun assistant(): Pair<ProgramAssistant, ProgramLibrary> {
        stopKoin()
        scope?.cancel()
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = appScope
        startKoin {
            modules(
                module {
                    single<CoroutineScope> { appScope }
                    single<PersistentConfig> { config }
                    single<SecretStore> { MemorySecretStore() }
                    singleOf(::ProgramLibrary)
                    singleOf(::RunStore)
                },
            )
        }
        return ProgramAssistant() to ProgramLibrary()
    }

    @Test
    fun theConversationOfADeletedProgramIsLetGoOf() =
        runBlocking<Unit> {
            val (assistant, library) = assistant()
            val kept = library.create()
            val deleted = library.create()
            val keptConversation = assistant.session(kept.id)
            val deletedConversation = assistant.session(deleted.id)

            // Cleaning up while both programs exist changes nothing
            assistant.forgetMissingPrograms()
            assertSame(keptConversation, assistant.session(kept.id))
            assertSame(deletedConversation, assistant.session(deleted.id))

            library.delete(deleted.id)
            assistant.forgetMissingPrograms()
            // The program that is gone gets a new conversation when it comes back, with what the store kept
            assertNotSame(deletedConversation, assistant.session(deleted.id))
            assertEquals(keptConversation, assistant.session(kept.id))
        }
}
