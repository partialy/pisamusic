
package cn.partialy.pm.utils

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/** 每个安装生成独立 P-256 密钥；私钥不写入 SharedPreferences 或备份。 */
object DeviceIdentityKey {
    private const val PREFIX = "pisa_device_identity_v1_"
    @Synchronized
    private fun keyStore(installationId: String): KeyStore {
        val alias = PREFIX + installationId
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(alias)) {
            val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
            generator.initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build())
            generator.generateKeyPair()
        }
        return store
    }
    fun publicKey(installationId: String): String =
        Base64.encodeToString(keyStore(installationId).getCertificate(PREFIX+installationId).publicKey.encoded, Base64.NO_WRAP)

    fun sign(installationId: String, challenge: String): String {
        val privateKey = keyStore(installationId).getKey(PREFIX+installationId, null) as java.security.PrivateKey
        val signature = Signature.getInstance("SHA256withECDSA").apply {
            initSign(privateKey)
            update(("pisa-device-proof-v1\n"+challenge).toByteArray(Charsets.UTF_8))
        }.sign()
        return Base64.encodeToString(signature, Base64.NO_WRAP)
    }
}
