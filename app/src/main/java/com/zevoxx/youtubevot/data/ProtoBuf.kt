package com.zevoxx.youtubevot.data

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Минимальный Protobuf-редактор: без внешних библиотек, только то, что нужно протоколу VOT.
 *
 * Запись: varint (ключ = номер поля << 3 | тип), length-delimited (строки и вложенные сообщения),
 * double (тип 1, little-endian 8 байт) — поле duration в VOT-запросе именно double.
 * Разбор: все поля собираются в список [Field] и отдаются вызывающему коду, который читает нужные.
 */
object ProtoBuf {

    class Writer {
        private val out = ByteArrayOutputStream(512)

        fun varint(field: Int, value: Long): Writer {
            key(field, 0)
            rawVarint(value)
            return this
        }

        fun bool(field: Int, value: Boolean): Writer {
            key(field, 0)
            rawVarint(if (value) 1L else 0L)
            return this
        }

        /** double в Protobuf — это wire type 1 (64 бита, little-endian). */
        fun double(field: Int, value: Double): Writer {
            key(field, 1)
            val buf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            buf.putDouble(value)
            out.write(buf.array())
            return this
        }

        fun string(field: Int, value: String): Writer {
            val bytes = value.toByteArray(Charsets.UTF_8)
            key(field, 2)
            rawVarint(bytes.size.toLong())
            out.write(bytes)
            return this
        }

        fun bytes(field: Int, value: ByteArray): Writer {
            key(field, 2)
            rawVarint(value.size.toLong())
            out.write(value)
            return this
        }

        /** Пустое вложенное сообщение (например, translationHelp = []). */
        fun emptyMessage(field: Int): Writer {
            key(field, 2)
            rawVarint(0L)
            return this
        }

        fun toByteArray(): ByteArray = out.toByteArray()

        private fun key(field: Int, wireType: Int) {
            rawVarint(((field shl 3) or wireType).toLong())
        }

        private fun rawVarint(value: Long) {
            var v = value
            while (true) {
                if ((v and 0x7FL.inv()) == 0L) {
                    out.write(v.toInt())
                    return
                }
                out.write(((v and 0x7FL) or 0x80L).toInt())
                v = v ushr 7
            }
        }
    }

    /** Одно прочитанное поле. Для varint — [long], для double — [double], иначе [bytes]. */
    class Field(
        val number: Int,
        val wireType: Int,
        val long: Long = 0L,
        val double: Double = 0.0,
        val bytes: ByteArray? = null
    ) {
        fun asText(): String = bytes?.toString(Charsets.UTF_8) ?: ""
    }

    /** Разбирает сообщение на поля; битые хвосты игнорируются. */
    fun parse(data: ByteArray): List<Field> {
        val fields = ArrayList<Field>(8)
        var pos = 0
        while (pos < data.size) {
            val keyResult = readVarint(data, pos) ?: break
            val key = keyResult.first
            pos = keyResult.second
            val number = (key ushr 3).toInt()
            when ((key and 7L).toInt()) {
                0 -> {
                    val r = readVarint(data, pos) ?: break
                    fields.add(Field(number, 0, long = r.first))
                    pos = r.second
                }
                1 -> {
                    if (pos + 8 > data.size) break
                    val d = ByteBuffer.wrap(data, pos, 8).order(ByteOrder.LITTLE_ENDIAN).double
                    fields.add(Field(number, 1, double = d))
                    pos += 8
                }
                2 -> {
                    val lenResult = readVarint(data, pos) ?: break
                    val len = lenResult.first.toInt()
                    pos = lenResult.second
                    if (len < 0 || pos + len > data.size) break
                    fields.add(Field(number, 2, bytes = data.copyOfRange(pos, pos + len)))
                    pos += len
                }
                5 -> {
                    if (pos + 4 > data.size) break
                    pos += 4
                }
                else -> break
            }
        }
        return fields
    }

    /** Строка поля по номеру (для length-delimited). */
    fun text(fields: List<Field>, number: Int): String? =
        fields.firstOrNull { it.number == number && it.wireType == 2 }?.asText()

    /** Число поля по номеру: varint или double. */
    fun number(fields: List<Field>, number: Int): Long? {
        val varint = fields.firstOrNull { it.number == number && it.wireType == 0 }
        if (varint != null) return varint.long
        val dbl = fields.firstOrNull { it.number == number && it.wireType == 1 }
        if (dbl != null) return dbl.double.toLong()
        return null
    }

    private fun readVarint(data: ByteArray, start: Int): Pair<Long, Int>? {
        var result = 0L
        var shift = 0
        var pos = start
        while (pos < data.size && shift < 64) {
            val b = data[pos].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            pos++
            if ((b and 0x80) == 0) return result to pos
            shift += 7
        }
        return null
    }
}
