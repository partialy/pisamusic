package cn.partialy.pm.network.gateway

import cn.partialy.pm.network.config.ConfigManager
import okhttp3.HttpUrl

internal object GatewaySignRuntime {
    private const val DEFAULT_GATEWAY_HOST = "gateway.partialy.cn"

    @Volatile
    private var runtimeStateProvider: (() -> ConfigManager.RuntimeBootstrapState)? = null

    fun bind(stateProvider: () -> ConfigManager.RuntimeBootstrapState) {
        runtimeStateProvider = stateProvider
    }

    fun snapshot(): ConfigManager.RuntimeBootstrapState? = runtimeStateProvider?.invoke()

    fun current(snapshot: ConfigManager.RuntimeBootstrapState? = snapshot()): GatewaySignConfig {
        val gatewaySign = snapshot?.gatewaySign
        return GatewaySignConfig(
            secret = gatewaySign?.secret.orEmpty(),
            asValue = gatewaySign?.asValue.orEmpty(),
        ).normalized()
    }

    fun shouldSign(
        url: HttpUrl,
        snapshot: ConfigManager.RuntimeBootstrapState? = snapshot(),
    ): Boolean {
        if (url.host.equals(DEFAULT_GATEWAY_HOST, ignoreCase = true)) return true
        val raw = url.toString()
        return snapshot?.gatewayEndpointPrefixes.orEmpty()
            .any { raw.startsWith(it, ignoreCase = true) }
    }
}

internal data class GatewaySignConfig(
    val secret: String,
    val asValue: String,
) {
    /** 空值交由 Native 层 libpm_crypto.so 自动使用内置默认兜底，避免 Kotlin 层持有明文密钥。 */
    fun normalized(): GatewaySignConfig =
        GatewaySignConfig(
            secret = secret.trim(),
            asValue = asValue.trim(),
        )
}
