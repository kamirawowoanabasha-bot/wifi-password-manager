package com.jarvis.perso.core

import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/**
 * Décompresse du bzip2, qu'Android ne sait pas lire.
 * Écrit ici plutôt que pris dans commons-compress : Android 16 embarque sa propre version de cette bibliothèque,
 * qui pourrait prendre la place de celle de l'application. Les sommes de contrôle internes ne sont pas vérifiées :
 * l'appelant doit contrôler l'empreinte du résultat.
 */
class Bunzip2(private val source: InputStream) : InputStream() {
    private val input = ByteArray(1 shl 16)
    private var inputSize = 0
    private var inputAt = 0
    private var bits = 0L
    private var bitCount = 0

    private var tt = IntArray(0)
    private var left = 0      // Octets du bloc restant à lire.
    private var position = 0
    private var last = -1     // Dernier octet écrit, et combien de fois de suite.
    private var run = 0
    private var repeats = 0
    private var finished = false
    private var started = false

    private fun fill(): Boolean {
        inputSize = source.read(input)
        inputAt = 0
        return inputSize > 0
    }

    private fun read(n: Int): Int {
        while (bitCount < n) {
            if (inputAt >= inputSize && !fill()) throw EOFException("Archive coupée")
            bits = (bits shl 8) or (input[inputAt++].toLong() and 0xff)
            bitCount += 8
        }
        bitCount -= n
        return ((bits ushr bitCount) and ((1L shl n) - 1)).toInt()
    }

    private fun header(): Boolean {
        if (started) { // Un fichier peut contenir plusieurs flux à la suite, alignés sur un octet.
            bitCount -= bitCount % 8
            if (bitCount == 0 && inputAt >= inputSize && !fill()) return false
        }
        started = true
        if (read(24) != 0x425a68) throw IOException("Ce n'est pas du bzip2")
        val level = read(8) - '0'.code
        if (level !in 1..9) throw IOException("Niveau bzip2 inconnu")
        if (tt.size < level * 100_000) tt = IntArray(level * 100_000)
        return true
    }

    /** Prépare le bloc suivant. Renvoie faux à la fin du fichier. */
    private fun nextBlock(): Boolean {
        if (!started && !header()) return false
        while (true) {
            val magic = read(24).toLong() shl 24 or read(24).toLong()
            if (magic == 0x314159265359L) break
            if (magic != 0x177245385090L) throw IOException("Bloc bzip2 abîmé")
            read(32)
            if (!header()) return false
        }
        read(32)
        if (read(1) != 0) throw IOException("Ancien format bzip2 non pris en charge")
        val origin = read(24)

        val used = read(16)
        val symbols = IntArray(256)
        var symbolCount = 0
        for (i in 0 until 16) if (used shr (15 - i) and 1 == 1) {
            val group = read(16)
            for (j in 0 until 16) if (group shr (15 - j) and 1 == 1) symbols[symbolCount++] = i * 16 + j
        }
        val alphabet = symbolCount + 2
        val groups = read(3)
        val selectors = IntArray(read(15))
        if (symbolCount == 0 || groups !in 2..6 || selectors.isEmpty()) throw IOException("Bloc bzip2 abîmé")
        val order = IntArray(groups) { it }
        for (i in selectors.indices) {
            var j = 0
            while (read(1) == 1) if (++j >= groups) throw IOException("Bloc bzip2 abîmé")
            val chosen = order[j]
            for (k in j downTo 1) order[k] = order[k - 1]
            order[0] = chosen
            selectors[i] = chosen
        }
        val tables = Array(groups) {
            val lengths = IntArray(alphabet)
            var length = read(5)
            for (i in 0 until alphabet) {
                while (read(1) == 1) length += if (read(1) == 0) 1 else -1
                if (length !in 1..20) throw IOException("Bloc bzip2 abîmé")
                lengths[i] = length
            }
            Table(lengths)
        }

        val counts = IntArray(257)
        val end = symbolCount + 1
        var size = 0
        var runLength = 0
        var runBit = 1
        var selector = 0
        var inGroup = 0
        var table = tables[0]
        while (true) {
            if (inGroup == 0) {
                if (selector >= selectors.size) throw IOException("Bloc bzip2 abîmé")
                table = tables[selectors[selector++]]
                inGroup = 50
            }
            inGroup--
            var length = table.shortest
            var code = read(length)
            while (code > table.limit[length]) { if (++length > 20) throw IOException("Bloc bzip2 abîmé"); code = code shl 1 or read(1) }
            val symbol = table.symbols[code - table.base[length]]
            if (symbol < 2) { // Longueur d'une suite d'octets identiques, écrite en base 2 « bijective ».
                runLength += runBit shl symbol
                runBit = runBit shl 1
                if (runLength > tt.size) throw IOException("Bloc bzip2 abîmé")
                continue
            }
            if (runLength > 0) {
                val byte = symbols[0]
                if (size + runLength > tt.size) throw IOException("Bloc bzip2 abîmé")
                counts[byte + 1] += runLength
                tt.fill(byte, size, size + runLength)
                size += runLength
                runLength = 0
                runBit = 1
            }
            if (symbol == end) break
            val index = symbol - 1
            val byte = symbols[index]
            System.arraycopy(symbols, 0, symbols, 1, index)
            symbols[0] = byte
            if (size >= tt.size) throw IOException("Bloc bzip2 abîmé")
            counts[byte + 1]++
            tt[size++] = byte
        }
        if (origin >= size) throw IOException("Bloc bzip2 abîmé")

        // Transformation de Burrows-Wheeler inverse.
        for (i in 1..256) counts[i] += counts[i - 1]
        for (i in 0 until size) { val at = counts[tt[i] and 0xff]++; tt[at] = tt[at] or (i shl 8) }
        position = tt[origin] ushr 8
        left = size
        last = -1
        run = 0
        return true
    }

    private class Table(lengths: IntArray) {
        val shortest = lengths.min()
        val limit = IntArray(22) { -1 }
        val base = IntArray(22)
        val symbols = IntArray(lengths.size)

        init {
            var at = 0
            var code = 0
            for (length in shortest..20) {
                base[length] = code - at
                val before = at
                for (i in lengths.indices) if (lengths[i] == length) { symbols[at++] = i; code++ }
                limit[length] = if (at > before) code - 1 else -1
                code = code shl 1
            }
        }
    }

    override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        var written = 0
        while (written < length) {
            if (repeats > 0) { // Après quatre octets identiques, le suivant dit combien de fois encore.
                val n = minOf(repeats, length - written)
                buffer.fill(last.toByte(), offset + written, offset + written + n)
                repeats -= n
                written += n
                continue
            }
            if (left == 0) {
                if (finished || !nextBlock()) { finished = true; break }
                continue
            }
            val entry = tt[position]
            val byte = entry and 0xff
            position = entry ushr 8
            left--
            if (run == 4) { repeats = byte; run = 0; continue }
            if (byte == last) run++ else { run = 1; last = byte }
            buffer[offset + written++] = byte.toByte()
        }
        return if (written == 0) -1 else written
    }

    override fun close() = source.close()
}

/** Lit une archive tar : [open] reçoit le nom de chaque fichier et son contenu, à lire tout de suite. Il renvoie faux pour s'arrêter. */
fun untar(tar: InputStream, open: (name: String, content: InputStream) -> Boolean) {
    val header = ByteArray(512)
    while (true) {
        if (tar.readNBytes(header, 0, 512) < 512 || header.all { it == 0.toByte() }) return
        fun field(from: Int, size: Int) = String(header, from, size, Charsets.UTF_8).substringBefore('\u0000').trim()
        val size = field(124, 12).toLongOrNull(8) ?: throw IOException("Archive tar abîmée")
        val content = Limited(tar, size)
        val isFile = header[156] == '0'.code.toByte() || header[156] == 0.toByte()
        if (isFile && !open(field(0, 100), content)) return
        content.skipAll()
        tar.skipFully((512 - size % 512) % 512)
    }
}

private fun InputStream.skipFully(count: Long) {
    val buffer = ByteArray(8192)
    var left = count
    while (left > 0) { val n = read(buffer, 0, minOf(left, 8192L).toInt()); if (n < 0) throw EOFException("Archive coupée"); left -= n }
}

private class Limited(private val from: InputStream, private var left: Long) : InputStream() {
    fun skipAll() { from.skipFully(left); left = 0 }
    override fun read(): Int = if (left == 0L) -1 else from.read().also { if (it < 0) throw EOFException("Archive coupée"); left-- }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left == 0L) return -1
        val n = from.read(buffer, offset, minOf(left, length.toLong()).toInt())
        if (n < 0) throw EOFException("Archive coupée")
        left -= n
        return n
    }
}
