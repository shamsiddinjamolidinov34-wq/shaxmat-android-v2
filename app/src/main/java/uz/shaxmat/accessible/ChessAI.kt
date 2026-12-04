package uz.shaxmat.accessible

import kotlin.math.max
import kotlin.random.Random

enum class AiLevel {
    STRONG,   // 1. Kuchli kompyuter
    AMATEUR,  // 2. Havoskor kompyuter
    BEGINNER  // 3. O'rganuvchi kompyuter
}

object ChessAI {
    private fun pieceValue(type: Char): Int = when (type) {
        'p' -> 100
        'n' -> 320
        'b' -> 330
        'r' -> 500
        'q' -> 900
        'k' -> 20000
        else -> 0
    }

    private val pawnTable = arrayOf(
        intArrayOf(0,  0,  0,  0,  0,  0,  0,  0),
        intArrayOf(50, 50, 50, 50, 50, 50, 50, 50),
        intArrayOf(10, 10, 20, 30, 30, 20, 10, 10),
        intArrayOf(5,  5, 10, 27, 27, 10,  5,  5),
        intArrayOf(0,  0,  0, 24, 24,  0,  0,  0),
        intArrayOf(5, -5,-10,  0,  0,-10, -5,  5),
        intArrayOf(5, 10, 10,-22,-22, 10, 10,  5),
        intArrayOf(0,  0,  0,  0,  0,  0,  0,  0)
    )

    private val knightTable = arrayOf(
        intArrayOf(-50,-40,-30,-30,-30,-30,-40,-50),
        intArrayOf(-40,-20,  0,  0,  0,  0,-20,-40),
        intArrayOf(-30,  0, 10, 15, 15, 10,  0,-30),
        intArrayOf(-30,  5, 15, 20, 20, 15,  5,-30),
        intArrayOf(-30,  0, 15, 20, 20, 15,  0,-30),
        intArrayOf(-30,  5, 10, 15, 15, 10,  5,-30),
        intArrayOf(-40,-20,  0,  5,  5,  0,-20,-40),
        intArrayOf(-50,-40,-30,-30,-30,-30,-40,-50)
    )

    fun evaluateWhiteAdvantage(engine: ChessEngine): Double {
        var score = 0
        for (r in 0..7) {
            for (c in 0..7) {
                val p = engine.board[r][c] ?: continue
                if (p.type == 'k') continue
                val pstRow = if (p.color == ChessEngine.WHITE) r else 7 - r
                val pos = when (p.type) {
                    'p' -> pawnTable[pstRow][c]
                    'n' -> knightTable[pstRow][c]
                    else -> 0
                }
                val total = pieceValue(p.type) + pos
                score += if (p.color == ChessEngine.WHITE) total else -total
            }
        }
        return score / 100.0
    }

    private fun evaluate(engine: ChessEngine): Int {
        var score = 0
        for (r in 0..7) {
            for (c in 0..7) {
                val p = engine.board[r][c] ?: continue
                val pstRow = if (p.color == ChessEngine.WHITE) r else 7 - r
                val pos = when (p.type) {
                    'p' -> pawnTable[pstRow][c]
                    'n' -> knightTable[pstRow][c]
                    else -> 0
                }
                val total = pieceValue(p.type) + pos
                score += if (p.color == ChessEngine.WHITE) total else -total
            }
        }
        return if (engine.turn == ChessEngine.WHITE) score else -score
    }

    private fun orderMoves(engine: ChessEngine, moves: List<Move>): List<Move> {
        return moves.sortedByDescending { m ->
            var s = 0
            if (m.capture != null) {
                val attacker = engine.board[m.fromR][m.fromC]
                s += 10 * pieceValue(m.capture.type) - (attacker?.let { pieceValue(it.type) } ?: 0)
            }
            if (m.promotion != null) s += pieceValue(m.promotion)
            s
        }
    }

    private fun quiescence(engine: ChessEngine, alphaIn: Int, beta: Int, deadline: Long, qDepth: Int): Int {
        if (qDepth >= 3 || System.currentTimeMillis() > deadline) return evaluate(engine)
        var alpha = alphaIn
        val standPat = evaluate(engine)
        if (standPat >= beta) return beta
        if (alpha < standPat) alpha = standPat

        val captures = orderMoves(engine, engine.generateLegalMoves(engine.turn).filter { it.capture != null || it.promotion != null })
        for (m in captures) {
            val snap = engine.makeRawMove(m)
            engine.turn = if (engine.turn == ChessEngine.WHITE) ChessEngine.BLACK else ChessEngine.WHITE
            val score = -quiescence(engine, -beta, -alpha, deadline, qDepth + 1)
            engine.turn = if (engine.turn == ChessEngine.WHITE) ChessEngine.BLACK else ChessEngine.WHITE
            engine.undoRawMove(m, snap)
            if (score >= beta) return beta
            if (score > alpha) alpha = score
        }
        return alpha
    }

    private fun alphaBeta(engine: ChessEngine, depth: Int, alphaIn: Int, beta: Int, deadline: Long, useQ: Boolean): Pair<Int, Boolean> {
        if (System.currentTimeMillis() > deadline) return evaluate(engine) to true
        val legal = engine.generateLegalMoves(engine.turn)
        if (legal.isEmpty()) {
            return (if (engine.inCheck(engine.turn)) -100000 - depth * 10 else 0) to false
        }
        if (depth == 0) {
            val v = if (useQ) quiescence(engine, alphaIn, beta, deadline, 0) else evaluate(engine)
            return v to false
        }

        var alpha = alphaIn
        var best = Int.MIN_VALUE / 2
        for (m in orderMoves(engine, legal)) {
            val snap = engine.makeRawMove(m)
            engine.turn = if (engine.turn == ChessEngine.WHITE) ChessEngine.BLACK else ChessEngine.WHITE
            val (childScore, timedOut) = alphaBeta(engine, depth - 1, -beta, -alpha, deadline, useQ)
            engine.turn = if (engine.turn == ChessEngine.WHITE) ChessEngine.BLACK else ChessEngine.WHITE
            engine.undoRawMove(m, snap)

            if (timedOut) return best to true
            val score = -childScore
            best = max(best, score)
            alpha = max(alpha, score)
            if (alpha >= beta) break
        }
        return best to false
    }

    fun chooseMove(engine: ChessEngine, level: AiLevel): Move? {
        val legal = engine.generateLegalMoves(engine.turn)
        if (legal.isEmpty()) return null

        return when (level) {
            AiLevel.BEGINNER -> {
                val scored = legal.map { m ->
                    val snap = engine.makeRawMove(m)
                    engine.turn = if (engine.turn == ChessEngine.WHITE) ChessEngine.BLACK else ChessEngine.WHITE
                    val s = -evaluate(engine) + Random.nextInt(-80, 81)
                    engine.turn = if (engine.turn == ChessEngine.WHITE) ChessEngine.BLACK else ChessEngine.WHITE
                    engine.undoRawMove(m, snap)
                    m to s
                }.sortedByDescending { it.second }
                val pool = scored.take(minOf(4, scored.size))
                pool[Random.nextInt(pool.size)].first
            }

            AiLevel.AMATEUR -> {
                val deadline = System.currentTimeMillis() + 500
                val scored = orderMoves(engine, legal).map { m ->
                    val snap = engine.makeRawMove(m)
                    engine.turn = if (engine.turn == ChessEngine.WHITE) ChessEngine.BLACK else ChessEngine.WHITE
                    val (s, _) = alphaBeta(engine, 1, Int.MIN_VALUE / 2, Int.MAX_VALUE / 2, deadline, false)
                    engine.turn = if (engine.turn == ChessEngine.WHITE) ChessEngine.BLACK else ChessEngine.WHITE
                    engine.undoRawMove(m, snap)
                    m to (-s + Random.nextInt(-15, 16))
                }.sortedByDescending { it.second }
                scored.first().first
            }

            AiLevel.STRONG -> {
                val deadline = System.currentTimeMillis() + 1200
                var bestMove = legal.first()
                for (depth in 1..4) {
                    var currentBest: Move? = null
                    var currentBestScore = Int.MIN_VALUE / 2
                    var timedOut = false
                    for (m in orderMoves(engine, legal)) {
                        val snap = engine.makeRawMove(m)
                        engine.turn = if (engine.turn == ChessEngine.WHITE) ChessEngine.BLACK else ChessEngine.WHITE
                        val (s, to) = alphaBeta(engine, depth - 1, Int.MIN_VALUE / 2, Int.MAX_VALUE / 2, deadline, true)
                        engine.turn = if (engine.turn == ChessEngine.WHITE) ChessEngine.BLACK else ChessEngine.WHITE
                        engine.undoRawMove(m, snap)
                        if (to) { timedOut = true; break }
                        val score = -s
                        if (score > currentBestScore) {
                            currentBestScore = score
                            currentBest = m
                        }
                    }
                    if (!timedOut && currentBest != null) bestMove = currentBest else break
                }
                bestMove
            }
        }
    }
}
