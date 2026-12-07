package cn.partialy.pm.network.cache

internal class CacheHttpStatusException(val status: Int) : IllegalStateException("HTTP $status")
