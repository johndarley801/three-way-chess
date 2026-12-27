package com.darley.threewaychess

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.InitialScreen
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.audio.DefaultLightAudio
import com.thelightphone.sdk.audio.LightAudio
import com.thelightphone.sdk.audio.LightAudioItem
import com.thelightphone.sdk.audio.LightAudioPlayer
import com.thelightphone.sdk.audio.LightAudioSource
import com.thelightphone.sdk.audio.LightMediaMetadata
import com.thelightphone.sdk.audio.LightRepeatMode
import com.thelightphone.sdk.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

@Serializable data class Seat(val kingdom: String?, val style: String?)
@Serializable data class Man(val player: Int, val type: String)
@Serializable data class ChessMove(val from: Int, val to: Int, val promotion: String? = null)
@Serializable data class TurnMove(val player: Int, val notation: String)
@Serializable data class BoardCell(val id: Int, val name: String, val dark: Boolean, val center: List<Float>, val poly: List<List<Float>>)
@Serializable data class MatchState(val seats: List<Seat>, val board: List<Man?>, val turn: Int, val started: Boolean,
    val joined: Int, val over: Boolean, val winner: Int?, val inCheck: Boolean, val legalMoves: List<ChessMove> = emptyList(),
    val history: List<TurnMove> = emptyList(), val version: Long = 0) {
    fun name(index: Int): String = seats.getOrNull(index)?.kingdom ?: "Waiting for player"
}

class ChessViewModel(private val audio: LightAudio) : LightViewModel<Unit>() {
    val musicOn = MutableStateFlow(false)
    val musicFailed = MutableStateFlow(false)
    private var music: LightAudioPlayer? = null
    private var musicCheck: Job? = null

    fun toggleMusic() {
        musicFailed.value = false
        if (music != null) { stopMusic(); return }
        try {
            // Attached only: don't use detached, background or network playback.
            val player = audio.newPlayer()
            music = player
            player.repeatMode = LightRepeatMode.One
            player.setMediaQueue(listOf(LightAudioItem(source = LightAudioSource.AssetSource("CastleMusic.wav"), metadata = LightMediaMetadata(title = "Castle Music"))))
            player.play()
            musicOn.value = true
            musicCheck = viewModelScope.launch {
                delay(1800)
                if (!player.isPlaying.value && !player.playWhenReady.value) {
                    stopMusic(); musicFailed.value = true
                    return@launch
                }
                player.error.first { it != null }
                stopMusic(); musicFailed.value = true
            }
        } catch (e: CancellationException) {
            stopMusic(); throw e
        } catch (ignored: Exception) {
            stopMusic(); musicFailed.value = true
        }
    }

    fun stopMusic() {
        musicCheck?.cancel(); musicCheck = null
        music?.release(); music = null
        musicOn.value = false
    }

    override fun onScreenHide(screen: SimpleLightScreen<Unit>) { stopMusic() }
    override fun onAppPause() { stopMusic() }
}

@InitialScreen
class ChessScreen(private val hostActivity: SealedLightActivity) : LightScreen<Unit,ChessViewModel>(hostActivity) {
    override val viewModelClass: Class<ChessViewModel> get() = ChessViewModel::class.java
    override fun createViewModel() = ChessViewModel(DefaultLightAudio(hostActivity))
    @Composable override fun Content() {
        val colors by LightThemeController.colors.collectAsState()
        LightTheme(colors = colors) {
            Column(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                Column(Modifier.fillMaxWidth().weight(1f).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LightText("Three-Way Chess", variant = LightTextVariant.Heading)
                    LightText("Chess for three on one phone. Pass it around. First checkmate wins.", variant = LightTextVariant.Detail)
                    Action("Play", true) {
                        navigateTo({ activity -> OfflinePlayScreen(activity, viewModel) }) { result ->
                            if (result == ChessScreenResult.Exit) goBack()
                        }
                    }
                }
                LightBottomBar(items = listOf(LightBarButton.Text("Exit", onClick = { goBack() })))
            }
        }
    }
}

internal enum class ChessScreenResult { Exit }

@Composable internal fun Action(text: String, enabled: Boolean, action: () -> Unit) {
    LightText(text,variant=LightTextVariant.Copy,modifier=Modifier.fillMaxWidth()
        .then(if(enabled) Modifier.lightClickable(onClick=action) else Modifier).padding(vertical=12.dp))
}

@Composable internal fun ChessBoard(cells: List<BoardCell>, game: MatchState, selected: Int?, art: Map<String,ImageBitmap>, description: String? = null, tap: (Int)->Unit) {
    val currentTap by rememberUpdatedState(tap)
    val targets = game.legalMoves.filter { it.from == selected }.map { it.to }.toSet()
    Canvas(Modifier.fillMaxWidth().aspectRatio(572f / 510f).background(Color(0xff080808))
        .then(if(description == null) Modifier else Modifier.semantics { contentDescription=description })
        .pointerInput(cells) { detectTapGestures { touch ->
            val p = Offset(touch.x * 572 / size.width, touch.y * 510 / size.height)
            cells.firstOrNull { inside(it.poly,p) }?.let { currentTap(it.id) }
        } }) {
        val sx=size.width/572f; val sy=size.height/510f
        cells.forEach { c ->
            val path=Path().apply { c.poly.forEachIndexed { i,p -> if(i==0) moveTo(p[0]*sx,p[1]*sy) else lineTo(p[0]*sx,p[1]*sy) }; close() }
            val fill=if(c.dark) Color(0xff595959) else Color(0xffd8d8d8)
            drawPath(path,fill); drawPath(path,Color.Black,style=Stroke(sx))
            if(c.id==selected) { drawPath(path,Color.Black,style=Stroke(6*sx)); drawPath(path,Color.White,style=Stroke(3*sx)) }
        }
        val perimeter = Path().apply {
            moveTo(14f*sx,255f*sy)
            lineTo(150f*sx,19.441f*sy)
            lineTo(422f*sx,19.441f*sy)
            lineTo(558f*sx,255f*sy)
            lineTo(422f*sx,490.559f*sy)
            lineTo(150f*sx,490.559f*sy)
            close()
        }
        drawPath(perimeter,Color(0xffd0d0d0),style=Stroke(1.7f*sx,join=StrokeJoin.Round))
        cells.forEach { c ->
            val p=game.board.getOrNull(c.id)
            val bitmap=p?.let { art["${it.player}${it.type}"] }
            val center=Offset(c.center[0]*sx,c.center[1]*sy)
            if(bitmap!=null) {
                // The two enlarged artwork assets include ten units of padding on each side.
                val paddedRoyal = game.seats.getOrNull(p?.player ?: -1)?.style == "set-a" && (p?.type == "k" || p?.type == "q")
                val left = if(paddedRoyal) 25.8f else 21.5f
                val top = if(paddedRoyal) 24.94f else 20.64f
                val artSize = if(paddedRoyal) 51.6f else 43f
                drawImage(bitmap,dstOffset=IntOffset((center.x-left*sx).roundToInt(),(center.y-top*sy).roundToInt()),
                    dstSize=IntSize((artSize*sx).roundToInt().coerceAtLeast(1),(artSize*sy).roundToInt().coerceAtLeast(1)))
            }
            if(c.id in targets) {
                val r=(if(p==null) 7f else 21f)*sx
                drawCircle(Color.Black,r,center,style=Stroke(6*sx))
                drawCircle(Color.White,r,center,style=Stroke(2.8f*sx))
            }
        }
    }
}
private fun inside(poly: List<List<Float>>, p:Offset):Boolean {
    var hit=false
    var prev=poly.last()
    for(q in poly) {
        if ((q[1]>p.y)!=(prev[1]>p.y) && p.x < (prev[0]-q[0])*(p.y-q[1])/(prev[1]-q[1])+q[0]) hit=!hit
        prev=q
    }
    return hit
}
