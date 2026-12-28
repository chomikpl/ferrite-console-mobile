package com.rt950pro.protocol

/** COBS encoding/decoding. No delimiter; 0x00 delimiter is handled by frame transport layer. */
object Cobs {
    fun encode(src: ByteArray): ByteArray {
        val out = ArrayList<Byte>(src.size + src.size / 254 + 2)
        out.add(0) // code placeholder
        var codeAt = 0
        var code = 1
        for (b in src) {
            val v = b.toInt() and 0xFF
            if (v == 0) {
                out[codeAt] = code.toByte()
                codeAt = out.size
                out.add(0)
                code = 1
            } else {
                out.add(b)
                code++
                if (code == 0xFF) {
                    out[codeAt] = code.toByte()
                    codeAt = out.size
                    out.add(0)
                    code = 1
                }
            }
        }
        out[codeAt] = code.toByte()
        return out.toByteArray()
    }

    /** Decodes COBS payload (without trailing 0x00 delimiter). Returns null if malformed. */
    fun decode(src: ByteArray): ByteArray? {
        val out = ByteArray(src.size)
        var i = 0
        var o = 0
        while (i < src.size) {
            val code = src[i].toInt() and 0xFF
            if (code == 0 || i + code > src.size) return null
            for (k in 1 until code) {
                out[o++] = src[i + k]
            }
            i += code
            if (code < 0xFF && i < src.size) {
                out[o++] = 0
            }
        }
        return out.copyOf(o)
    }
}
