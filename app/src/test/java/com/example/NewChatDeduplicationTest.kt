package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.Conversation
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.data.repository.WorkspaceRepository
import com.example.ui.screens.home.HomeViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.Executor

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NewChatDeduplicationTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun getOrCreateEmptyConversation_reusesExistingEmptyNewChatEvenWhenNewerChatHasMessages() = runTest(testDispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Executor { it.run() })
            .setTransactionExecutor(Executor { it.run() })
            .build()

        try {
            val wsRepo = WorkspaceRepository(db.workspaceDao())
            val convRepo = ConversationRepository.create(db)

            val ws1 = wsRepo.ensureDefaultWorkspace()
            val ws2 = wsRepo.createWorkspace("Work")

            // 1. Existing empty "New Chat" in ws1
            val existingEmpty = convRepo.createConversation(ws1.id, "New Chat", "profile-1")

            // 2. A newer populated chat becomes the latest conversation
            val populatedChat = convRepo.createConversation(ws1.id, "Kotlin Help", "profile-1")
            convRepo.addMessage(populatedChat.id, "user", "Explain sealed interfaces")

            // Cold-start / New Chat lookup in ws1 must return existingEmpty, NOT create a 2nd "New Chat"
            val resolved = convRepo.getOrCreateEmptyConversation(ws1.id, "profile-1", title = "New Chat")
            assertEquals(existingEmpty.id, resolved.id)
            assertEquals(2, convRepo.getConversations(ws1.id).first().size)

            // Another workspace with only a user-renamed empty chat creates its own "New Chat"
            convRepo.createConversation(ws2.id, "Custom Scratchpad", "profile-1")
            val ws2New = convRepo.getOrCreateEmptyConversation(ws2.id, "profile-1", title = "New Chat")
            assertEquals("New Chat", ws2New.title)
            assertEquals(2, convRepo.getConversations(ws2.id).first().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun homeViewModel_createNewChat_reusesEmptyChatUntilUserSendsMessage() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Executor { it.run() })
            .setTransactionExecutor(Executor { it.run() })
            .build()

        try {
            val wsRepo = WorkspaceRepository(db.workspaceDao())
            val convRepo = ConversationRepository.create(db)
            val endpointRepo = EndpointRepository(db.endpointProfileDao())
            val homeVm = HomeViewModel(
                workspaceRepository = wsRepo,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo
            )

            val ws = withTimeout(5_000) {
                while (homeVm.uiState.value.currentWorkspace == null) {
                    delay(10)
                }
                homeVm.uiState.value.currentWorkspace!!
            }

            suspend fun createChatAndAwait(): Conversation = withTimeout(5_000) {
                val deferred = CompletableDeferred<Conversation>()
                homeVm.createNewChat { deferred.complete(it) }
                deferred.await()
            }

            val firstConv = createChatAndAwait()
            assertEquals("New Chat", firstConv.title)
            assertEquals(1, convRepo.getConversations(ws.id).first().size)

            // Tapping "New Chat" again while an empty "New Chat" exists reuses the same row
            val secondConv = createChatAndAwait()
            assertEquals(firstConv.id, secondConv.id)
            assertEquals(1, convRepo.getConversations(ws.id).first().size)

            // Once a message is added, tapping "New Chat" creates a new row
            convRepo.addMessage(firstConv.id, "user", "First message")
            val thirdConv = createChatAndAwait()
            assertNotEquals(firstConv.id, thirdConv.id)
            assertEquals(2, convRepo.getConversations(ws.id).first().size)

            // Tapping "New Chat" again reuses the new empty row
            val fourthConv = createChatAndAwait()
            assertEquals(thirdConv.id, fourthConv.id)
            assertEquals(2, convRepo.getConversations(ws.id).first().size)
        } finally {
            db.close()
        }
    }
}
