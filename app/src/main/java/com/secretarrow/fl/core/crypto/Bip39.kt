package com.secretarrow.fl.core.crypto

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * BIP39 mnemonic generation and validation (English wordlist).
 *
 * 12 words = 128 bits of entropy, 24 words = 256 bits; the checksum is the
 * first entropy/32 bits of SHA-256(entropy). The Substrate seed derivation
 * that consumes the entropy lives in [WalletKeys].
 */
object Bip39 {
    private val SECURE_RANDOM = SecureRandom()

    /** Generates a BIP39 mnemonic with 12 or 24 words (English wordlist). */
    fun generate(words: Int): String {
        val entropySize =
            when (words) {
                12 -> 16
                24 -> 32
                else -> throw IllegalArgumentException("mnemonic length must be 12 or 24 words, got $words")
            }
        val entropy = ByteArray(entropySize)
        SECURE_RANDOM.nextBytes(entropy)
        return entropyToPhrase(entropy)
    }

    /** Returns true when the mnemonic is a valid BIP39 phrase. */
    fun verify(mnemonic: String): Boolean =
        try {
            toEntropy(mnemonic)
            true
        } catch (_: IllegalArgumentException) {
            false
        }

    /** Mnemonic → entropy (validated). Throws on any invalid word/checksum. */
    fun toEntropy(mnemonic: String): ByteArray {
        val normalized = normalize(mnemonic)
        require(normalized.isNotEmpty()) { "mnemonic must not be empty" }
        val wordCount = normalized.size
        require(wordCount in setOf(12, 15, 18, 21, 24)) {
            "mnemonic must be 12, 15, 18, 21 or 24 words, got $wordCount"
        }
        val totalBits = wordCount * 11
        var combined = BigInteger.ZERO
        for (word in normalized) {
            val index = Bip39Wordlist.WORDS.indexOf(word)
            require(index >= 0) { "word not in the BIP39 English wordlist" }
            combined = combined.shiftLeft(11).add(BigInteger.valueOf(index.toLong()))
        }
        // combined holds totalBits significant bits (leading zeros included)
        val all = ByteArray((totalBits + 7) / 8)
        val raw = combined.toByteArray()
        val payload = if (raw.size > 1 && raw[0].toInt() == 0) raw.copyOfRange(1, raw.size) else raw
        require(payload.size <= all.size) { "mnemonic encoding overflow" }
        payload.copyInto(all, all.size - payload.size)

        // totalBits = wordCount * 11 splits into entropy (32/33 of the bits)
        // and the checksum (the remaining wordCount/3 bits).
        val entropyBits = totalBits * 32 / 33
        val entropySize = entropyBits / 8
        val entropy = all.copyOfRange(0, entropySize)
        val checksumStart = entropySize
        val checksumBits = totalBits - entropyBits
        val expected = checksumBitsOf(entropy, checksumBits)
        var ok = true
        for (i in 0 until checksumBits) {
            val bit = 7 - i % 8
            val a = (all[checksumStart + i / 8].toInt() shr bit) and 1
            val e = (expected[i / 8].toInt() shr bit) and 1
            if (a != e) {
                ok = false
                break
            }
        }
        require(ok) { "invalid BIP39 checksum" }
        return entropy
    }

    /** Entropy → mnemonic phrase (space separated). */
    fun entropyToPhrase(entropy: ByteArray): String = entropyToWords(entropy).joinToString(" ")

    /** Entropy → word list. */
    fun entropyToWords(entropy: ByteArray): List<String> {
        require(entropy.size in setOf(16, 20, 24, 28, 32)) {
            "entropy must be 128/160/192/224/256 bits, got ${entropy.size} bytes"
        }
        val checksumBits = entropy.size * 8 / 32
        val hash = MessageDigest.getInstance("SHA-256").digest(entropy)
        val totalBits = entropy.size * 8 + checksumBits
        var combined = BigInteger(1, entropy).shiftLeft(checksumBits)
        for (i in 0 until checksumBits) {
            val bit = 7 - i % 8
            if ((hash[i / 8].toInt() shr bit) and 1 == 1) {
                // checksum bit i occupies position (checksumBits - 1 - i) of the
                // last word's 11 bits (words are packed MSB-first).
                combined = combined.setBit(checksumBits - 1 - i)
            }
        }
        val words = mutableListOf<String>()
        for (i in totalBits / 11 - 1 downTo 0) {
            val index = combined.shiftRight(i * 11).and(BigInteger.valueOf(2047)).toInt()
            words.add(Bip39Wordlist.WORDS[index])
        }
        return words
    }

    /** First [bits] bits of SHA-256(entropy), packed into a byte array. */
    private fun checksumBitsOf(
        entropy: ByteArray,
        bits: Int,
    ): ByteArray {
        val hash = MessageDigest.getInstance("SHA-256").digest(entropy)
        val out = ByteArray((bits + 7) / 8)
        for (i in 0 until bits) {
            val bit = 7 - i % 8
            if ((hash[i / 8].toInt() shr bit) and 1 == 1) {
                out[i / 8] = (out[i / 8].toInt() or (1 shl bit)).toByte()
            }
        }
        return out
    }

    /** Trims and collapses all whitespace between words. */
    fun normalize(mnemonic: String): List<String> = mnemonic.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
}
