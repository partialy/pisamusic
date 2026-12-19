package cn.partialy.pm.customsource.resolver
import cn.partialy.pm.customsource.model.CustomSourceRegistry
import cn.partialy.pm.customsource.model.ProviderMode
import cn.partialy.pm.customsource.model.ResourcePurpose
import cn.partialy.pm.customsource.model.modeFor
sealed interface ResourceCandidate {
    data object Builtin : ResourceCandidate
    data class Custom(val id: String, val sha256: String) : ResourceCandidate
}
object CustomSourceCandidatePlanner {
    fun plan(registry: CustomSourceRegistry, source: String?, quality: String?, authorized: Boolean, purpose: ResourcePurpose = ResourcePurpose.PLAY): List<ResourceCandidate> {
        val builtin = listOf(ResourceCandidate.Builtin)
        if (!registry.enabled || registry.modeFor(purpose) == ProviderMode.builtin || source == null) return builtin
        if (!authorized) return if (registry.modeFor(purpose) == ProviderMode.custom_only) emptyList() else builtin
        val custom = registry.scripts.filter { row ->
            row.enabled && row.capabilities.any { it.source == source && quality != null && quality in it.qualities }
        }.sortedWith(compareBy({it.priority},{it.id})).map { ResourceCandidate.Custom(it.id, it.sha256) }
        return when(registry.modeFor(purpose)) {
            ProviderMode.builtin -> builtin
            ProviderMode.custom_first -> custom + builtin
            ProviderMode.builtin_first -> builtin + custom
            ProviderMode.custom_only -> custom
        }
    }
    val terminalErrors = setOf("ACCESS_DENIED", "AUTHORIZATION_REQUIRED", "QUOTA_EXHAUSTED", "CANCELLED")
}
