package com.rt950pro.protocol

/** Constants mirrored 1:1 from Ferrite `crates/ferrite-core/src/link.rs` (PROTOCOL=1). */
object Link {
    const val PROTOCOL: Int = 1
    const val MAX_PAYLOAD: Int = 240
    const val MAX_BODY: Int = MAX_PAYLOAD + 4
    const val MAX_WIRE: Int = MAX_BODY + MAX_BODY / 254 + 2
    const val ANSWER: Int = 0x80
    const val Z: Int = 0x7D // compressed frame (MVP: not negotiated)

    // BLE transport facts (from Ferrite link.rs / ferrite_link.py)
    /** Safe link rate used when FF31 is absent or high-speed negotiation fails. */
    const val BT_BAUD_DEFAULT: Int = 9_600
    /** Preferred rate when the radio exposes the FF31 unlock characteristic. */
    const val BT_BAUD_FAST: Int = 115_200
    val BT_RATES: IntArray = intArrayOf(BT_BAUD_DEFAULT, BT_BAUD_FAST)
    const val BLE_CHUNK: Int = 20
    const val BLE_PACE_MS: Long = 25
    const val FFE0_UUID: String = "0000ffe0-0000-1000-8000-00805f9b34fb"
    const val FFE1_UUID: String = "0000ffe1-0000-1000-8000-00805f9b34fb"
    const val FF31_UUID: String = "0000ff31-0000-1000-8000-00805f9b34fb" // unlock only behind flag

    object Msg {
        const val HELLO: Int = 0x01
        const val INFO: Int = 0x02
        const val AUTH: Int = 0x04
        const val READ: Int = 0x10
        const val WRITE: Int = 0x11
        const val DELETE: Int = 0x12
        const val BEGIN: Int = 0x13
        const val END: Int = 0x14
        const val USED: Int = 0x15
        const val SLOT: Int = 0x16
        const val READ_MANY: Int = 0x17
        const val WRITE_MANY: Int = 0x18
        const val STREAM: Int = 0x19
        const val STREAM_MORE: Int = 0x1A
        const val BAUD: Int = 0x20
        const val REBOOT: Int = 0x21
        const val KEY: Int = 0x30
        const val CMD: Int = 0x31
        const val MORE: Int = 0x32
        const val UI: Int = 0x33
        const val STATE: Int = 0x34
        const val TUNE: Int = 0x35
        const val BEACON: Int = 0x36
        const val PHONE_POS: Int = 0x37
        const val FIXED_POS: Int = 0x38
        const val ACARS: Int = 0x39
        const val SPEAKER: Int = 0x3A
        const val FRAME: Int = 0x3B
        const val SCOPE: Int = 0x3C
        const val LOG_READ: Int = 0x40
        const val SUBSCRIBE: Int = 0x50
        const val EVENT: Int = 0x51
        const val HEARD: Int = 0x52
        const val MSGS: Int = 0x53
        const val MSG_SEND: Int = 0x54
        const val MSG_STOP: Int = 0x55
        const val AUDIO: Int = 0x56
        const val AUDIO_DATA: Int = 0x57
        const val AUDIO_RAW: Int = 0x58
        const val MSG_DELETE: Int = 0x59
        const val MSG_READ: Int = 0x5A
        const val STOCK_RESTORE: Int = 0x60
        const val DATA_READ: Int = 0x61
        const val DATA_WRITE: Int = 0x62
        const val CLOCK: Int = 0x63
        const val SSB_WRITE: Int = 0x64
    }

    object What {
        const val SETTINGS: Int = 1
        const val CHANNEL: Int = 2
        const val ZONE: Int = 3
        const val PRESET: Int = 4
        const val APRS: Int = 5
        const val CONTACT: Int = 6
        const val POSITION: Int = 7
        const val QUICK: Int = 8
        const val WAYPOINT: Int = 9
        const val DTMF: Int = 10
        const val PRESET_SKIPS: Int = 11
        const val SAT: Int = 12
        const val SAT_INFO: Int = 13
        const val RADIO: Int = 14
        const val LIST_HASH: Int = 15
        const val ACARS_OWN: Int = 16
        const val PAGER_NAME: Int = 17
    }

    object Caps {
        const val LZ: Int = 1
        const val AUDIO: Int = 2
        const val LINE_CMDS: Int = 4
    }

    object Event {
        const val SUB_HEARD: Int = 1
        const val SUB_MSGS: Int = 2
        const val SUB_UI: Int = 4
        const val SUB_LOG: Int = 8
        const val SUB_STATE: Int = 16
        const val SUB_LISTS: Int = 32
        const val SUB_ACARS: Int = 64
        const val SUB_FRAMES: Int = 128

        const val RENEW: Int = 1
        const val TEXTS: Int = 2
        const val SYMBOLS: Int = 4
        const val PIXELS: Int = 8

        const val HEARD: Int = 1
        const val MSG: Int = 2
        const val MSG_STATE: Int = 3
        const val UI: Int = 4
        const val LOG: Int = 5
        const val STATE: Int = 6
        const val LISTS: Int = 7
        const val ACARS: Int = 8
        const val FRAME: Int = 9
        const val SCOPE: Int = 10
        const val SCREEN: Int = 11
    }

    object Data {
        const val READ: Int = 0
        const val CRC: Int = 1
        const val ERASE: Int = 0
        const val PROGRAM: Int = 1
        const val STAMP: Int = 2
        const val PART: Int = 3
        const val READ_MAX: Int = 232
        const val PROGRAM_MAX: Int = 64
        const val PAGE: Int = 256
        const val SECTOR: Int = 4096
    }

    object Restore {
        const val START: Int = 0
        const val ERASE: Int = 1
        const val PROGRAM: Int = 2
        const val CRC: Int = 3
        const val FINISH: Int = 4
        const val CHUNK: Int = 128
        const val SECTOR: Int = 4096
        const val PAGE: Int = 256
    }
}

enum class Status(val code: Int) {
    OK(0),
    BAD_FRAME(1),
    UNKNOWN_TYPE(2),
    BAD_ARG(3),
    REFUSED(4),
    NOT_AUTHORISED(5),
    PENDING(6),
    BUSY(7),
    NOT_FOUND(8),
    INVALID(9),
    CANCELLED(10);

    companion object {
        fun fromCode(code: Int): Status? = entries.firstOrNull { it.code == code }
    }
}

fun Int.isAnswer(): Boolean = (this and Link.ANSWER) != 0
fun Int.answerType(): Int = this and 0x7F
fun Int.asReqType(): Int = this and 0x7F
