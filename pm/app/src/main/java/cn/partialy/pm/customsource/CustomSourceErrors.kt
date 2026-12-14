package cn.partialy.pm.customsource

/** Display only known codes and bounded categories across the isolated runtime boundary. */
internal object CustomSourceErrors {
    private val messages = mapOf(
        "ISOLATED_RUNTIME_PENDING" to "隔离运行服务尚未接入",
        "TEST_RUNTIME_PENDING" to "隔离运行服务尚未支持音源测试",
        "SCRIPT_TOO_LARGE" to "脚本体积超过 5 MB 限制",
        "SCRIPT_LIMIT" to "已达到自定义音源数量上限（50 个）",
        "DUPLICATE_SCRIPT" to "已存在内容完全相同的脚本",
        "SCRIPT_NOT_FOUND" to "未找到该音源，可能已被删除",
        "SCRIPT_INTEGRITY" to "脚本文件校验失败，本地文件可能已损坏",
        "INVALID_SCRIPT_IDENTITY" to "脚本版本标识无效",
        "NO_UPDATE_URL" to "该音源未记录 HTTPS 导入地址",
        "NO_PREVIOUS_VERSION" to "没有可回滚的上一版本",
        "IMPORT_BUSY" to "已有导入或校验任务正在进行",
        "IMPORT_EXPIRED" to "预览已过期，请重新选择文件或拉取链接",
        "IMPORT_STALE" to "音源列表已变化，请重新预览",
        "IMPORT_HTTP_ERROR" to "远程脚本下载失败，响应状态或内容无效",
        "INVALID_METADATA" to "脚本缺少有效的 LX 元数据（如 @name）",
        "NOT_INITIALIZED" to "脚本未发送 LX inited 初始化事件",
        "INVALID_CAPABILITY" to "LX 初始化事件的能力声明格式无效",
        "NO_SUPPORTED_CAPABILITY" to "脚本未声明受支持的 musicUrl 音源和音质",
        "SOURCE_UNSUPPORTED" to "脚本不支持当前音源或音质",
        "QUALITY_UNSUPPORTED" to "脚本不支持所选音质",
        "SCRIPT_TIMEOUT" to "脚本初始化或执行超时",
        "SCRIPT_RUNTIME_ERROR" to "脚本执行异常，未返回可识别的错误类型",
        "SCRIPT_SYNTAX_ERROR" to "JavaScript 语法错误",
        "SCRIPT_REFERENCE_ERROR" to "JavaScript 引用了未定义的变量或接口",
        "SCRIPT_TYPE_ERROR" to "JavaScript 对象类型或函数调用不兼容",
        "SCRIPT_RANGE_ERROR" to "JavaScript 参数范围或调用栈超限",
        "SCRIPT_INTERNAL_ERROR" to "JavaScript 引擎内部错误（如内存或栈超限）",
        "SCRIPT_NATIVE_ERROR" to "QuickJS 原生运行异常",
        "RUNTIME_START_FAILED" to "无法启动隔离运行服务",
        "RUNTIME_EXITED" to "隔离运行进程已退出或连接断开",
        "RUNTIME_BUSY" to "隔离运行服务繁忙",
        "INVALID_RUNTIME_REPLY" to "隔离运行服务返回了无效结果",
        "BRIDGE_UNAVAILABLE" to "脚本调用了不可用的宿主桥接接口",
        "SECURITY_VIOLATION" to "安全策略拦截：目标地址或运行身份不符合要求",
        "HOST_ACCESS_DENIED" to "脚本尝试访问未授权的宿主接口",
        "PRIVATE_HOST_BLOCKED" to "已拦截本地或内网地址",
        "LOOPBACK" to "已拦截本地回环地址",
        "REDIRECT_BLOCKED" to "已拦截不安全的重定向",
        "INVALID_IMPORT_URL" to "导入链接无效",
        "HTTPS_REQUIRED" to "仅支持 HTTPS 链接导入",
        "INVALID_URL" to "链接格式、协议或凭据不符合要求",
        "HTTP_NETWORK_ERROR" to "脚本网络请求失败",
        "HTTP_TIMEOUT" to "脚本 HTTP 请求超时",
        "IMPORT_TIMEOUT" to "远程脚本下载超时（30 秒）",
        "HTTP_BUSY" to "脚本网络请求数量或并发超限",
        "INVALID_METHOD" to "脚本使用了不支持的 HTTP 请求方法",
        "INVALID_HEADERS" to "脚本请求头不符合安全限制",
        "INVALID_BODY" to "脚本请求体格式或大小无效",
        "RESPONSE_TOO_LARGE" to "远程响应超过允许的大小",
        "UNSUPPORTED_ENCODING" to "远程响应使用了不支持的内容编码",
        "INVALID_ENCODING" to "脚本或数据编码无效",
        "INVALID_BYTES" to "脚本二进制数据无效",
        "INVALID_STRING" to "脚本字符串参数无效",
        "INVALID_KEY" to "脚本加密密钥格式无效",
        "TOOL_LIMIT" to "脚本工具调用超过限制",
        "UNSUPPORTED_TOOL" to "脚本调用了尚不支持的 LX 工具",
        "TIMER_LIMIT" to "脚本定时器数量超过限制",
        "INVALID_TIMER" to "脚本定时器参数无效",
        "INVALID_EVENT" to "脚本发送的 LX 事件格式无效",
        "INVALID_REQUEST" to "脚本请求参数无效",
        "INVALID_PRELOAD" to "LX 运行预加载脚本无效",
        "PAYLOAD_LIMIT" to "隔离进程通信数据超过限制",
        "SHARED_MEMORY_PROTECT" to "隔离进程共享内存保护失败",
        "INVALID_MEDIA_URL" to "脚本未返回有效的媒体链接",
        "INVALID_MEDIA_RESPONSE" to "媒体响应格式或长度无效",
        "MEDIA_UNAVAILABLE" to "媒体流无法读取",
        "PREMATURE_EOF" to "媒体数据提前结束",
        "INVALID_ORDER" to "排序参数无效，请刷新列表",
        "INVALID_MODE" to "取链策略无效",
        "ONLY_JS_FILE" to "仅支持选择 .js 脚本文件",
        "CIRCUIT_OPEN" to "音源连续失败，暂时停止调用",
        "CANCELLED" to "操作已取消",
        "ACCESS_DENIED" to "当前账号或音源权限不允许此操作",
        "AUTHORIZATION_REQUIRED" to "当前操作需要有效授权",
        "METADATA_INCOMPLETE" to "歌曲元数据不完整，无法构造 LX 请求",
        "ROUTE_CHANGED" to "音源配置或版本已变化",
        "NO_RESOURCE" to "未找到可用的媒体资源"
    )

    private fun causes(error: Throwable) = generateSequence(error) { it.cause?.takeUnless { c -> c === it } }.take(12).toList()
    private val httpStatus = Regex("^IMPORT_HTTP_ERROR:([1-5][0-9]{2})$")
    private val jsKinds = mapOf(
        "SyntaxError" to "SCRIPT_SYNTAX_ERROR",
        "ReferenceError" to "SCRIPT_REFERENCE_ERROR",
        "TypeError" to "SCRIPT_TYPE_ERROR",
        "RangeError" to "SCRIPT_RANGE_ERROR",
        "InternalError" to "SCRIPT_INTERNAL_ERROR"
    )
    fun runtimeCode(error: Throwable): String {
        val chain = causes(error)
        chain.firstNotNullOfOrNull { it.message?.trim()?.takeIf(messages::containsKey) }?.let { return it }
        for (cause in chain) {
            val message = cause.message.orEmpty().trim()
            jsKinds.entries.firstOrNull { (kind, _) -> message.startsWith("$kind:") || message.startsWith("$kind ") }?.let { return it.value }
        }
        return if (chain.any { it.javaClass.simpleName.startsWith("QuickJs") }) "SCRIPT_NATIVE_ERROR" else "SCRIPT_RUNTIME_ERROR"
    }

    fun describe(error: Throwable): String {
        val chain = causes(error)
        for (cause in chain) {
            val message = cause.message.orEmpty().trim()
            httpStatus.matchEntire(message)?.let { return "远程脚本下载失败（HTTP ${it.groupValues[1]}）\n错误码：IMPORT_HTTP_ERROR" }
            messages[message]?.let { return "$it\n错误码：$message" }
        }
        val reason = when {
            chain.any { it is java.nio.charset.CharacterCodingException } -> "脚本文件编码无效，仅支持 UTF-8"
            chain.any { it is java.net.SocketTimeoutException } -> "网络连接或读取超时"
            chain.any { it is java.net.UnknownHostException } -> "无法解析目标域名"
            chain.any { it is javax.net.ssl.SSLException } -> "HTTPS 证书或 TLS 握手校验失败"
            chain.any { it is java.net.ConnectException } -> "无法连接远程服务器"
            chain.any { it is java.io.FileNotFoundException } -> "无法打开文件或文件已不存在"
            chain.any { it is SecurityException } -> "访问权限不足"
            chain.any { it is java.io.IOException } -> "文件或网络读写失败"
            else -> null
        }
        if (reason != null) return "$reason\n异常类型：${chain.last().javaClass.simpleName}"
        val code = runtimeCode(error)
        if (code != "SCRIPT_RUNTIME_ERROR") return "${messages[code]}\n错误码：$code"
        // Never echo arbitrary script text, URLs, cookies, or stack traces.
        return "发生未识别的异常\n异常类型：${chain.last().javaClass.simpleName.ifBlank { "Throwable" }}"
    }
}
