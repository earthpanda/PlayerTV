package com.ai.playtv.ui.test.smb

import android.media.MediaPlayer
import android.net.LocalServerSocket
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.ai.playback.AndroidPlayer
import com.ai.playback.CommandResult
import com.ai.playback.PlaybackOptions
import com.ai.playback.PlaybackPhase
import com.ai.playback.SeekMode
import com.ai.playback.SmbCredentials
import com.ai.playback.SmbMediaSource
import com.ai.playback.SmbSession
import com.ai.playback.VideoEffect
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.io.PrintWriter

/** One-shot device test endpoint reached through an ADB forward. */
class SmbAutomationActivity : ComponentActivity(), SurfaceHolder.Callback {
    private val surfaceReady = CompletableDeferred<SurfaceHolder>()
    @Volatile private var server: LocalServerSocket? = null
    private var stage = "startup"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val socketName = intent.getStringExtra("scenarioSocket")
        if (socketName == null || !socketName.matches(Regex("playtv-smb-[a-f0-9]{32}"))) {
            finish()
            return
        }
        val view = SurfaceView(this).apply { keepScreenOn = true }
        setContentView(view)
        view.holder.addCallback(this)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                LocalServerSocket(socketName).use { listener ->
                    server = listener
                    listener.accept().use { socket ->
                        check(socket.peerCredentials.uid == Process.SHELL_UID)
                        socket.soTimeout = 15_000
                        val output = PrintWriter(socket.getOutputStream().bufferedWriter(Charsets.UTF_8), true)
                        output.println(socketName)
                        val input = DataInputStream(socket.inputStream)
                        val length = input.readInt()
                        require(length in 1..16_384)
                        val request = ByteArray(length).also(input::readFully).decodeToString()
                        try {
                            val config = JSONObject(request)
                            withContext(Dispatchers.Main) { runScenario(config, output) }
                        } catch (error: Exception) {
                            output.println(JSONObject().put("result", "error").put("stage", stage).put("type", error.javaClass.simpleName))
                        }
                    }
                }
            } catch (_: Exception) { Log.e("SmbScenario", "endpoint stopped") }
            finally { server = null; withContext(Dispatchers.Main) { finish() } }
        }
    }

    private suspend fun runScenario(config: JSONObject, output: PrintWriter) {
        if (config.has("businessScenario")) {
            SmbCredentialScenario(applicationContext) { stage = it }.run(config)
            withContext(Dispatchers.IO) {
                output.println(JSONObject().put("result", "complete").put("scenario", config.getString("businessScenario")))
            }
            return
        }
        val host = config.optString("host")
        val share = config.optString("share")
        val folder = config.optString("folder")
        val file = config.optString("file")
        val networkUrl = config.optString("networkUrl")
        val localSample = config.optBoolean("localSample")
        val localFile = config.optString("localFile", "smb-scenario-sample.mp4")
        require(localFile.matches(Regex("[a-zA-Z0-9._-]+")) && localFile !in listOf(".", ".."))
        val subtitleTrack = config.optInt("subtitleTrack", -1)
        val expectText = config.optBoolean("expectText")
        val expectDisconnect = config.optBoolean("expectDisconnect")
        val playToEnd = config.optBoolean("playToEnd")
        val usesSmb = networkUrl.isEmpty() && !localSample
        val auth = SmbCredentials(config.optString("user"), config.optString("password"))
        val rounds = config.optInt("rounds", 3).coerceIn(1, 50)
        val playSeconds = config.optInt("playSeconds", 3).coerceIn(1, 60)
        stage = "surface"
        val holder = withTimeout(10_000) { surfaceReady.await() }
        if (config.optBoolean("platformLocalSample")) {
            check(localSample)
            playPlatformSample(File(cacheDir, localFile), holder, output)
            return
        }
        repeat(rounds) { index ->
            val started = System.nanoTime()
            var result: JSONObject? = null
            val session = if (usesSmb) SmbSession.create(this, host, share, auth) else null
            try {
                stage = "connect"
                val dialect = session?.connect()
                if (session != null) {
                    stage = "browse"
                    check(session.list().any { it.directory && it.name == folder }) { "folder missing" }
                    check(session.list(folder).any { !it.directory && it.name == file }) { "file missing" }
                    check(session.list().any { it.directory && it.name == folder }) { "return failed" }
                }
                val player = AndroidPlayer.create(this)
                try {
                    player.setSurface(holder.surface)
                    val options = PlaybackOptions(playWhenReady = true,
                        startPositionMs = config.optLong("startPositionMs", 0).coerceAtLeast(0))
                    val command = when {
                        localSample -> ParcelFileDescriptor.open(File(cacheDir, localFile),
                            ParcelFileDescriptor.MODE_READ_ONLY).use { player.load(it, options) }
                        usesSmb -> player.loadSmb(SmbMediaSource(host, share, "$folder/$file", auth), options)
                        else -> player.loadNetwork(networkUrl, options)
                    }
                    check(command is CommandResult.Accepted)
                    val generation = player.state.value.generation
                    stage = "play"
                    val first = withTimeout(30_000) { player.state.first {
                        it.generation == generation && (it.phase == PlaybackPhase.PLAYING || it.phase == PlaybackPhase.FAILED)
                    } }
                    check(first.phase == PlaybackPhase.PLAYING) { "play failed" }
                    if (config.optBoolean("verifyGrayscaleToggle")) {
                        stage = "enable-grayscale"
                        check(player.setVideoEffect(VideoEffect.GRAYSCALE) is CommandResult.Accepted)
                        val gray = withTimeout(10_000) {
                            player.state.first {
                                it.generation == generation && it.videoEffect == VideoEffect.GRAYSCALE &&
                                    it.processedVideoFrames >= 10L
                            }
                        }
                        stage = "disable-grayscale"
                        check(player.setVideoEffect(VideoEffect.NONE) is CommandResult.Accepted)
                        val color = withTimeout(10_000) {
                            player.state.first { it.generation == generation && it.videoEffect == VideoEffect.NONE }
                        }
                        stage = "play-after-grayscale"
                        val continued = withTimeout(10_000) {
                            player.state.first { it.generation == generation && it.positionMs >= color.positionMs + 1_000L }
                        }
                        val later = withTimeout(10_000) {
                            player.state.first { it.generation == generation && it.positionMs >= continued.positionMs + 1_000L }
                        }
                        check(later.processedVideoFrames == continued.processedVideoFrames)
                        withContext(Dispatchers.IO) {
                            output.println(JSONObject().put("result", "grayscale-toggle")
                                .put("round", index + 1).put("grayFrames", gray.processedVideoFrames)
                                .put("framesAfterDisable", later.processedVideoFrames).put("positionMs", later.positionMs))
                        }
                    }
                    if (config.optBoolean("capture") && subtitleTrack < 0) {
                        withContext(Dispatchers.IO) {
                            output.println(JSONObject().put("round", index + 1).put("result", "playing")
                                .put("positionMs", first.positionMs))
                        }
                    }
                    if (subtitleTrack >= 0) {
                        stage = "select-subtitle"
                        val available = withTimeout(10_000) { player.state.first {
                            it.generation == generation && (it.subtitleTracks.size > subtitleTrack ||
                                it.phase == PlaybackPhase.FAILED)
                        } }
                        check(available.phase != PlaybackPhase.FAILED)
                        check(player.selectSubtitleTrack(available.subtitleTracks[subtitleTrack]) is CommandResult.Accepted)
                        val selected = withTimeout(10_000) { player.state.first {
                            it.generation == generation && (it.selectedSubtitleTrackIndex == subtitleTrack ||
                                it.phase == PlaybackPhase.FAILED)
                        } }
                        check(selected.phase != PlaybackPhase.FAILED)
                        withContext(Dispatchers.IO) {
                            output.println(JSONObject().put("round", index + 1).put("result", "subtitle-selected")
                                .put("index", subtitleTrack).put("tracks", selected.subtitleTracks.size)
                                .put("positionMs", selected.positionMs))
                        }
                    }
                    if (playToEnd) {
                        stage = "play-to-end"
                        val playStarted = SystemClock.elapsedRealtime()
                        var lastReport = playStarted - 1000L
                        val terminal = withTimeout(240_000) {
                            player.state.first { snapshot ->
                                if (snapshot.generation != generation) return@first false
                                val now = SystemClock.elapsedRealtime()
                                if (now - lastReport >= 1000L) {
                                    lastReport = now
                                    withContext(Dispatchers.IO) {
                                        output.println(JSONObject().put("round", index + 1).put("result", "progress")
                                            .put("phase", snapshot.phase.name).put("positionMs", snapshot.positionMs)
                                            .put("wallMs", now - playStarted).put("droppedFrames", snapshot.droppedVideoFrames))
                                    }
                                }
                                snapshot.phase == PlaybackPhase.ENDED || snapshot.phase == PlaybackPhase.FAILED
                            }
                        }
                        check(terminal.phase == PlaybackPhase.ENDED) { "playback failed before end of stream" }
                        result = JSONObject().put("round", index + 1).put("result", "ended")
                            .put("dialect", dialect).put("positionMs", terminal.positionMs)
                            .put("durationMs", terminal.durationMs).put("wallMs", SystemClock.elapsedRealtime() - playStarted)
                            .put("droppedFrames", terminal.droppedVideoFrames)
                    } else if (expectDisconnect) {
                        stage = "disconnect"
                        withContext(Dispatchers.IO) {
                            output.println(JSONObject().put("round", index + 1).put("result", "playing"))
                        }
                        withTimeout(20_000) { player.state.first {
                            it.generation == generation && it.phase == PlaybackPhase.FAILED
                        } }
                        result = JSONObject().put("round", index + 1).put("result", "disconnect-ok").put("dialect", dialect)
                    } else {
                        if (expectText) {
                            stage = "text-subtitle"
                            withTimeout(12_000) { player.state.first {
                                it.generation == generation && it.subtitleCue?.text == "Text subtitle regression"
                            } }
                        }
                        delay(playSeconds * 1000L)
                        val after = player.state.value
                        check(after.generation == generation && after.phase != PlaybackPhase.FAILED)
                        check(after.positionMs > first.positionMs) { "no progress" }
                        check(player.pause() is CommandResult.Accepted)
                        stage = "pause"
                        val paused = withTimeout(20_000) { player.state.first {
                            it.generation == generation && (it.phase == PlaybackPhase.PAUSED || it.phase == PlaybackPhase.FAILED)
                        } }
                        check(paused.phase == PlaybackPhase.PAUSED && paused.seekable)
                        val duration = paused.durationMs ?: error("duration missing")
                        val target = if (duration < 20_000) 0 else (paused.positionMs + 10_000).coerceAtMost(duration - 1000)
                        check(player.seekTo(target, SeekMode.ACCURATE) is CommandResult.Accepted)
                        stage = "seek"
                        val sought = withTimeout(20_000) { player.state.first {
                            it.generation == generation && (kotlin.math.abs(it.positionMs - target) < 750 || it.phase == PlaybackPhase.FAILED)
                        } }
                        check(sought.phase != PlaybackPhase.FAILED)
                        val progressMs = after.positionMs - first.positionMs
                        result = JSONObject().put("round", index + 1)
                            .put("result", if (progressMs >= playSeconds * 700L) "ok" else "slow")
                            .put("dialect", dialect).put("progressMs", progressMs)
                            .put("positionMs", after.positionMs).put("subtitleTracks", after.subtitleTracks.size)
                            .put("processedFrames", after.processedVideoFrames).put("droppedFrames", after.droppedVideoFrames)
                            .put("seekTargetMs", target).put("seekPositionMs", sought.positionMs)
                    }
                    stage = "stop"
                    check(player.stop() is CommandResult.Accepted)
                    withTimeout(20_000) { player.state.first { it.phase == PlaybackPhase.IDLE } }
                } finally {
                    if (stage == "stop" && player.state.value.phase == PlaybackPhase.IDLE) stage = "release"
                    player.close()
                    withTimeout(20_000) { player.awaitReleased() }
                }
            } finally { session?.close() }
            val report = checkNotNull(result).put("elapsedMs", (System.nanoTime() - started) / 1_000_000)
            withContext(Dispatchers.IO) { output.println(report) }
        }
        withContext(Dispatchers.IO) { output.println(JSONObject().put("result", "complete").put("rounds", rounds)) }
    }

    private suspend fun playPlatformSample(file: File, holder: SurfaceHolder, output: PrintWriter) {
        val player = MediaPlayer()
        val prepared = CompletableDeferred<Unit>()
        val completed = CompletableDeferred<Unit>()
        try {
            player.setOnPreparedListener { prepared.complete(Unit) }
            player.setOnCompletionListener { completed.complete(Unit) }
            player.setOnErrorListener { _, what, extra ->
                val failure = IllegalStateException("Platform MediaPlayer error $what/$extra")
                prepared.completeExceptionally(failure)
                completed.completeExceptionally(failure)
                true
            }
            stage = "platform-prepare"
            player.setSurface(holder.surface)
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use {
                player.setDataSource(it.fileDescriptor)
            }
            player.prepareAsync()
            withTimeout(30_000) { prepared.await() }
            stage = "platform-play-to-end"
            val started = SystemClock.elapsedRealtime()
            player.start()
            withTimeout(240_000) { completed.await() }
            val elapsed = SystemClock.elapsedRealtime() - started
            val metrics = player.metrics
            val duration = player.duration
            val width = player.videoWidth
            val height = player.videoHeight
            withContext(Dispatchers.IO) {
                output.println(JSONObject().put("result", "ended").put("wallMs", elapsed)
                    .put("durationMs", duration).put("width", width).put("height", height)
                    .put("frames", metrics?.getLong(MediaPlayer.MetricsConstants.FRAMES, -1))
                    .put("droppedFrames", metrics?.getLong(MediaPlayer.MetricsConstants.FRAMES_DROPPED, -1)))
                output.println(JSONObject().put("result", "complete").put("rounds", 1))
            }
        } finally {
            player.release()
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) { surfaceReady.complete(holder) }
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
    override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
    override fun onDestroy() { server?.close(); super.onDestroy() }
}
