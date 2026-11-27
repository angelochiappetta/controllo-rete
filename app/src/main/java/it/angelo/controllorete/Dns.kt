package it.angelo.controllorete

import java.io.ByteArrayOutputStream

/** Codifica e decodifica minima dei pacchetti DNS/mDNS. */
object Dns {
    const val TYPE_A = 1
    const val TYPE_PTR = 12
    const val TYPE_TXT = 16
    const val TYPE_SRV = 33

    class Record(
        val name: String,
        val type: Int,
        val target: String? = null,
        val txt: Map<String, String> = emptyMap(),
    )

    fun query(names: List<String>, type: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0, 0, 0, 0, 0, names.size.toByte(), 0, 0, 0, 0, 0, 0))
        for (n in names) {
            n.trimEnd('.').split('.').forEach { label ->
                val b = label.toByteArray()
                out.write(b.size)
                out.write(b)
            }
            out.write(0)
            out.write(type shr 8); out.write(type and 0xFF)
            out.write(0x80); out.write(0x01) // classe IN con richiesta di risposta unicast
        }
        return out.toByteArray()
    }

    fun parse(d: ByteArray): List<Record> {
        fun u16(i: Int) = ((d[i].toInt() and 0xFF) shl 8) or (d[i + 1].toInt() and 0xFF)

        fun readName(start: Int): Pair<String, Int> {
            val labels = mutableListOf<String>()
            var i = start
            var end = -1
            var jumps = 0
            while (true) {
                val len = d[i].toInt() and 0xFF
                when {
                    len == 0 -> { i++; break }
                    len and 0xC0 == 0xC0 -> {
                        if (end < 0) end = i + 2
                        i = ((len and 0x3F) shl 8) or (d[i + 1].toInt() and 0xFF)
                        if (++jumps > 20) break
                    }
                    else -> {
                        labels += String(d, i + 1, len, Charsets.UTF_8)
                        i += len + 1
                    }
                }
            }
            return labels.joinToString(".") to (if (end >= 0) end else i)
        }

        val qd = u16(4)
        val total = u16(6) + u16(8) + u16(10)
        var pos = 12
        repeat(qd) { pos = readName(pos).second + 4 }
        val out = mutableListOf<Record>()
        repeat(total) {
            if (pos >= d.size) return out
            val (name, p) = readName(pos)
            val type = u16(p)
            val rdLen = u16(p + 8)
            val rd = p + 10
            out += when (type) {
                TYPE_PTR -> Record(name, type, target = readName(rd).first)
                TYPE_SRV -> Record(name, type, target = readName(rd + 6).first)
                TYPE_TXT -> {
                    val map = mutableMapOf<String, String>()
                    var i = rd
                    while (i < rd + rdLen) {
                        val l = d[i].toInt() and 0xFF
                        val s = String(d, i + 1, l, Charsets.UTF_8)
                        val eq = s.indexOf('=')
                        if (eq > 0) map[s.substring(0, eq).lowercase()] = s.substring(eq + 1)
                        i += l + 1
                    }
                    Record(name, type, txt = map)
                }
                else -> Record(name, type)
            }
            pos = rd + rdLen
        }
        return out
    }
}
