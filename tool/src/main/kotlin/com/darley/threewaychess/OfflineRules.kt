package com.darley.threewaychess

import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable internal data class OfflineMan(val player: Int, val type: String, val moved: Boolean = false)
@Serializable internal data class OfflinePosition(val board: List<OfflineMan?>, val turn: Int = 0,
    val over: Boolean = false, val winner: Int? = null, val last: TurnMove? = null, val schema: Int = 1)
@Serializable internal data class OfflineTopology(val orth: List<Int>, val diag: List<Int>, val knight: List<Int>,
    val orthRays: List<List<Int>>, val diagRays: List<List<Int>>, val pawnCapture: List<List<Int>>)

// Runs the same rules as the bundled iPhone engine, with its geometry tables generated from that engine.
// One model instance owns one local position. It makes no network calls.
internal class OfflineRules(private val topology: List<OfflineTopology>) {
    private data class Move(val from: Int, val to: Int, val promotion: String? = null, val capture: Boolean = false,
        val castle: String? = null, val rookFrom: Int = 0, val rookTo: Int = 0, val passage: List<Int> = emptyList()) {
        fun visible() = ChessMove(from, to, promotion)
    }
    init { require(topology.size == 96 && topology.all { it.pawnCapture.size == 3 }) }
    private fun cell(sector: Int, file: Int, rank: Int) = sector * 32 + file * 4 + rank
    private fun sector(id: Int) = id / 32
    private fun rank(id: Int) = id % 4
    private fun file(id: Int) = (id % 32) / 4
    private fun cellName(id: Int) = "${'A' + sector(id)}${'a' + file(id)}${rank(id) + 1}"
    fun initial(): OfflinePosition {
        val board = MutableList<OfflineMan?>(96) { null }
        for (s in 0..2) for ((f, kind) in "rnbqkbnr".withIndex()) {
            board[cell(s,f,0)] = OfflineMan(s,kind.toString()); board[cell(s,f,1)] = OfflineMan(s,"p")
        }; return OfflinePosition(board)
    }
    fun valid(p: OfflinePosition): Boolean = p.schema == 1 && p.board.size == 96 && p.turn in 0..2 &&
        (p.winner == null || p.over && p.winner in 0..2) && p.board.all { it == null || it.player in 0..2 && it.type in listOf("p","n","b","r","q","k") } &&
        (0..2).all { player -> p.board.count { it?.player == player && it.type == "k" } == 1 } &&
        (p.last == null || p.last.player in 0..2 && p.last.notation.length in 1..30)
    fun moves(p: OfflinePosition): List<ChessMove> = if (p.over) emptyList() else legal(p.board,p.turn).map { it.visible() }
    fun checked(p: OfflinePosition) = !p.over && check(p.board,p.turn)
    fun move(p: OfflinePosition, chosen: ChessMove): OfflinePosition? {
        if (p.over) return null
        val m = legal(p.board,p.turn).firstOrNull { it.visible() == chosen } ?: return null
        val kind = p.board[m.from]!!.type
        val notation = if (m.castle != null) if(m.castle == "K") "O-O" else "O-O-O"
            else (if (kind == "p") "" else kind.uppercase(Locale.ROOT)) + (if (m.capture) "x" else "") +
                cellName(m.to) + (m.promotion?.let { "=" + it.uppercase(Locale.ROOT) } ?: "")
        val board = apply(p.board,m); var next = (p.turn + 1) % 3
        val last = TurnMove(p.turn,notation)
        repeat(3) {
            if (legal(board,next).isNotEmpty()) return OfflinePosition(board,next,last=last)
            if (check(board,next)) return OfflinePosition(board,next,over=true,winner=p.turn,last=last)
            next = (next + 1) % 3
        }
        return OfflinePosition(board,next,over=true,last=last)
    }
    private fun pseudo(board: List<OfflineMan?>, id: Int, attacks: Boolean): List<Move> {
        val piece = board[id] ?: return emptyList()
        val t = topology[id]; val result = mutableListOf<Move>()
        fun land(to: Int): Boolean { val other=board[to]; return other == null || other.player != piece.player && (attacks || other.type != "k") }
        fun pawn(to: Int) {
            val capture = board[to] != null
            if (!attacks && sector(to) != piece.player && rank(to) == 0) listOf("q","r","b","n").forEach { result.add(Move(id,to,it,capture)) }
            else result.add(Move(id,to,capture=capture))
        }
        when (piece.type) {
            "p" -> {
                if (!attacks) {
                    val s=sector(id); val f=file(id); val r=rank(id)
                    val ahead = if(s == piece.player) { if(r < 3) cell(s,f,r+1) else t.orth.firstOrNull { sector(it) != s } }
                        else if(r > 0) cell(s,f,r-1) else null
                    if (ahead != null && board[ahead] == null) {
                        pawn(ahead)
                        if(!piece.moved && s == piece.player && r == 1 && board[cell(s,f,3)] == null) pawn(cell(s,f,3))
                    }
                }
                t.pawnCapture[piece.player].forEach { to ->
                    val victim=board[to]
                    if(attacks || (victim != null && victim.player != piece.player && victim.type != "k")) pawn(to)
                }
            }
            "n", "k" -> {
                (if(piece.type=="n") t.knight else t.orth+t.diag).forEach { to -> if(land(to)) result.add(Move(id,to,capture=board[to]!=null)) }
                if (piece.type == "k" && !attacks && !piece.moved && id == cell(piece.player,4,0)) {
                    fun castle(rookFile:Int, empty:List<Int>, kingTo:Int, crossed:Int, side:String) {
                        val s=piece.player; val from=cell(s,rookFile,0); val rook=board[from]
                        if(rook?.type != "r" || rook.player != s || rook.moved || empty.any { board[cell(s,it,0)] != null }) return
                        val to=cell(s,kingTo,0); val via=cell(s,crossed,0)
                        result.add(Move(id,to,castle=side,rookFrom=from,rookTo=via,passage=listOf(via,to)))
                    }
                    castle(7,listOf(5,6),6,5,"K"); castle(0,listOf(1,2,3),2,3,"Q")
                }
            }
            else -> {
                val rays = when(piece.type) { "r"->t.orthRays; "b"->t.diagRays; else->t.orthRays+t.diagRays }
                val seen=mutableSetOf<Int>()
                rays.forEach { ray -> for(to in ray) {
                    val o=board[to]
                    if(land(to) && seen.add(to)) result.add(Move(id,to,capture=o!=null))
                    if(o!=null) break
                } }
            }
        }
        return result
    }
    private fun apply(board: List<OfflineMan?>, m: Move): List<OfflineMan?> = board.toMutableList().also { b ->
        val p=b[m.from]!!; b[m.to]=p.copy(type=m.promotion?:p.type,moved=true); b[m.from]=null
        if(m.castle!=null){b[m.rookTo]=b[m.rookFrom]!!.copy(moved=true); b[m.rookFrom]=null}
    }
    private fun attacked(board: List<OfflineMan?>, id: Int, defender: Int): Boolean = board.indices.any { from ->
        val p=board[from]; p != null && p.player != defender && pseudo(board,from,true).any { it.to==id }
    }
    private fun check(board: List<OfflineMan?>, player: Int): Boolean {
        val id=board.indexOfFirst { it?.player==player && it.type=="k" }; return id>=0 && attacked(board,id,player)
    }
    private fun legal(board: List<OfflineMan?>, player: Int): List<Move> = buildList {
        for (id in board.indices) if(board[id]?.player == player) {
            for(m in pseudo(board,id,false)) if (if(m.castle!=null) !check(board,player) && m.passage.none { attacked(board,it,player) }
                else !check(apply(board,m),player)) add(m)
        }
    }
}
