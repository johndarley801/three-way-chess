package com.darley.threewaychess

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

@Serializable internal data class ReferenceVector(val label: String, val before: OfflinePosition,
    val legal: List<ChessMove>, val checked: Boolean, val move: ChessMove, val next: OfflinePosition, val last: TurnMove)

class OfflineRulesTest {
    private fun resource(name: String) = javaClass.classLoader!!.getResourceAsStream(name)!!.bufferedReader().use { it.readText() }
    private val rules = OfflineRules(Json.decodeFromString<List<OfflineTopology>>(resource("offline-topology-v1.json")))
    @Test fun compareWithBundledIPhoneEngine() {
        val vectors = Json.decodeFromString<List<ReferenceVector>>(resource("offline-reference-vectors.json"))
        assertTrue(vectors.size > 100)
        vectors.forEach { v ->
            assertTrue(v.label, rules.valid(v.before))
            assertEquals(v.label, v.legal.toSet(), rules.moves(v.before).toSet())
            assertEquals(v.label, v.checked, rules.checked(v.before))
            val actual = checkNotNull(rules.move(v.before,v.move))
            assertEquals(v.label,v.next.copy(last=v.last),actual)
            assertEquals(v.label,actual,Json.decodeFromString<OfflinePosition>(Json.encodeToString(actual)))
        }
        val mate=vectors.first {it.label=="first checkmate wins"}; val ending=checkNotNull(rules.move(mate.before,mate.move))
        assertTrue(ending.over); assertEquals(2,ending.winner); assertTrue(rules.moves(ending).isEmpty());assertNull(rules.move(ending,mate.move))
    }
    @Test fun refusesOutOfTurnAndInvalidSave() {
        val fresh=rules.initial();assertNull(rules.move(fresh,ChessMove(49,51)));assertTrue(rules.valid(fresh))
        assertFalse(rules.valid(fresh.copy(board=emptyList())));assertFalse(rules.valid(fresh.copy(turn=3)));assertFalse(rules.valid(fresh.copy(schema=2)))
        var position=fresh
        for(i in 0..2) position=checkNotNull(rules.move(position,ChessMove(17+i*32,19+i*32)))
        assertEquals(0,position.turn);assertEquals("Ce4",position.last?.notation);assertEquals(position,Json.decodeFromString<OfflinePosition>(Json.encodeToString(position)))
    }
}
