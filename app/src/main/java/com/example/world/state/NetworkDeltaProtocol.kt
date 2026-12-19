package com.example.world.state

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.zip.CRC32

/**
 * Compact big-endian binary framing codec foundation for future multiplayer state replication.
 *
 * SECURITY NOTE:
 *   CRC32 detects accidental corruption and truncation ONLY.
 *   It is NOT cryptographic authentication and provides zero tamper/spoof protection.
 *
 * Frame layout:
 *   [0..3]   Magic: 'P','N','D','P' (0x504E4450)
 *   [4]      Protocol version (uint8, currently 1)
 *   [5]      PacketType code (uint8)
 *   [6..13]  Monotonic sequence number (int64)
 *   [14..17] Payload length (int32, 0..MAX_PAYLOAD_BYTES)
 *   [18..21] CRC32 over bytes[4..17] + payload
 *   [22..]   Typed packet payload
 */
enum class DeltaPacketType(val code: Int) {
    WORLD_HANDSHAKE(1),
    DOOR_DELTA(2),
    BREAKER_DELTA(3),
    FLOODGATE_DELTA(4),
    BARRIER_DELTA(5),
    TRANSIT_COMMIT(6),
    TIER_SHIFT(7),
    DISCOVERY(8),
    FOG_BATCH(9),
    DECEPTION_STATE(10);

    companion object {
        fun fromCode(code: Int): DeltaPacketType? = entries.firstOrNull { it.code == code }
    }
}

sealed class DeltaPayload {
    data class WorldHandshake(val persistentWorldSeed: Long, val worldGenVersion: Int, val blueprintShortHex: String) : DeltaPayload()
    data class DoorDelta(val doorId: String, val locked: Boolean) : DeltaPayload()
    data class BreakerDelta(val breakerId: String, val restored: Boolean) : DeltaPayload()
    data class FloodgateDelta(val gateId: String, val open: Boolean) : DeltaPayload()
    data class BarrierDelta(val barrierId: String, val unlocked: Boolean) : DeltaPayload()
    data class TransitCommit(val stationId: String, val tierIndex: Int, val expeditionSeed: Long, val completedTransits: Int) : DeltaPayload()
    data class TierShift(val fromTier: Int, val toTier: Int, val verticalLinkId: String) : DeltaPayload()
    data class Discovery(val kind: String, val targetId: String) : DeltaPayload()
    data class FogBatch(val chunkFlatIndices: IntArray) : DeltaPayload() {
        override fun equals(other: Any?): Boolean =
            this === other || (other is FogBatch && chunkFlatIndices.contentEquals(other.chunkFlatIndices))
        override fun hashCode(): Int = chunkFlatIndices.contentHashCode()
    }
    data class DeceptionState(val deceptionId: String, val typeName: String, val active: Boolean) : DeltaPayload()
}

data class DeltaPacket(
    val seq: Long,
    val type: DeltaPacketType,
    val payload: DeltaPayload
)

sealed class DeltaDecodeResult {
    data class Ok(val packet: DeltaPacket) : DeltaDecodeResult()
    data class Err(val code: String) : DeltaDecodeResult()
}

object NetworkDeltaProtocol {
    val MAGIC = byteArrayOf('P'.code.toByte(), 'N'.code.toByte(), 'D'.code.toByte(), 'P'.code.toByte())
    const val VERSION: Int = 1
    const val HEADER_BYTES: Int = 22
    const val MAX_PAYLOAD_BYTES: Int = 16 * 1024
    const val MAX_PACKET_BYTES: Int = HEADER_BYTES + MAX_PAYLOAD_BYTES
    const val MAX_FOG_BATCH_COUNT: Int = 512
    const val MAX_STRING_LEN: Int = 128

    fun encode(packet: DeltaPacket): ByteArray {
        val payloadOut = ByteArrayOutputStream(256)
        DataOutputStream(payloadOut).use { dos ->
            when (val p = packet.payload) {
                is DeltaPayload.WorldHandshake -> {
                    require(packet.type == DeltaPacketType.WORLD_HANDSHAKE)
                    dos.writeLong(p.persistentWorldSeed)
                    dos.writeInt(p.worldGenVersion)
                    writeBoundedUtf(dos, p.blueprintShortHex)
                }
                is DeltaPayload.DoorDelta -> {
                    require(packet.type == DeltaPacketType.DOOR_DELTA)
                    writeBoundedUtf(dos, p.doorId)
                    dos.writeBoolean(p.locked)
                }
                is DeltaPayload.BreakerDelta -> {
                    require(packet.type == DeltaPacketType.BREAKER_DELTA)
                    writeBoundedUtf(dos, p.breakerId)
                    dos.writeBoolean(p.restored)
                }
                is DeltaPayload.FloodgateDelta -> {
                    require(packet.type == DeltaPacketType.FLOODGATE_DELTA)
                    writeBoundedUtf(dos, p.gateId)
                    dos.writeBoolean(p.open)
                }
                is DeltaPayload.BarrierDelta -> {
                    require(packet.type == DeltaPacketType.BARRIER_DELTA)
                    writeBoundedUtf(dos, p.barrierId)
                    dos.writeBoolean(p.unlocked)
                }
                is DeltaPayload.TransitCommit -> {
                    require(packet.type == DeltaPacketType.TRANSIT_COMMIT)
                    writeBoundedUtf(dos, p.stationId)
                    dos.writeInt(p.tierIndex)
                    dos.writeLong(p.expeditionSeed)
                    dos.writeInt(p.completedTransits)
                }
                is DeltaPayload.TierShift -> {
                    require(packet.type == DeltaPacketType.TIER_SHIFT)
                    dos.writeInt(p.fromTier)
                    dos.writeInt(p.toTier)
                    writeBoundedUtf(dos, p.verticalLinkId)
                }
                is DeltaPayload.Discovery -> {
                    require(packet.type == DeltaPacketType.DISCOVERY)
                    writeBoundedUtf(dos, p.kind)
                    writeBoundedUtf(dos, p.targetId)
                }
                is DeltaPayload.FogBatch -> {
                    require(packet.type == DeltaPacketType.FOG_BATCH)
                    require(p.chunkFlatIndices.size <= MAX_FOG_BATCH_COUNT) {
                        "FogBatch too large: ${p.chunkFlatIndices.size}"
                    }
                    dos.writeInt(p.chunkFlatIndices.size)
                    for (idx in p.chunkFlatIndices) dos.writeInt(idx)
                }
                is DeltaPayload.DeceptionState -> {
                    require(packet.type == DeltaPacketType.DECEPTION_STATE)
                    writeBoundedUtf(dos, p.deceptionId)
                    writeBoundedUtf(dos, p.typeName)
                    dos.writeBoolean(p.active)
                }
            }
        }
        val payload = payloadOut.toByteArray()
        require(payload.size <= MAX_PAYLOAD_BYTES) { "Payload exceeds $MAX_PAYLOAD_BYTES bytes" }

        val headerFieldsOut = ByteArrayOutputStream(14)
        DataOutputStream(headerFieldsOut).use { dos ->
            dos.writeByte(VERSION)
            dos.writeByte(packet.type.code)
            dos.writeLong(packet.seq)
            dos.writeInt(payload.size)
        }
        val headerFields = headerFieldsOut.toByteArray()
        val crc = CRC32()
        crc.update(headerFields)
        crc.update(payload)

        val out = ByteArrayOutputStream(HEADER_BYTES + payload.size)
        DataOutputStream(out).use { dos ->
            dos.write(MAGIC)
            dos.write(headerFields)
            dos.writeInt(crc.value.toInt())
            dos.write(payload)
        }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray, lastAcceptedSeq: Long = -1L): DeltaDecodeResult {
        if (bytes.size < HEADER_BYTES) return DeltaDecodeResult.Err("TRUNCATED")
        if (bytes.size > MAX_PACKET_BYTES) return DeltaDecodeResult.Err("OVERSIZED")
        for (i in 0 until 4) {
            if (bytes[i] != MAGIC[i]) return DeltaDecodeResult.Err("BAD_MAGIC")
        }
        return try {
            val h = DataInputStream(ByteArrayInputStream(bytes))
            h.skipBytes(4)
            val version = h.readUnsignedByte()
            if (version != VERSION) return DeltaDecodeResult.Err("UNSUPPORTED_VERSION:$version")
            val typeCode = h.readUnsignedByte()
            val packetType = DeltaPacketType.fromCode(typeCode)
                ?: return DeltaDecodeResult.Err("INVALID_PACKET_TYPE:$typeCode")
            val seq = h.readLong()
            if (seq < 0L) return DeltaDecodeResult.Err("NEGATIVE_SEQ")
            if (lastAcceptedSeq >= 0L && seq <= lastAcceptedSeq) {
                return DeltaDecodeResult.Err("OUT_OF_ORDER_OR_DUPLICATE_SEQ")
            }
            val payloadLen = h.readInt()
            if (payloadLen < 0 || payloadLen > MAX_PAYLOAD_BYTES || HEADER_BYTES + payloadLen != bytes.size) {
                return DeltaDecodeResult.Err("INVALID_LENGTH")
            }
            val expectedCrc = h.readInt()
            val crc = CRC32()
            crc.update(bytes, 4, 14)
            crc.update(bytes, HEADER_BYTES, payloadLen)
            if (crc.value.toInt() != expectedCrc) return DeltaDecodeResult.Err("CRC_MISMATCH")

            val p = DataInputStream(ByteArrayInputStream(bytes, HEADER_BYTES, payloadLen))
            val payload = when (packetType) {
                DeltaPacketType.WORLD_HANDSHAKE -> DeltaPayload.WorldHandshake(
                    persistentWorldSeed = p.readLong(),
                    worldGenVersion = p.readInt(),
                    blueprintShortHex = readBoundedUtf(p)
                )
                DeltaPacketType.DOOR_DELTA -> DeltaPayload.DoorDelta(readBoundedUtf(p), p.readBoolean())
                DeltaPacketType.BREAKER_DELTA -> DeltaPayload.BreakerDelta(readBoundedUtf(p), p.readBoolean())
                DeltaPacketType.FLOODGATE_DELTA -> DeltaPayload.FloodgateDelta(readBoundedUtf(p), p.readBoolean())
                DeltaPacketType.BARRIER_DELTA -> DeltaPayload.BarrierDelta(readBoundedUtf(p), p.readBoolean())
                DeltaPacketType.TRANSIT_COMMIT -> DeltaPayload.TransitCommit(
                    stationId = readBoundedUtf(p),
                    tierIndex = p.readInt().also { if (it !in 0..4) return DeltaDecodeResult.Err("INVALID_TIER") },
                    expeditionSeed = p.readLong(),
                    completedTransits = p.readInt().also { if (it < 0) return DeltaDecodeResult.Err("NEGATIVE_TRANSITS") }
                )
                DeltaPacketType.TIER_SHIFT -> DeltaPayload.TierShift(
                    fromTier = p.readInt().also { if (it !in 0..4) return DeltaDecodeResult.Err("INVALID_TIER") },
                    toTier = p.readInt().also { if (it !in 0..4) return DeltaDecodeResult.Err("INVALID_TIER") },
                    verticalLinkId = readBoundedUtf(p)
                )
                DeltaPacketType.DISCOVERY -> DeltaPayload.Discovery(readBoundedUtf(p), readBoundedUtf(p))
                DeltaPacketType.FOG_BATCH -> {
                    val count = p.readInt()
                    if (count < 0 || count > MAX_FOG_BATCH_COUNT) return DeltaDecodeResult.Err("OVERSIZED_FOG_BATCH")
                    if (p.available() != count * 4) return DeltaDecodeResult.Err("INVALID_LENGTH")
                    val arr = IntArray(count)
                    for (i in 0 until count) {
                        val idx = p.readInt()
                        if (idx !in 0 until 20_480) return DeltaDecodeResult.Err("INVALID_CHUNK_INDEX")
                        arr[i] = idx
                    }
                    DeltaPayload.FogBatch(arr)
                }
                DeltaPacketType.DECEPTION_STATE -> DeltaPayload.DeceptionState(
                    deceptionId = readBoundedUtf(p),
                    typeName = readBoundedUtf(p),
                    active = p.readBoolean()
                )
            }
            if (p.available() != 0) return DeltaDecodeResult.Err("TRAILING_BYTES")
            DeltaDecodeResult.Ok(DeltaPacket(seq, packetType, payload))
        } catch (_: Exception) {
            DeltaDecodeResult.Err("MALFORMED_PAYLOAD")
        }
    }

    private fun writeBoundedUtf(dos: DataOutputStream, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_STRING_LEN) { "String exceeds $MAX_STRING_LEN UTF-8 bytes" }
        dos.writeShort(bytes.size)
        dos.write(bytes)
    }

    private fun readBoundedUtf(dis: DataInputStream): String {
        val len = dis.readUnsignedShort()
        if (len > MAX_STRING_LEN) throw IllegalArgumentException("String length $len > $MAX_STRING_LEN")
        val buf = ByteArray(len)
        dis.readFully(buf)
        return String(buf, Charsets.UTF_8)
    }
}
