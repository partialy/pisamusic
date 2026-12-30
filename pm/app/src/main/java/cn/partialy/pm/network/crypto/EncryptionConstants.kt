package cn.partialy.pm.network.crypto

internal object EncryptionConstants {
    const val ENC_VER: String = "2"
    const val PLATFORM_ANDROID: String = "android"
    const val HEADER_RANDOM: String = "x-pm-random"
    const val HEADER_VER: String = "x-pm-enc-ver"
    const val HEADER_PLATFORM: String = "x-pm-enc-platform"
    const val HEADER_TS: String = "x-pm-ts"
    const val HEADER_NONCE: String = "x-pm-nonce"
    const val HEADER_SIGN: String = "x-pm-sign"
    const val HEADER_SERVER_TIME: String = "x-pm-server-time"
    const val RANDOM_BYTES: Int = 64
    const val NONCE_BYTES: Int = 16
    const val EMPTY_SHA256_HEX: String =
        "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
}
