package com.jarvis.perso.core

import kotlin.math.hypot

/**
 * Ce que Jarvis comprend d'une image. [advice] : ce qui manque pour qu'un geste compte. [changed] : une main est bien visible,
 * et elle ne lève sûrement plus le doigt (☝️).
 */
data class Sight(val gesture: Gesture?, val score: Float = 0f, val moving: Boolean = false, val advice: String = "", val changed: Boolean = false)

/**
 * Les yeux de Jarvis. Une main connue est relue là où elle était : un seul petit calcul par image, où qu'elle aille. Sinon, il cherche là où
 * une main a le plus de chances d'être ([Search]) — au bord, au fond, à gauche — et il ne cherche pas quand rien n'a changé.
 */
class HandWatcher(private val nets: HandNets, private val reader: HandReader = HandReader()) {
    /**
     * Une main suivie d'image en image. [sure] : le réseau est-il certain que c'est une main ? Il hésite devant un visage ou un tissu plié, mais aussi
     * devant une main floue : une main bien vue le reste donc un instant.
     */
    private class Track(var hand: Hand, var sure: Float, var readAt: Long) {
        var sight = Sight(null)
        var stir = 0f

        /** Le geste qu'elle fait, depuis quand, et la dernière fois qu'on l'a vu. */
        var shown: Gesture? = null
        var shownAt = readAt
        var seenAt = readAt

        fun show(gesture: Gesture, nowMs: Long) {
            if (gesture != shown || nowMs - seenAt > IDLE_MS) shownAt = nowMs
            shown = gesture
            seenAt = nowMs
        }

        /** Une main posée ressemble souvent à un geste, surtout ✊ : gardé trop longtemps, ce n'en est plus un, et il ne doit pas cacher ceux de l'autre main. */
        fun posed(nowMs: Long) = nowMs - shownAt > longest()

        /** Depuis combien de temps elle ne fait rien. */
        fun idle(nowMs: Long) = maxOf(nowMs - seenAt, if (posed(nowMs)) nowMs - shownAt - longest() + IDLE_MS else 0)

        /** 👍 et 👎 se gardent le temps que le son glisse, ☝️ le temps que la page défile. */
        private fun longest(): Long = when (shown) {
            null -> Long.MAX_VALUE
            Gesture.POINT_UP -> 15_000
            Gesture.THUMB_UP, Gesture.THUMB_DOWN -> 4_000
            else -> 2_000
        }
    }

    /** Vrai quand Jarvis guette seulement ✌️ : les autres gestes ne comptent pas, et il regarde moins souvent. */
    var guard = false

    /** Vrai quand le téléphone a mieux à faire : Jarvis cherche moins souvent une nouvelle main, sans rien changer pour celle qui fait un geste. */
    var busy = false

    /** Combien de fois un réseau a regardé une image. */
    var runs = 0
        private set

    private var tracks = listOf<Track>()
    private var search: Search? = null
    private var size = 0 to 0
    private var searchedAt = Long.MIN_VALUE / 2
    private var places = emptyList<Hand>()
    private var lookedAt = 0L

    private val palmImage = FloatArray(HandNets.PALM_IMAGE * HandNets.PALM_IMAGE * 3)
    private val handImage = FloatArray(HandNets.HAND_IMAGE * HandNets.HAND_IMAGE * 3)
    private val boxes = FloatArray(Palms.SPOTS * Palms.NUMBERS)
    private val scores = FloatArray(Palms.SPOTS)
    private val points = FloatArray(Hand.POINTS * 3)
    private val signs = FloatArray(2)

    /** [quarters] : quarts de tour à faire pour remettre l'image droite, si le téléphone est couché sans que l'écran ait tourné. */
    fun look(picture: Picture, nowMs: Long, quarters: Int = 0): Sight {
        if (size != picture.width to picture.height) { size = picture.width to picture.height; search = null; tracks = emptyList() }
        val search = search ?: Search(picture.width, picture.height).also { search = it }
        search.see(picture, nowMs)
        val before = runs
        follow(picture, search, nowMs, quarters)
        // Pendant qu'une main fait un geste, on ne regarde qu'elle. Deux mains posées, ou deux choses qui y ressemblent, n'empêchent pas d'en voir une autre.
        val free = runs == before || runs == before + 1 && tracks.all { it.idle(nowMs) > IDLE_MS }
        val room = tracks.size < 2 || tracks.size == 2 && tracks.all { it.idle(nowMs) > REST_MS }
        if (room && free && nowMs - searchedAt >= if (guard || busy || tracks.isNotEmpty()) SLOW_MS else FAST_MS) {
            val known = tracks.map { it.hand }
            val (tile, chance) = search.best(known)
            if (chance >= WORTH_IT) {
                searchedAt = nowMs
                search.looked(tile)
                find(picture, tile.view, known, nowMs, quarters)?.let { tracks = tracks + it }
            }
        }
        return choose(picture, nowMs)
    }

    /** Relit les mains connues, d'abord celle qui fait un geste. */
    private fun follow(picture: Picture, search: Search, nowMs: Long, quarters: Int) {
        val before = runs
        val kept = mutableListOf<Track>()
        for (track in tracks.sortedBy { it.idle(nowMs) }) {
            val hand = track.hand
            val idle = track.idle(nowMs)
            track.stir += search.stir(hand)
            val still = idle > REST_MS && track.stir < STIR && nowMs - track.readAt < CHECK_MS
            val turn = idle > IDLE_MS && (guard || busy || tracks.size > 1) && nowMs - track.readAt < SHARE_MS
            if (still || turn || runs - before >= 2) { kept += track; continue }
            val (next, sure) = read(picture, Palms.reach(hand))
            if (sure >= KEEP && fits(next, picture) && next.size / hand.size in 0.55..1.8) {
                track.sure = maxOf(sure, track.sure - (nowMs - track.readAt) * FORGET)
                track.hand = next; track.readAt = nowMs; track.stir = 0f
                understand(track, nowMs, quarters)
                search.seen(hand)
                kept += track
                continue
            }
            // Perdue : elle a bougé trop vite. On la cherche juste autour.
            val near = Square(hand.middleX, hand.middleY, 6 * hand.size)
            val again = find(picture, near, tracks.filter { it !== track }.map { it.hand }, nowMs, quarters)
            if (again == null) { search.expect(hand); continue }
            if (again.shown == track.shown) again.shownAt = track.shownAt
            kept += again
        }
        // Deux suivis partis sur la même main n'en font qu'un.
        tracks = kept.sortedBy { it.idle(nowMs) }.fold(emptyList()) { all, track -> if (all.any { it.hand.meets(track.hand) }) all else all + track }
    }

    /** Cherche une main que l'on ne connaît pas encore dans une partie de l'image. */
    private fun find(picture: Picture, view: Square, known: List<Hand>, nowMs: Long, quarters: Int): Track? {
        picture.square(view, HandNets.PALM_IMAGE, palmImage)
        nets.palms(palmImage, boxes, scores)
        runs++
        val palm = Palms.decode(boxes, scores, view, most = 2).firstOrNull { palm -> known.none { hypot(palm.x - it.middleX, palm.y - it.middleY) < it.size * 1.3 } } ?: return null
        val (hand, sure) = read(picture, palm.reach())
        return if (sure >= FIRST && fits(hand, picture)) Track(hand, sure, nowMs).also { understand(it, nowMs, quarters) } else null
    }

    private fun Hand.meets(other: Hand) = hypot(middleX - other.middleX, middleY - other.middleY) < 0.8 * maxOf(size, other.size)

    private fun read(picture: Picture, square: Square): Pair<Hand, Float> {
        picture.square(square, HandNets.HAND_IMAGE, handImage)
        nets.points(handImage, points, signs)
        runs++
        return Hand(Palms.place(points, square), left = signs[1] <= 0.5f) to signs[0]
    }

    private fun fits(hand: Hand, picture: Picture): Boolean {
        val edge = 0.6 * hand.size
        return hand.size >= SMALLEST && hand.middleX > -edge && hand.middleX < picture.width + edge && hand.middleY > -edge && hand.middleY < picture.height + edge
    }

    private fun understand(track: Track, nowMs: Long, quarters: Int) {
        val sight = if (quarters == 0) read(track.hand) else read(track.hand, track.hand.turned(quarters))
        val score = sight.score * ((track.sure - DOUBTFUL) / (CERTAIN - DOUBTFUL)).coerceIn(0f, 1f)
        track.sight = if (score >= MIN_SCORE) sight.copy(score = score) else sight.copy(gesture = null, score = 0f)
        track.sight.gesture?.takeIf { !guard || it == Gesture.VICTORY }?.let { track.show(it, nowMs) }
    }

    /** La même main dans les deux sens possibles. 👍 dans l'un peut être 👎 dans l'autre : dans le doute, rien. */
    private fun read(one: Hand, other: Hand): Sight {
        val (first, second) = listOf(one, other).map(::read).sortedByDescending { it.score }
        return if (second.gesture == null || second.gesture == first.gesture) first else Sight(null, advice = "Tiens ta main bien droite")
    }

    private fun read(hand: Hand): Sight {
        val chances = reader.read(hand)
        val top = chances.indices.maxBy { chances[it] }
        val changed = chances[Gesture.POINT_UP.ordinal] < NOT_POINTING
        if (chances[top] >= MIN_SCORE) return Sight(Gesture.entries[top], chances[top], changed = changed)
        val back = hand.palm < 0 && reader.read(hand, palm = 1.0)[Gesture.OPEN_PALM.ordinal] >= MIN_SCORE
        return Sight(null, advice = if (back) "✋ : tourne la paume vers moi" else "", changed = changed)
    }

    /** Parmi les mains visibles, celle qui fait un geste. Une main posée ne cache pas l'autre ; une main qui passe vite ne compte pas. */
    private fun choose(picture: Picture, nowMs: Long): Sight {
        val elapsed = (nowMs - lookedAt).coerceIn(1, 1_000)
        val hands = tracks.map { it.hand }
        var best = Sight(null, advice = if (hands.isEmpty()) "Je ne vois pas de main" else "Je vois une main, mais pas un geste connu")
        for (track in tracks) {
            val hand = track.hand
            val sight = when {
                hand.size < FARTHEST -> Sight(null, advice = "Ta main est trop loin")
                hand.outside(picture.width, picture.height) > MOST_OUTSIDE -> Sight(null, advice = "Ta main sort de l'image : recule un peu")
                track.posed(nowMs) -> Sight(null)
                guard && track.sight.gesture != Gesture.VICTORY -> track.sight.copy(gesture = null)
                else -> track.sight
            }
            if (sight.gesture == null) { if (best.gesture == null && sight.advice.isNotEmpty()) best = sight; continue }
            if (sight.score > best.score) best = if (speed(hand, elapsed) > MAX_SPEED) sight.copy(moving = true, advice = "${sight.gesture.sign} : bouge moins vite") else sight
        }
        places = hands
        lookedAt = nowMs
        return best.copy(changed = tracks.isNotEmpty() && tracks.all { it.sight.changed })
    }

    /** Déplacement depuis l'image d'avant, en longueurs de paume par seconde. */
    private fun speed(hand: Hand, elapsedMs: Long): Double =
        places.filter { it.size > hand.size / 2 && it.size < hand.size * 2 }
            .minOfOrNull { hypot(it.centerX - hand.centerX, it.centerY - hand.centerY) / hand.size * 1000 / elapsedMs } ?: 0.0

    private companion object {
        const val MIN_SCORE = 0.5f // En dessous, Jarvis n'est pas assez sûr de lui : aucun geste.
        const val NOT_POINTING = 0.2f
        const val FIRST = 0.35f // Certitude qu'il y a une main : un peu plus pour une nouvelle que pour une main déjà suivie.
        const val KEEP = 0.3f
        const val DOUBTFUL = 0.6f // Un visage pris pour un poing : souvent de 0,5 à 0,9. Une vraie main : presque toujours plus de 0,95, même loin ou dans la pénombre.
        const val CERTAIN = 0.95f
        const val FORGET = 0.0005f // Par milliseconde : le temps d'une ou deux images floues.
        const val WORTH_IT = 0.002f
        const val SMALLEST = 14.0
        const val FARTHEST = 0.026 * Picture.LENGTH // Environ 2 m devant une caméra avant ordinaire.
        const val MOST_OUTSIDE = 12
        const val MAX_SPEED = 6.0
        const val FAST_MS = 50L
        const val SLOW_MS = 180L
        const val IDLE_MS = 300L
        const val SHARE_MS = 170L
        const val REST_MS = 600L // Une main qui ne fait pas de geste et ne bouge pas n'est relue qu'une fois par seconde.
        const val CHECK_MS = 900L
        const val STIR = 0.4f
    }
}
