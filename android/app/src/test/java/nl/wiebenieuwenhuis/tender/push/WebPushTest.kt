package nl.wiebenieuwenhuis.tender.push

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.interfaces.ECPrivateKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPrivateKeySpec
import java.util.Base64

class WebPushTest {
    private fun b64u(s: String): ByteArray = Base64.getUrlDecoder().decode(s)

    /** The example in RFC 8291, appendix A. */
    @Test fun decryptsTheRfcExample() {
        val params = (KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
            .generateKeyPair().private as ECPrivateKey).params
        val private = KeyFactory.getInstance("EC")
            .generatePrivate(ECPrivateKeySpec(BigInteger(1, b64u("q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94")), params))
        val keys = WebPush.Keys(private.encoded,
            b64u("BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4"),
            b64u("BTBZMqHH6r4Tts7J_aSIgg"))
        val body = b64u("DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN")
        assertEquals("When I grow up, I want to be a watermelon", WebPush.decrypt(body, keys).decodeToString())
    }

    @Test fun newKeysHaveAnUncompressedPointAndAuth() {
        val keys = WebPush.newKeys()
        assertEquals(65, keys.publicKey.size)
        assertEquals(4.toByte(), keys.publicKey[0])
        assertEquals(16, keys.auth.size)
        assertArrayEquals(keys.privateKey, KeyFactory.getInstance("EC").generatePrivate(java.security.spec.PKCS8EncodedKeySpec(keys.privateKey)).encoded)
    }
}
