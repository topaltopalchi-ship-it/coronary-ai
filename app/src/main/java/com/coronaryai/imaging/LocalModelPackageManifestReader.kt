package com.coronaryai.imaging

import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/** Strict UTF-8 manifest reader. Parsing does not authenticate the publisher. */
object LocalModelPackageManifestReader {
    const val MAX_MANIFEST_BYTES = 64 * 1024
    private val REQUIRED_KEYS = setOf(
        "schemaVersion", "taskId", "modelId", "version", "artifactFileName",
        "sha256", "inputWidth", "inputHeight", "inputColorSpace",
        "inputNormalization", "outputShape", "outputLabels", "outputSemantics"
    )
    private val ROLE_KEY = "outputClassRoles"

    fun parse(bytes: ByteArray): LocalModelPackageContract {
        require(bytes.isNotEmpty() && bytes.size <= MAX_MANIFEST_BYTES) {
            "Manifest is empty or exceeds the size limit."
        }
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val source = decoder.decode(ByteBuffer.wrap(bytes)).toString()
        DuplicateKeyGuard(source).validate()
        val json = JSONObject(source)
        val keys = json.keys().asSequence().toSet()
        require(keys == REQUIRED_KEYS || keys == REQUIRED_KEYS + ROLE_KEY) {
            "Manifest fields do not match schema version 1."
        }
        fun string(key: String): String {
            val value = json.get(key)
            require(value is String) { "Manifest field '$key' must be a string." }
            return value
        }
        fun integer(key: String): Int {
            val value = json.get(key)
            require(value is Int) { "Manifest field '$key' must be an integer." }
            return value
        }
        val shapeJson = json.get("outputShape")
        require(shapeJson is JSONArray) { "Manifest outputShape must be an array." }
        val shape = (0 until shapeJson.length()).map {
            val value = shapeJson.get(it)
            require(value is Int) { "Manifest outputShape values must be integers." }
            value
        }
        val labelsJson = json.get("outputLabels")
        require(labelsJson is JSONArray) { "Manifest outputLabels must be an array." }
        val labels = (0 until labelsJson.length()).map {
            val value = labelsJson.get(it)
            require(value is String) { "Manifest outputLabels values must be strings." }
            value
        }
        val roles = if (json.has(ROLE_KEY)) {
            val rolesJson = json.get(ROLE_KEY)
            require(rolesJson is JSONArray) { "Manifest outputClassRoles must be an array." }
            (0 until rolesJson.length()).map {
                val value = rolesJson.get(it)
                require(value is String) { "Manifest outputClassRoles values must be strings." }
                value
            }
        } else emptyList()
        return LocalModelPackageContract(
            schemaVersion = integer("schemaVersion"),
            taskId = string("taskId"),
            modelId = string("modelId"),
            version = string("version"),
            artifactFileName = string("artifactFileName"),
            sha256 = string("sha256"),
            inputWidth = integer("inputWidth"),
            inputHeight = integer("inputHeight"),
            inputColorSpace = string("inputColorSpace"),
            inputNormalization = string("inputNormalization"),
            outputShape = shape,
            outputLabels = labels,
            outputSemantics = string("outputSemantics"),
            outputClassRoles = roles
        )
    }

    /** Rejects duplicate keys at every object depth before JSONObject can overwrite them. */
    private class DuplicateKeyGuard(private val source: String) {
        private var position = 0

        fun validate() {
            skipWhitespace()
            require(peek() == '{') { "Manifest root must be a JSON object." }
            parseObject()
            skipWhitespace()
            require(position == source.length) { "Unexpected content after manifest JSON." }
        }

        private fun parseObject() {
            expect('{')
            skipWhitespace()
            if (consume('}')) return
            val keys = mutableSetOf<String>()
            while (true) {
                skipWhitespace()
                val key = parseString()
                require(keys.add(key)) { "Manifest contains a duplicate JSON key." }
                skipWhitespace()
                expect(':')
                parseValue()
                skipWhitespace()
                if (consume('}')) return
                expect(',')
            }
        }

        private fun parseArray() {
            expect('[')
            skipWhitespace()
            if (consume(']')) return
            while (true) {
                parseValue()
                skipWhitespace()
                if (consume(']')) return
                expect(',')
            }
        }

        private fun parseValue() {
            skipWhitespace()
            when (peek()) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                else -> parsePrimitive()
            }
        }

        private fun parseString(): String {
            expect('"')
            val start = position
            while (position < source.length) {
                val char = source[position++]
                when {
                    char == '"' -> {
                        val raw = source.substring(start, position - 1)
                        return org.json.JSONTokener("\"$raw\"").nextValue() as String
                    }
                    char == '\\' -> {
                        require(position < source.length) { "Incomplete JSON string escape." }
                        val escape = source[position++]
                        if (escape == 'u') {
                            require(position + 4 <= source.length &&
                                source.substring(position, position + 4).all { it.digitToIntOrNull(16) != null }
                            ) { "Invalid JSON Unicode escape." }
                            position += 4
                        } else {
                            require(escape in "\"\\/bfnrt") { "Invalid JSON string escape." }
                        }
                    }
                    char.code < 0x20 -> throw IllegalArgumentException("Invalid control character in JSON string.")
                }
            }
            throw IllegalArgumentException("Unterminated JSON string.")
        }

        private fun parsePrimitive() {
            val start = position
            while (position < source.length &&
                !source[position].isWhitespace() && source[position] !in charArrayOf(',', ']', '}')
            ) position++
            val token = source.substring(start, position)
            val valid = token == "true" || token == "false" || token == "null" ||
                token.matches(Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?"))
            require(valid) { "Invalid JSON value in manifest." }
        }

        private fun skipWhitespace() {
            while (position < source.length && source[position].isWhitespace()) {
                position++
            }
        }

        private fun peek(): Char? = source.getOrNull(position)
        private fun consume(char: Char): Boolean {
            if (peek() != char) return false
            position++
            return true
        }
        private fun expect(char: Char) {
            require(consume(char)) { "Malformed JSON manifest." }
        }
    }
}
