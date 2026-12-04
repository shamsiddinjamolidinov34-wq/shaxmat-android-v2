package uz.shaxmat.accessible

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class TimeConfig(
    val clockEnabled: Boolean,
    val initialSeconds: Int,
    val incrementEnabled: Boolean,
    val incrementSeconds: Int,
    val incrementStartMove: Int
)

class OnlineClient(
    private val onConnectionChanged: (Boolean, String?) -> Unit,
    private val onRoomCreated: (roomId: String) -> Unit,
    private val onGameStart: (roomId: String, color: Char, timeConfig: TimeConfig?) -> Unit,
    private val onOpponentMove: (fromR: Int, fromC: Int, toR: Int, toC: Int, promotion: Char?) -> Unit,
    private val onOpponentResigned: () -> Unit,
    private val onOpponentDisconnected: () -> Unit,
    private val onError: (String) -> Unit
) {
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private var ws: WebSocket? = null
    var connected = false
        private set
    var roomId: String? = null
        private set
    var micActive = false
        private set

    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var micThread: Thread? = null

    fun connect(url: String) {
        disconnect()
        val req = Request.Builder().url(url).build()
        ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                connected = true
                onConnectionChanged(true, null)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleJson(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                connected = false
                stopMic()
                onConnectionChanged(false, t.message ?: "Ulanishda xatolik")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                connected = false
                stopMic()
                onConnectionChanged(false, null)
            }
        })
    }

    fun disconnect() {
        stopMic()
        ws?.close(1000, "Client closed")
        ws = null
        connected = false
        roomId = null
    }

    fun createRoom(tc: TimeConfig) {
        val json = JSONObject().apply {
            put("type", "create_room")
            put("timeConfig", JSONObject().apply {
                put("clockEnabled", tc.clockEnabled)
                put("initialSeconds", tc.initialSeconds)
                put("incrementEnabled", tc.incrementEnabled)
                put("incrementSeconds", tc.incrementSeconds)
                put("incrementStartMove", tc.incrementStartMove)
            })
        }
        ws?.send(json.toString())
    }

    fun joinRoom(code: String) {
        val json = JSONObject().apply {
            put("type", "join_room")
            put("roomId", code.trim().uppercase())
        }
        ws?.send(json.toString())
    }

    fun sendMove(fromR: Int, fromC: Int, toR: Int, toC: Int, promotion: Char?) {
        val json = JSONObject().apply {
            put("type", "move")
            put("roomId", roomId)
            put("move", JSONObject().apply {
                put("fromR", fromR)
                put("fromC", fromC)
                put("toR", toR)
                put("toC", toC)
                if (promotion != null) put("promotion", promotion.toString())
            })
        }
        ws?.send(json.toString())
    }

    fun sendResign() {
        val json = JSONObject().apply {
            put("type", "resign")
            put("roomId", roomId)
        }
        ws?.send(json.toString())
    }

    private fun handleJson(raw: String) {
        val obj = try { JSONObject(raw) } catch (_: Exception) { return }
        when (obj.optString("type")) {
            "room_created" -> {
                roomId = obj.optString("roomId")
                onRoomCreated(roomId!!)
            }
            "game_start" -> {
                roomId = obj.optString("roomId")
                val col = obj.optString("color", "w")[0]
                val tcObj = obj.optJSONObject("timeConfig")
                val tc = tcObj?.let {
                    TimeConfig(
                        clockEnabled = it.optBoolean("clockEnabled", true),
                        initialSeconds = it.optInt("initialSeconds", 600),
                        incrementEnabled = it.optBoolean("incrementEnabled", true),
                        incrementSeconds = it.optInt("incrementSeconds", 0),
                        incrementStartMove = it.optInt("incrementStartMove", 1)
                    )
                }
                onGameStart(roomId!!, col, tc)
            }
            "opponent_move" -> {
                val m = obj.optJSONObject("move") ?: return
                val promoStr = m.optString("promotion", "")
                val promo = if (promoStr.isNotEmpty()) promoStr[0] else null
                onOpponentMove(m.getInt("fromR"), m.getInt("fromC"), m.getInt("toR"), m.getInt("toC"), promo)
            }
            "opponent_resigned" -> onOpponentResigned()
            "opponent_disconnected" -> onOpponentDisconnected()
            "voice_chunk" -> {
                val b64 = obj.optString("data", "")
                if (b64.isNotEmpty()) playAudioChunk(b64)
            }
            "error" -> onError(obj.optString("message", "Noma'lum xato"))
        }
    }

    @SuppressLint("MissingPermission")
    fun toggleMic(): Boolean {
        if (micActive) {
            stopMic()
            return false
        }
        val sampleRate = 8000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(1024)

        audioRecord = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf
        )
        audioRecord?.startRecording()
        micActive = true

        micThread = Thread {
            val buf = ByteArray(1024)
            while (micActive && connected) {
                val read = audioRecord?.read(buf, 0, buf.size) ?: -1
                if (read > 0) {
                    val encoded = Base64.encodeToString(buf, 0, read, Base64.NO_WRAP)
                    val payload = JSONObject().apply {
                        put("type", "voice_chunk")
                        put("roomId", roomId)
                        put("data", encoded)
                    }
                    ws?.send(payload.toString())
                }
            }
        }.apply { start() }
        return true
    }

    private fun playAudioChunk(base64Data: String) {
        val bytes = try { Base64.decode(base64Data, Base64.NO_WRAP) } catch (_: Exception) { return }
        if (audioTrack == null) {
            val sampleRate = 8000
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(2048)
            audioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .build()
            audioTrack?.play()
        }
        audioTrack?.write(bytes, 0, bytes.size)
    }

    fun stopMic() {
        micActive = false
        try { micThread?.interrupt() } catch (_: Exception) {}
        micThread = null
        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (_: Exception) {}
        audioRecord = null
    }
}
