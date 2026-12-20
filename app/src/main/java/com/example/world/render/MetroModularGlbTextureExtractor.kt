package com.example.world.render

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin glTF 2.0 embedded JPEG extractor for `models/metro_floor_wall.glb`.
 *
 * Resolves embedded `baseColorTexture` and `normalTexture` byte ranges strictly by
 * glTF material NAME (never by hardcoded image index) and intentionally skips
 * `metallicRoughnessTexture` (which carries glossy baked roughness: 0.27 floor, 0.165 wall)
 * so Filament renders matte/satin worn metro stone via clean `MaterialBuilder` PBR shaders
 * matching our exact 3-stream VertexBuffer layout (no `UbershaderProvider` `COLOR_0`/`UV1` mismatch).
 *
 * Zero `android.*`, `org.json.*`, or Filament dependencies so JVM unit tests verify extraction directly.
 */
data class ExtractedGlbMaterialTextures(
    val materialName: String,
    val baseColorJpeg: ByteArray,
    val normalJpeg: ByteArray?
)

object MetroModularGlbTextureExtractor {
    private const val GLB_MAGIC = 0x46546C67 // "glTF"
    private const val GLB_VERSION = 2
    private const val CHUNK_JSON = 0x4E4F534A // "JSON"
    private const val CHUNK_BIN = 0x004E4942  // "BIN\0"

    fun extractByMaterialName(
        glbBuffer: ByteBuffer,
        materialName: String
    ): ExtractedGlbMaterialTextures {
        val dup = glbBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        dup.clear()
        require(dup.remaining() >= 20) { "GLB too small (${dup.remaining()} B)" }
        val magic = dup.int
        require(magic == GLB_MAGIC) { "Invalid GLB magic: 0x${magic.toString(16)}" }
        val version = dup.int
        require(version == GLB_VERSION) { "Unsupported glTF version: $version" }
        val totalLength = dup.int
        require(totalLength <= dup.capacity()) { "GLB length $totalLength exceeds buffer ${dup.capacity()}" }

        var jsonText: String? = null
        var binOffset = -1
        var binLength = 0
        var offset = 12
        while (offset + 8 <= totalLength) {
            dup.position(offset)
            val chunkLen = dup.int
            val chunkType = dup.int
            val chunkDataStart = offset + 8
            require(chunkLen >= 0 && chunkDataStart + chunkLen <= totalLength) {
                "Corrupt GLB chunk at offset $offset len=$chunkLen"
            }
            when (chunkType) {
                CHUNK_JSON -> {
                    val bytes = ByteArray(chunkLen)
                    dup.position(chunkDataStart)
                    dup.get(bytes)
                    jsonText = String(bytes, Charsets.UTF_8)
                }
                CHUNK_BIN -> {
                    binOffset = chunkDataStart
                    binLength = chunkLen
                }
            }
            offset = chunkDataStart + chunkLen
        }

        val json = jsonText ?: error("GLB missing JSON chunk")
        require(binOffset >= 0 && binLength > 0) { "GLB missing BIN chunk" }

        val root = MiniJson.parse(json) as? Map<*, *> ?: error("GLB JSON root must be object")
        val materials = root["materials"] as? List<*> ?: error("GLB missing materials[]")
        val textures = root["textures"] as? List<*> ?: error("GLB missing textures[]")
        val images = root["images"] as? List<*> ?: error("GLB missing images[]")
        val bufferViews = root["bufferViews"] as? List<*> ?: error("GLB missing bufferViews[]")

        val matObj = materials
            .mapNotNull { it as? Map<*, *> }
            .firstOrNull { (it["name"] as? String) == materialName }
            ?: error("Material '$materialName' not found by name in GLB")

        fun readImageBytesForTextureIndex(texIndex: Int): ByteArray {
            val tex = textures.getOrNull(texIndex) as? Map<*, *>
                ?: error("Texture index $texIndex out of bounds")
            val srcIdx = (tex["source"] as? Number)?.toInt()
                ?: error("Texture $texIndex missing source image index")
            val img = images.getOrNull(srcIdx) as? Map<*, *>
                ?: error("Image index $srcIdx out of bounds")
            val bvIdx = (img["bufferView"] as? Number)?.toInt()
                ?: error("Image $srcIdx missing bufferView")
            val bv = bufferViews.getOrNull(bvIdx) as? Map<*, *>
                ?: error("BufferView index $bvIdx out of bounds")
            val bvOffset = (bv["byteOffset"] as? Number)?.toInt() ?: 0
            val bvLen = (bv["byteLength"] as? Number)?.toInt()
                ?: error("BufferView $bvIdx missing byteLength")
            require(bvOffset >= 0 && bvLen > 0 && bvOffset + bvLen <= binLength) {
                "BufferView $bvIdx range [$bvOffset, ${bvOffset + bvLen}) outside BIN ($binLength B)"
            }
            val out = ByteArray(bvLen)
            dup.position(binOffset + bvOffset)
            dup.get(out)
            return out
        }

        val pbr = matObj["pbrMetallicRoughness"] as? Map<*, *>
            ?: error("Material '$materialName' missing pbrMetallicRoughness")
        val baseTexMap = pbr["baseColorTexture"] as? Map<*, *>
            ?: error("Material '$materialName' missing baseColorTexture")
        val baseTexIdx = (baseTexMap["index"] as? Number)?.toInt()
            ?: error("Material '$materialName' baseColorTexture missing index")
        val baseBytes = readImageBytesForTextureIndex(baseTexIdx)

        val normalTexIdx = ((matObj["normalTexture"] as? Map<*, *>)?.get("index") as? Number)?.toInt()
        val normalBytes = normalTexIdx?.let { readImageBytesForTextureIndex(it) }

        return ExtractedGlbMaterialTextures(
            materialName = materialName,
            baseColorJpeg = baseBytes,
            normalJpeg = normalBytes
        )
    }

    /** Minimal zero-dependency RFC-8259 JSON parser supporting objects, arrays, strings, numbers, booleans, null. */
    private class MiniJson private constructor(private val src: String) {
        private var pos = 0

        private fun skipWs() {
            while (pos < src.length && src[pos] <= ' ') pos++
        }

        private fun parseValue(): Any? {
            skipWs()
            if (pos >= src.length) error("Unexpected end of JSON")
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                else -> parseNumber()
            }
        }

        private fun expect(lit: String) {
            require(src.startsWith(lit, pos)) { "Expected '$lit' at $pos" }
            pos += lit.length
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                val key = parseString()
                skipWs()
                require(pos < src.length && src[pos] == ':') { "Expected ':' at $pos" }
                pos++
                map[key] = parseValue()
                skipWs()
                when (src.getOrNull(pos)) {
                    ',' -> pos++
                    '}' -> { pos++; return map }
                    else -> error("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWs()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWs()
                when (src.getOrNull(pos)) {
                    ',' -> pos++
                    ']' -> { pos++; return list }
                    else -> error("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseString(): String {
            require(src[pos] == '"') { "Expected '\"' at $pos" }
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    val esc = src[pos++]
                    when (esc) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            val hex = src.substring(pos, pos + 4)
                            sb.append(hex.toInt(16).toChar())
                            pos += 4
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(c)
                }
            }
            error("Unterminated JSON string")
        }

        private fun parseNumber(): Double {
            val start = pos
            if (src[pos] == '-') pos++
            while (pos < src.length && src[pos].isDigit()) pos++
            if (pos < src.length && src[pos] == '.') {
                pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            return src.substring(start, pos).toDouble()
        }

        companion object {
            fun parse(src: String): Any? = MiniJson(src).parseValue()
        }
    }
}
