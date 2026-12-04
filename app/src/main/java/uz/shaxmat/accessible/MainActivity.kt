package uz.shaxmat.accessible

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.random.Random

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private val engine = ChessEngine()
    private lateinit var layoutSetupScreen: ScrollView
    private lateinit var layoutGameScreen: ScrollView
    private lateinit var boardView: ChessBoardView
    private lateinit var tvStatus: TextView
    private lateinit var tvAdvantage: TextView
    private lateinit var pbAdvantage: ProgressBar
    private lateinit var tvWhiteClock: TextView
    private lateinit var tvBlackClock: TextView
    private lateinit var tvMoveHistory: TextView
    private lateinit var tvOnlineStatus: TextView
    private lateinit var btnMic: Button
    private lateinit var btnCreateRoom: Button
    private lateinit var btnJoinRoom: Button

    private var tts: TextToSpeech? = null
    private var ttsEnabled = true
    private var toneGen: ToneGenerator? = null

    private var isOnline = false
    private var aiLevel = AiLevel.STRONG
    private var playerColor = ChessEngine.WHITE
    private var gameOver = false
    private var aiThinking = false

    private var clockEnabled = true
    private var whiteTime = 600
    private var blackTime = 600
    private var incrementEnabled = false
    private var incrementSeconds = 5
    private var incrementStartMove = 1
    private var whiteMoves = 0
    private var blackMoves = 0

    private val handler = Handler(Looper.getMainLooper())
    private val timerRunnable = object : Runnable {
        override fun run() {
            if (!clockEnabled || gameOver) return
            if (engine.turn == ChessEngine.WHITE) {
                whiteTime = (whiteTime - 1).coerceAtLeast(0)
                if (whiteTime == 0) {
                    endGame("Oqlarning vaqti tugadi! Qoralar g'alaba qozondi.")
                    return
                }
            } else {
                blackTime = (blackTime - 1).coerceAtLeast(0)
                if (blackTime == 0) {
                    endGame("Qoralarning vaqti tugadi! Oqlar g'alaba qozondi.")
                    return
                }
            }
            updateClocksUI()
            handler.postDelayed(this, 1000)
        }
    }

    private lateinit var onlineClient: OnlineClient

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tts = TextToSpeech(this, this)
        toneGen = try { ToneGenerator(AudioManager.STREAM_MUSIC, 75) } catch (_: Exception) { null }

        layoutSetupScreen = findViewById(R.id.layoutSetupScreen)
        layoutGameScreen = findViewById(R.id.layoutGameScreen)
        boardView = findViewById(R.id.chessBoardView)
        tvStatus = findViewById(R.id.tvStatus)
        tvAdvantage = findViewById(R.id.tvAdvantage)
        pbAdvantage = findViewById(R.id.pbAdvantage)
        tvWhiteClock = findViewById(R.id.tvWhiteClock)
        tvBlackClock = findViewById(R.id.tvBlackClock)
        tvMoveHistory = findViewById(R.id.tvMoveHistory)
        tvOnlineStatus = findViewById(R.id.tvOnlineStatus)
        btnMic = findViewById(R.id.btnMic)
        btnCreateRoom = findViewById(R.id.btnCreateRoom)
        btnJoinRoom = findViewById(R.id.btnJoinRoom)

        boardView.engine = engine

        setupSpinners()
        setupOnlineClient()
        setupListeners()
        boardView.refreshBoard()
        updateAdvantageUI()
        updateClocksUI()
        updateStatusUI()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val uz = Locale("uz", "UZ")
            val res = tts?.setLanguage(uz)
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.language = Locale.getDefault()
            }
        }
    }

    private fun speak(text: String) {
        boardView.announceForAccessibility(text)
        if (ttsEnabled) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "shaxmat_${System.currentTimeMillis()}")
        }
    }

    private fun playCue(tone: Int, ms: Int = 100) {
        try { toneGen?.startTone(tone, ms) } catch (_: Exception) {}
    }

    private fun showGameScreen(show: Boolean) {
        layoutSetupScreen.visibility = if (show) View.GONE else View.VISIBLE
        layoutGameScreen.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun setupSpinners() {
        val spinnerTheme: Spinner = findViewById(R.id.spinnerTheme)
        spinnerTheme.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("Standart doska", "Yuqori kontrast (Qora/Sariq)", "Yuqori kontrast (Oq/Qora)")
        )
        spinnerTheme.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                boardView.theme = when (pos) {
                    1 -> BoardTheme.HIGH_CONTRAST_DARK
                    2 -> BoardTheme.HIGH_CONTRAST_LIGHT
                    else -> BoardTheme.CLASSIC
                }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        val spinnerMode: Spinner = findViewById(R.id.spinnerMode)
        spinnerMode.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("Offlayn (Kompyuter bilan)", "Onlayn (Server orqali)")
        )
        spinnerMode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                isOnline = (pos == 1)
                findViewById<LinearLayout>(R.id.layoutOffline).visibility = if (isOnline) View.GONE else View.VISIBLE
                findViewById<LinearLayout>(R.id.layoutOnline).visibility = if (isOnline) View.VISIBLE else View.GONE
                updateMicButton()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        val spinnerUnit: Spinner = findViewById(R.id.spinnerIncrementUnit)
        spinnerUnit.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("Sekund", "Daqiqa")
        )

        val spinnerAi: Spinner = findViewById(R.id.spinnerAiLevel)
        spinnerAi.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("1. Kuchli kompyuter", "2. Havoskor kompyuter", "3. O'rganuvchi kompyuter")
        )

        val spinnerColor: Spinner = findViewById(R.id.spinnerPlayerColor)
        spinnerColor.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("Oq donalar", "Qora donalar", "Tasodifiy")
        )
    }

    private fun setupOnlineClient() {
        onlineClient = OnlineClient(
            onConnectionChanged = { connected, err ->
                runOnUiThread {
                    btnCreateRoom.isEnabled = connected
                    btnJoinRoom.isEnabled = connected
                    tvOnlineStatus.text = if (connected) "Serverga ulandi!" else ("Ulanmagan" + (err?.let { ": $it" } ?: ""))
                    updateMicButton()
                }
            },
            onRoomCreated = { code ->
                runOnUiThread {
                    tvOnlineStatus.text = "Xona yaratildi: $code. Raqib kutilmoqda..."
                    speak("Xona yaratildi. Kod: ${code.toCharArray().joinToString(" ")}")
                }
            },
            onGameStart = { _, color, tc ->
                runOnUiThread {
                    startOnlineGame(color, tc)
                }
            },
            onOpponentMove = { fr, fc, tr, tc, promo ->
                runOnUiThread {
                    if (!gameOver) {
                        engine.makeMove(fr, fc, tr, tc, promo)?.let { rec ->
                            handleMoveDone(rec, sendOnline = false)
                        }
                    }
                }
            },
            onOpponentResigned = {
                runOnUiThread { endGame("Raqib taslim bo'ldi. Siz g'alaba qozondingiz!") }
            },
            onOpponentDisconnected = {
                runOnUiThread { endGame("Raqib aloqadan uzildi.") }
            },
            onError = { msg ->
                runOnUiThread {
                    tvOnlineStatus.text = "Xato: $msg"
                    speak("Xato: $msg")
                }
            }
        )
    }

    private fun setupListeners() {
        findViewById<CheckBox>(R.id.cbTts).setOnCheckedChangeListener { _, checked ->
            ttsEnabled = checked
        }

        findViewById<CheckBox>(R.id.cbIncrementEnabled).setOnCheckedChangeListener { _, checked ->
            findViewById<LinearLayout>(R.id.layoutIncrementParams).visibility = if (checked) View.VISIBLE else View.GONE
        }

        findViewById<Button>(R.id.btnStartOffline).setOnClickListener { startOfflineGame() }

        findViewById<Button>(R.id.btnConnectServer).setOnClickListener {
            val url = findViewById<EditText>(R.id.etServerUrl).text.toString().trim()
            tvOnlineStatus.text = "Ulanmoqda..."
            onlineClient.connect(url)
        }

        btnCreateRoom.setOnClickListener {
            onlineClient.createRoom(readTimeConfig())
        }

        btnJoinRoom.setOnClickListener {
            val code = findViewById<EditText>(R.id.etRoomCode).text.toString().trim()
            if (code.isNotEmpty()) onlineClient.joinRoom(code)
        }

        btnMic.setOnClickListener { handleMicButtonClick() }

        findViewById<Button>(R.id.btnFlip).setOnClickListener {
            boardView.flipped = !boardView.flipped
            boardView.refreshBoard()
            speak("Doska aylantirildi")
        }

        findViewById<Button>(R.id.btnResign).setOnClickListener {
            if (!gameOver) {
                if (isOnline) onlineClient.sendResign()
                endGame("Siz taslim bo'ldingiz.")
            }
        }

        findViewById<Button>(R.id.btnBackToSettings).setOnClickListener {
            handler.removeCallbacks(timerRunnable)
            showGameScreen(false)
            speak("O'yin sozlamalari ekrani")
        }

        findViewById<Button>(R.id.btnSubmitMove).setOnClickListener {
            val et = findViewById<EditText>(R.id.etMoveInput)
            val txt = et.text.toString().trim()
            if (txt.isEmpty()) return@setOnClickListener
            if (gameOver || aiThinking || engine.turn != playerColor) {
                speak("Hozir sizning navbatingiz emas")
                return@setOnClickListener
            }
            val rec = engine.parseAndMakeMove(txt)
            if (rec == null) {
                playCue(ToneGenerator.TONE_PROP_NACK)
                speak("Noto'g'ri yurish: $txt")
            } else {
                et.setText("")
                handleMoveDone(rec, sendOnline = true)
            }
        }

        boardView.onSquareClicked = { r, c -> handleSquareClick(r, c) }
    }

    private fun handleMicButtonClick() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 101)
            return
        }
        val active = onlineClient.toggleMic()
        updateMicButton()
        speak(if (active) "Mikrofon yoqildi" else "Mikrofon o'chirildi")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            onlineClient.toggleMic()
            updateMicButton()
            speak("Mikrofon yoqildi")
        }
    }

    private fun updateMicButton() {
        val enabled = isOnline && onlineClient.connected && onlineClient.roomId != null
        btnMic.isEnabled = enabled
        btnMic.text = if (onlineClient.micActive) "🎤 Mikrofon: Yoqilgan" else "🎤 Mikrofon"
    }

    private fun readTimeConfig(): TimeConfig {
        val mins = findViewById<EditText>(R.id.etInitMinutes).text.toString().toIntOrNull() ?: 10
        val secs = findViewById<EditText>(R.id.etInitSeconds).text.toString().toIntOrNull() ?: 0
        val total = (mins * 60 + secs).coerceAtLeast(10)
        val cEnabled = findViewById<CheckBox>(R.id.cbClockEnabled).isChecked
        val iEnabled = findViewById<CheckBox>(R.id.cbIncrementEnabled).isChecked
        val incVal = findViewById<EditText>(R.id.etIncrementValue).text.toString().toIntOrNull() ?: 0
        val unitPos = findViewById<Spinner>(R.id.spinnerIncrementUnit).selectedItemPosition
        val incSec = if (iEnabled) (if (unitPos == 1) incVal * 60 else incVal) else 0
        val startMove = (findViewById<EditText>(R.id.etIncrementStartMove).text.toString().toIntOrNull() ?: 1).coerceAtLeast(1)
        return TimeConfig(cEnabled, total, iEnabled && incSec > 0, incSec, startMove)
    }

    private fun applyTimeConfig(tc: TimeConfig) {
        clockEnabled = tc.clockEnabled
        whiteTime = tc.initialSeconds
        blackTime = tc.initialSeconds
        incrementEnabled = tc.incrementEnabled
        incrementSeconds = tc.incrementSeconds
        incrementStartMove = tc.incrementStartMove
        whiteMoves = 0
        blackMoves = 0
        updateClocksUI()
    }

    private fun startOfflineGame() {
        handler.removeCallbacks(timerRunnable)
        engine.reset()
        isOnline = false
        aiLevel = when (findViewById<Spinner>(R.id.spinnerAiLevel).selectedItemPosition) {
            1 -> AiLevel.AMATEUR
            2 -> AiLevel.BEGINNER
            else -> AiLevel.STRONG
        }
        playerColor = when (findViewById<Spinner>(R.id.spinnerPlayerColor).selectedItemPosition) {
            1 -> ChessEngine.BLACK
            2 -> if (Random.nextBoolean()) ChessEngine.WHITE else ChessEngine.BLACK
            else -> ChessEngine.WHITE
        }
        boardView.flipped = (playerColor == ChessEngine.BLACK)
        boardView.selectedSq = null
        boardView.legalTargets = emptyList()
        gameOver = false
        aiThinking = false
        applyTimeConfig(readTimeConfig())
        showGameScreen(true)
        boardView.refreshBoard()
        updateAdvantageUI()
        updateMoveHistoryUI()
        updateStatusUI()
        updateMicButton()
        if (clockEnabled) handler.postDelayed(timerRunnable, 1000)

        speak("Offlayn o'yin boshlandi. Siz ${ChessEngine.colorNameUz(playerColor)} donalarda o'ynaysiz.")
        if (engine.turn != playerColor) triggerAiMove()
    }

    private fun startOnlineGame(color: Char, tc: TimeConfig?) {
        handler.removeCallbacks(timerRunnable)
        engine.reset()
        isOnline = true
        playerColor = color
        boardView.flipped = (playerColor == ChessEngine.BLACK)
        boardView.selectedSq = null
        boardView.legalTargets = emptyList()
        gameOver = false
        aiThinking = false
        if (tc != null) applyTimeConfig(tc)
        showGameScreen(true)
        boardView.refreshBoard()
        updateAdvantageUI()
        updateMoveHistoryUI()
        updateStatusUI()
        updateMicButton()
        if (clockEnabled) handler.postDelayed(timerRunnable, 1000)

        speak("Onlayn o'yin boshlandi. Siz ${ChessEngine.colorNameUz(playerColor)} donalarda o'ynaysiz. Mikrofon faol.")
    }

    private fun handleSquareClick(r: Int, c: Int) {
        if (gameOver || aiThinking || engine.turn != playerColor) {
            playCue(ToneGenerator.TONE_PROP_NACK)
            speak("Hozir sizning yurish navbatingiz emas")
            return
        }

        val sel = boardView.selectedSq
        if (sel != null) {
            val target = boardView.legalTargets.find { it.toR == r && it.toC == c }
            if (target != null) {
                val rec = engine.makeMove(target.fromR, target.fromC, target.toR, target.toC, target.promotion)
                if (rec != null) handleMoveDone(rec, sendOnline = true)
                return
            }
        }

        val piece = engine.getPiece(r, c)
        if (piece != null && piece.color == playerColor) {
            boardView.selectedSq = SquareCoord(r, c)
            boardView.legalTargets = engine.getLegalMovesFrom(r, c)
            boardView.refreshBoard()
            val sq = ChessEngine.coordsToSquare(r, c).uppercase()
            speak("${sq[0]} ${sq[1]}, ${ChessEngine.pieceNameUz(piece.type)} tanlandi. ${boardView.legalTargets.size} ta yurish mumkin.")
        } else {
            boardView.selectedSq = null
            boardView.legalTargets = emptyList()
            boardView.refreshBoard()
        }
    }

    private fun handleMoveDone(rec: MoveRecord, sendOnline: Boolean) {
        boardView.selectedSq = null
        boardView.legalTargets = emptyList()

        if (clockEnabled && incrementEnabled && incrementSeconds > 0) {
            if (rec.piece.color == ChessEngine.WHITE) {
                whiteMoves++
                if (whiteMoves >= incrementStartMove) whiteTime += incrementSeconds
            } else {
                blackMoves++
                if (blackMoves >= incrementStartMove) blackTime += incrementSeconds
            }
            updateClocksUI()
        }

        playCue(if (rec.status.inCheck) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP)
        boardView.refreshBoard()
        updateAdvantageUI()
        updateMoveHistoryUI()
        updateStatusUI()

        val msg = "${ChessEngine.colorNameUz(rec.piece.color)} ${ChessEngine.pieceNameUz(rec.piece.type)} ${rec.fromSq} dan ${rec.toSq} ga yurdi" +
            when {
                rec.status.isCheckmate -> ". Mot! O'yin tugadi!"
                rec.status.inCheck -> ". Shoh!"
                rec.status.isDraw -> ". Durang!"
                else -> ""
            }
        speak(msg)

        if (sendOnline && isOnline) {
            onlineClient.sendMove(rec.move.fromR, rec.move.fromC, rec.move.toR, rec.move.toC, rec.move.promotion)
        }

        if (rec.status.isOver) {
            gameOver = true
            handler.removeCallbacks(timerRunnable)
            return
        }

        if (!isOnline && engine.turn != playerColor) {
            triggerAiMove()
        }
    }

    private fun triggerAiMove() {
        aiThinking = true
        updateStatusUI()
        thread {
            val move = ChessAI.chooseMove(engine, aiLevel)
            runOnUiThread {
                aiThinking = false
                if (!gameOver && move != null) {
                    engine.makeMove(move.fromR, move.fromC, move.toR, move.toC, move.promotion)?.let {
                        handleMoveDone(it, sendOnline = false)
                    }
                }
            }
        }
    }

    private fun endGame(message: String) {
        gameOver = true
        handler.removeCallbacks(timerRunnable)
        tvStatus.text = message
        speak(message)
    }

    private fun updateAdvantageUI() {
        val adv = ChessAI.evaluateWhiteAdvantage(engine)
        val clamped = adv.coerceIn(-10.0, 10.0)
        val progress = ((clamped + 10.0) / 20.0 * 100.0).toInt().coerceIn(0, 100)
        pbAdvantage.progress = progress

        val formatted = String.format(Locale.US, "%.1f", abs(adv))
        val sideText = when {
            adv > 0.3 -> "Oqlar +$formatted ball ustun"
            adv < -0.3 -> "Qoralar +$formatted ball ustun"
            else -> "Teng (0.0 ball)"
        }
        tvAdvantage.text = "Ustunlik: $sideText | Yurish: ${engine.history.size}"
    }

    private fun formatTime(sec: Int): String = "%02d:%02d".format(sec / 60, sec % 60)

    private fun updateClocksUI() {
        if (!clockEnabled) {
            tvWhiteClock.text = "⬜ Oqlar: ∞"
            tvBlackClock.text = "⬛ Qoralar: ∞"
        } else {
            tvWhiteClock.text = "⬜ Oqlar: ${formatTime(whiteTime)}"
            tvBlackClock.text = "⬛ Qoralar: ${formatTime(blackTime)}"
        }
    }

    private fun updateStatusUI() {
        val st = engine.getGameStatus()
        tvStatus.text = when {
            st.isCheckmate -> "Mot! ${ChessEngine.colorNameUz(st.winner ?: ChessEngine.WHITE).uppercase()} g'alaba qozondi!"
            st.isDraw -> "Durang!"
            aiThinking -> "Kompyuter o'ylamoqda..."
            else -> "Navbat: ${ChessEngine.colorNameUz(engine.turn).uppercase()}" + if (st.inCheck) " (SHOH!)" else ""
        }
    }

    private fun updateMoveHistoryUI() {
        val sb = StringBuilder("Yurishlar tarixi:\n")
        for (i in engine.history.indices step 2) {
            val w = engine.history[i].san
            val b = engine.history.getOrNull(i + 1)?.san ?: ""
            sb.append("${i / 2 + 1}. $w  $b\n")
        }
        tvMoveHistory.text = sb.toString()
    }

    override fun onDestroy() {
        handler.removeCallbacks(timerRunnable)
        tts?.shutdown()
        toneGen?.release()
        onlineClient.disconnect()
        super.onDestroy()
    }
}
