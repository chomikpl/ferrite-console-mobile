package com.rt950pro.protocol

data class Frame(
    val type: Int,
    val seq: Int,
    val payload: ByteArray,
) {
    val isAnswer: Boolean get() = type.isAnswer()
    val requestType: Int get() = type.answerType()
    val status: Status? get() = if (isAnswer && payload.isNotEmpty()) Status.fromCode(payload[0].toInt() and 0xFF) else null
    val rest: ByteArray get() = if (isAnswer && payload.isNotEmpty()) payload.copyOfRange(1, payload.size) else payload.copyOf()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Frame) return false
        return type == other.type && seq == other.seq && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int = (type * 31 + seq) * 31 + payload.contentHashCode()
}

data class FrameError(val rawType: Int = 0, val rawSeq: Int = 0, val reason: String = "bad frame")

class FrameCodec {
    fun encode(type: Int, seq: Int, payload: ByteArray = EMPTY): ByteArray {
        require(payload.size <= Link.MAX_PAYLOAD) { "payload too large: ${payload.size}" }
        val body = ByteArray(2 + payload.size + 2)
        body[0] = type.toByte()
        body[1] = seq.toByte()
        payload.copyInto(body, destinationOffset = 2)
        val crc = Crc16.of(body, 0, 2 + payload.size)
        body[2 + payload.size] = (crc and 0xFF).toByte()
        body[3 + payload.size] = ((crc ushr 8) and 0xFF).toByte()
        val cobs = Cobs.encode(body)
        return ByteArray(cobs.size + 1).also {
            cobs.copyInto(it)
            it[it.lastIndex] = 0
        }
    }

    /** Decode one COBS frame (without trailing 0x00). */
    fun decode(wireNoDelim: ByteArray): Result<Frame> {
        val body = Cobs.decode(wireNoDelim) ?: return Result.failure(IllegalArgumentException("bad cobs"))
        if (body.size < 4 || body.size > Link.MAX_BODY) {
            val t = body.getOrNull(0)?.toInt()?.and(0xFF) ?: 0
            val s = body.getOrNull(1)?.toInt()?.and(0xFF) ?: 0
            return Result.failure(IllegalArgumentException("bad length ${body.size} (type=$t seq=$s)"))
        }
        val n = body.size
        val want = ((body[n - 1].toInt() and 0xFF) shl 8) or (body[n - 2].toInt() and 0xFF)
        val got = Crc16.of(body, 0, n - 2)
        if (want != got) {
            return Result.failure(IllegalArgumentException("bad crc want=$want got=$got"))
        }
        return Result.success(
            Frame(
                type = body[0].toInt() and 0xFF,
                seq = body[1].toInt() and 0xFF,
                payload = body.copyOfRange(2, n - 2),
            )
        )
    }

    companion object {
        val EMPTY: ByteArray = ByteArray(0)
    }
}

/** Streaming decoder: feed arbitrary chunks, emit complete frames. */
class FrameStreamDecoder(private val codec: FrameCodec = FrameCodec()) {
    private val buf = ArrayList<Byte>(512)

    fun feed(chunk: ByteArray, off: Int = 0, len: Int = chunk.size - off): List<DecodedFrame> {
        val out = mutableListOf<DecodedFrame>()
        for (i in off until off + len) {
            val b = chunk[i]
            if (b.toInt() == 0) {
                if (buf.isNotEmpty()) {
                    val raw = buf.toByteArray()
                    buf.clear()
                    val r = codec.decode(raw)
                    out += r.fold(onSuccess = { DecodedFrame.Ok(it) }, onFailure = { DecodedFrame.Bad(raw, it.message ?: "bad frame") })
                }
                // else: empty delimiter / sync byte (keepalive/sync) - ignore
            } else {
                if (buf.size < Link.MAX_WIRE) buf.add(b) else {
                    // overflow protection: drop and resync at next 0x00
                    val raw = buf.toByteArray()
                    buf.clear()
                    out += DecodedFrame.Bad(raw, "oversized frame")
                }
            }
        }
        return out
    }

    fun reset() { buf.clear() }
}

sealed interface DecodedFrame {
    data class Ok(val frame: Frame) : DecodedFrame
    data class Bad(val raw: ByteArray, val reason: String) : DecodedFrame
}
