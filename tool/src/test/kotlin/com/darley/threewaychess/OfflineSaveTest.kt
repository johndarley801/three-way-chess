package com.darley.threewaychess

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class OfflineSaveTest {
    @Test fun closeReopenAndReset() = runBlocking {
        val topology=javaClass.classLoader!!.getResourceAsStream("offline-topology-v1.json")!!.bufferedReader().use { it.readText() }
        val rules=OfflineRules(Json.decodeFromString<List<OfflineTopology>>(topology))
        val dir=Files.createTempDirectory("chess-local-save-reopen").toFile(); val file=File(dir,"game.preferences_pb")
        var beforeReset=rules.initial()
        try {
            repeat(4) { run ->
                val life=SupervisorJob()
                try {
                    val data=PreferenceDataStoreFactory.create(scope=CoroutineScope(Dispatchers.IO+life),produceFile={file})
                    val save=OfflineSave(data,rules)
                    when(run) {
                        0 -> {
                            assertNull(save.load())
                            for (i in 0..2) beforeReset=checkNotNull(rules.move(beforeReset,ChessMove(17+i*32,19+i*32)))
                            save.store(beforeReset)
                        }
                        1 -> {
                            assertEquals(beforeReset,save.load())
                            assertEquals("Ce4",save.load()!!.last!!.notation)
                            assertTrue(save.load()!!.board[83]!!.moved)
                        }
                        2 -> {
                            assertEquals(beforeReset,save.load()); save.store(rules.initial()); assertEquals(rules.initial(),save.load())
                        }
                        3 -> assertEquals(rules.initial(),save.load())
                    }
                } finally { life.cancelAndJoin() }
            }
        } finally { dir.deleteRecursively() }
        Unit
    }
}
