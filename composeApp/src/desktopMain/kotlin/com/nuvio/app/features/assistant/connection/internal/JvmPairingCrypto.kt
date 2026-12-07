package com.nuvio.app.features.assistant.connection.internal

import com.nuvio.app.features.assistant.api.PairingCrypto
import com.nuvio.app.features.assistant.api.PairingKeyPair
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Desktop's [PairingCrypto] (PAIRING_CONTRACT §3) on the JDK's own providers: P-256 key pairs and ECDH from SunEC,
 * AES/GCM/NoPadding and HmacSHA256 from SunJCE, randomness from [SecureRandom]. Nothing here implements a
 * primitive; HKDF and the envelope are shared code on top.
 *
 * One exception, test support only: [importKeyPair] must show the public point of a fixed scalar for the golden
 * vector, and the JCA cannot derive a public key from a private one, so that point comes from a small affine
 * double-and-add over the curve's published parameters (read from the JCA, not typed in). Production never calls
 * it: every real key pair comes from [generateKeyPair].
 */
internal class JvmPairingCrypto(private val random: SecureRandom = SecureRandom()) : PairingCrypto {
    private val params: ECParameterSpec = AlgorithmParameters.getInstance("EC").run {
        init(ECGenParameterSpec("secp256r1"))
        getParameterSpec(ECParameterSpec::class.java)
    }
    private val keyFactory = KeyFactory.getInstance("EC")

    override fun generateKeyPair(): PairingKeyPair {
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec("secp256r1"), random)
        val pair = gen.generateKeyPair()
        return PairingKeyPair(encodePoint((pair.public as ECPublicKey).w), pair.private as ECPrivateKey)
    }

    override fun importKeyPair(privateScalar: ByteArray): PairingKeyPair {
        require(privateScalar.size == 32) { "P-256 scalar is 32 bytes" }
        val s = BigInteger(1, privateScalar)
        val priv = keyFactory.generatePrivate(ECPrivateKeySpec(s, params)) as ECPrivateKey
        return PairingKeyPair(encodePoint(multiply(s)), priv)
    }

    override fun agree(own: PairingKeyPair, peerPublicKey: ByteArray): ByteArray? {
        val peer = decodePoint(peerPublicKey) ?: return null
        return try {
            val pub = keyFactory.generatePublic(ECPublicKeySpec(peer, params))
            KeyAgreement.getInstance("ECDH").run {
                init(own.handle as ECPrivateKey)
                doPhase(pub, true)
                generateSecret().let { if (it.size == 32) it else ByteArray(32 - it.size) + it }
            }
        } catch (_: Exception) {
            null // not on the curve, wrong shape: never throw for bad peer input
        }
    }

    override fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
        // An empty key is legal in HKDF; SecretKeySpec refuses it, so a zero block (RFC 2104: same MAC) stands in.
        init(SecretKeySpec(if (key.isEmpty()) ByteArray(32) else key, "HmacSHA256"))
        doFinal(data)
    }

    override fun aesGcmSeal(key: ByteArray, nonce: ByteArray, aad: ByteArray, plaintext: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD(aad)
            doFinal(plaintext)
        }

    override fun aesGcmOpen(key: ByteArray, nonce: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray? = try {
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD(aad)
            doFinal(sealed)
        }
    } catch (_: AEADBadTagException) {
        null
    }

    override fun randomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

    private fun encodePoint(p: ECPoint): ByteArray = byteArrayOf(0x04) + fixed32(p.affineX) + fixed32(p.affineY)

    private fun decodePoint(b: ByteArray): ECPoint? =
        if (b.size != 65 || b[0] != 0x04.toByte()) null
        else ECPoint(BigInteger(1, b.copyOfRange(1, 33)), BigInteger(1, b.copyOfRange(33, 65)))

    private fun fixed32(v: BigInteger): ByteArray {
        val raw = v.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else it }
        return ByteArray(32 - raw.size) + raw
    }

    // --- test support: public point of a known scalar (affine double-and-add, a = -3) ---

    private fun multiply(k: BigInteger): ECPoint {
        var result: ECPoint = ECPoint.POINT_INFINITY
        var addend = params.generator
        for (i in 0 until k.bitLength()) {
            if (k.testBit(i)) result = add(result, addend)
            addend = add(addend, addend)
        }
        return result
    }

    private fun add(p: ECPoint, q: ECPoint): ECPoint {
        if (p == ECPoint.POINT_INFINITY) return q
        if (q == ECPoint.POINT_INFINITY) return p
        val mod = (params.curve.field as java.security.spec.ECFieldFp).p
        val lambda = if (p.affineX == q.affineX) {
            if ((p.affineY + q.affineY).mod(mod).signum() == 0) return ECPoint.POINT_INFINITY
            (p.affineX.pow(2).multiply(BigInteger.valueOf(3)).add(params.curve.a))
                .multiply(p.affineY.shiftLeft(1).modInverse(mod)).mod(mod)
        } else {
            (q.affineY - p.affineY).multiply((q.affineX - p.affineX).mod(mod).modInverse(mod)).mod(mod)
        }
        val x = (lambda.pow(2) - p.affineX - q.affineX).mod(mod)
        val y = (lambda.multiply(p.affineX - x) - p.affineY).mod(mod)
        return ECPoint(x, y)
    }
}
