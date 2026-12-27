package com.darley.threewaychess

import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

private val offlineCodec = Json { ignoreUnknownKeys = false }
private val offlineSeats = listOf(Seat("White","set-a"), Seat("Black","set-b"), Seat("Gray","set-c"))
private val offlinePromotionNames = mapOf("q" to "Queen", "r" to "Rook", "b" to "Bishop", "n" to "Knight")

internal class OfflinePlayScreen(activity: SealedLightActivity, private val audio: ChessViewModel) : SimpleLightScreen<ChessScreenResult>(activity) {
    override fun willHide() { audio.stopMusic() }
    override fun onAppPause() { audio.stopMusic() }
    override fun onScreenDestroy() { audio.stopMusic() }

    @Composable override fun Content() {
        val colors by LightThemeController.colors.collectAsState()
        val musicOn by audio.musicOn.collectAsState()
        val musicFailed by audio.musicFailed.collectAsState()
        val scope = rememberCoroutineScope()
        val rules = remember { OfflineRules(offlineCodec.decodeFromString<List<OfflineTopology>>(lightContext.readAsset("offline-topology-v1.json").decodeToString())) }
        val data = lightContext.dataStore
        val save = remember(data,rules) { OfflineSave(data,rules) }
        val cells = remember { offlineCodec.decodeFromString<List<BoardCell>>(lightContext.readAsset("board.json").decodeToString()) }
        val art = remember {
            offlineSeats.flatMapIndexed { player, seat -> "kqrbnp".map { kind ->
                val bytes = lightContext.readAsset("${seat.style}_${player}_${kind}.png")
                "$player$kind" to BitmapFactory.decodeByteArray(bytes,0,bytes.size).asImageBitmap()
            } }.toMap()
        }
        var position by remember { mutableStateOf<OfflinePosition?>(null) }
        var selected by remember { mutableStateOf<Int?>(null) }
        var choices by remember { mutableStateOf<List<ChessMove>>(emptyList()) }
        var confirmReset by remember { mutableStateOf(false) }
        var loading by remember { mutableStateOf(true) }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf("") }

        LaunchedEffect(save) {
            try {
                position = save.load() ?: rules.initial()
            } catch(c: CancellationException) { throw c }
            catch(_: Exception) { error = "Can't open the saved board. Start a new game to replace it." }
            finally { loading = false }
        }
        fun commit(move: ChessMove?) {
            if (busy || loading) return
            val current = position
            if (move!=null && current==null) return
            busy = true; error = ""
            scope.launch {
                try {
                    val next = withContext(Dispatchers.Default) {
                        if(move==null) rules.initial() else checkNotNull(rules.move(checkNotNull(current),move))
                    }
                    save.store(next)
                    position = next; selected = null; choices = emptyList(); confirmReset = false
                } catch(c: CancellationException) { throw c }
                catch(_: Exception) { error = "Couldn't save the board. The last saved position is unchanged." }
                finally { busy = false }
            }
        }
        val state = position
        val match = remember(state) { state?.let { p ->
            MatchState(offlineSeats, p.board.map { it?.let { Man(it.player,it.type) } }, p.turn, true, 3, p.over, p.winner,
                rules.checked(p), rules.moves(p), listOfNotNull(p.last))
        } }
        LightTheme(colors = colors) {
            Column(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    LightText("Three-Way Chess", variant=LightTextVariant.Heading)
                    if (loading) LightText("Opening board…", variant=LightTextVariant.Detail)
                    if (match != null) {
                        val turn = if (match.over) match.winner?.let { "${match.name(it)} wins by checkmate" } ?: "Draw"
                            else match.name(match.turn) + if(match.inCheck) " to move, in check" else " to move"
                        LightText(turn,variant=LightTextVariant.Copy)
                        ChessBoard(cells,match,selected,art,description="Three-player chess board",tap={ id ->
                            if(!busy && !confirmReset && !match.over) {
                                val options=match.legalMoves.filter { it.from==selected && it.to==id }
                                when {
                                    options.size==1 -> commit(options[0])
                                    options.isNotEmpty() -> choices=options
                                    else -> { selected=id.takeIf { match.legalMoves.any { m -> m.from==id } }; choices=emptyList() }
                                }
                            }
                        })
                        match.history.lastOrNull()?.let { LightText("Last move: ${match.name(it.player)} ${it.notation}",variant=LightTextVariant.Detail) }
                        if (choices.isNotEmpty()) {
                            LightText("Promote pawn",variant=LightTextVariant.Copy)
                            choices.forEach { move -> Action(offlinePromotionNames[move.promotion] ?: "Promote",!busy) { commit(move) } }
                            Action("Cancel promotion",!busy) { choices=emptyList(); selected=null }
                        }
                    }
                    if (error.isNotBlank()) LightText(error,variant=LightTextVariant.Detail)
                    if (busy) LightText("Saving board…",variant=LightTextVariant.Detail)
                    if (confirmReset) {
                        LightText("Replace this game?",variant=LightTextVariant.Detail)
                        Action("Start new game",!busy) { commit(null) }
                        Action("Keep this game",!busy) { confirmReset=false }
                    } else Action("New game",!busy && !loading) { confirmReset=true; selected=null; choices=emptyList() }
                    Action(if(musicOn) "Music: On" else "Music: Off",true,audio::toggleMusic)
                    if (musicFailed) LightText("Music could not play. Tap to try again.",variant=LightTextVariant.Detail)
                }
                LightBottomBar(items=listOf(
                    LightBarButton.Text("Back",enabled=!busy,onClick={ if(!busy) goBack() }),
                    LightBarButton.Text("Exit",enabled=!busy,onClick={ if(!busy) goBack(ChessScreenResult.Exit) })
                ))
            }
        }
    }
}
