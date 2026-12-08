package nl.wiebenieuwenhuis.tender.push

import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The device's side of Web Push (RFC 8291): a P-256 key pair and an auth secret per server, and
 * decrypting what Frigate encrypted for them ("aes128gcm", RFC 8188). As `WebPushDecryption` in
 * the iOS app.
 */
object WebPush {
    class Keys(val privateKey: ByteArray, val publicKey: ByteArray, val auth: ByteArray)

    /** A new key pair (PKCS#8 private key, uncompressed public point) and a 16-byte auth secret. */
    fun newKeys(): Keys {
        val generator = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val pair = generator.generateKeyPair()
        val auth = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return Keys(pair.private.encoded, point(pair.public as ECPublicKey), auth)
    }

    class Failure(message: String) : Exception(message)

    fun decrypt(body: ByteArray, keys: Keys): ByteArray {
        // Header: salt (16), record size (4), key id length (1), key id (the sender's public key).
        if (body.size <= 21) throw Failure("malformed")
        val salt = body.copyOfRange(0, 16)
        val recordSize = (0 until 4).fold(0) { acc, i -> (acc shl 8) or (body[16 + i].toInt() and 0xFF) }
        val idLength = body[20].toInt() and 0xFF
        if (idLength != 65 || body.size <= 21 + idLength + 16 || recordSize <= 17) throw Failure("malformed")
        val senderKey = body.copyOfRange(21, 21 + idLength)
        val records = body.copyOfRange(21 + idLength, body.size)

        val private = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(keys.privateKey))
        val shared = try {
            KeyAgreement.getInstance("ECDH").run {
                init(private)
                doPhase(publicKey(senderKey, private), true)
                generateSecret()
            }
        } catch (e: Exception) { throw Failure("key agreement") }

        // IKM = HKDF(auth, ECDH, "WebPush: info" 0 ua_public as_public)
        val ikm = hkdf(keys.auth, shared, "WebPush: info".toByteArray() + 0 + keys.publicKey + senderKey, 32)
        val prk = hmac(salt, ikm)
        val cek = expand(prk, "Content-Encoding: aes128gcm".toByteArray() + 0, 16)
        val baseNonce = expand(prk, "Content-Encoding: nonce".toByteArray() + 0, 12)

        val plain = java.io.ByteArrayOutputStream()
        var offset = 0
        var sequence = 0L
        while (offset < records.size) {
            val end = minOf(offset + recordSize, records.size)
            if (end - offset <= 16) throw Failure("malformed")
            val nonce = baseNonce.copyOf()
            for (i in 0 until 8) nonce[11 - i] = (nonce[11 - i].toInt() xor ((sequence shr (8 * i)) and 0xFF).toInt()).toByte()
            val chunk = try {
                Cipher.getInstance("AES/GCM/NoPadding").run {
                    init(Cipher.DECRYPT_MODE, SecretKeySpec(cek, "AES"), GCMParameterSpec(128, nonce))
                    doFinal(records, offset, end - offset)
                }
            } catch (e: Exception) { throw Failure("decrypt") }
            // Padding: zeros after a delimiter (2 in the last record, 1 before).
            var last = chunk.size - 1
            while (last >= 0 && chunk[last] == 0.toByte()) last--
            if (last < 0) throw Failure("malformed")
            val delimiter = chunk[last].toInt()
            if (delimiter != 1 && delimiter != 2) throw Failure("malformed")
            plain.write(chunk, 0, last)
            if (delimiter == 2) break
            offset = end
            sequence++
        }
        return plain.toByteArray()
    }

    private fun point(key: ECPublicKey): ByteArray {
        fun fixed(n: BigInteger): ByteArray {
            val b = n.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else it }
            return ByteArray(32 - b.size) + b
        }
        return byteArrayOf(4) + fixed(key.w.affineX) + fixed(key.w.affineY)
    }

    private fun publicKey(point: ByteArray, curveOf: PrivateKey): ECPublicKey {
        if (point.size != 65 || point[0] != 4.toByte()) throw Failure("malformed key")
        val x = BigInteger(1, point.copyOfRange(1, 33))
        val y = BigInteger(1, point.copyOfRange(33, 65))
        val spec = ECPublicKeySpec(ECPoint(x, y), (curveOf as ECPrivateKey).params)
        return KeyFactory.getInstance("EC").generatePublic(spec) as ECPublicKey
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

    private fun expand(prk: ByteArray, info: ByteArray, length: Int): ByteArray = hmac(prk, info + 1).copyOf(length)

    private fun hkdf(salt: ByteArray, ikm: ByteArray, info: ByteArray, length: Int) = expand(hmac(salt, ikm), info, length)
}
