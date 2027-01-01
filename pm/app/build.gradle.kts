import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "cn.partialy.pm"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    sourceSets.getByName("main").assets.srcDir(rootProject.file("../shared/custom-source/protocol"))

    defaultConfig {
        applicationId = "cn.partialy.pm"
        minSdk = 29
        targetSdk = 35
        versionCode = 591
        versionName = "3.9.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    ndkVersion = "27.1.12297006"

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    val releaseStoreFilePath = System.getenv("PM_RELEASE_STORE_FILE")?.trim().orEmpty()
    val releaseStorePassword = System.getenv("PM_RELEASE_STORE_PASSWORD").orEmpty()
    val releaseKeyAlias = System.getenv("PM_RELEASE_KEY_ALIAS")?.trim().orEmpty()
    val releaseKeyPassword = System.getenv("PM_RELEASE_KEY_PASSWORD").orEmpty()
    val hasReleaseSigning = releaseStoreFilePath.isNotEmpty() &&
        file(releaseStoreFilePath).isFile &&
        releaseStorePassword.isNotEmpty() &&
        releaseKeyAlias.isNotEmpty() &&
        releaseKeyPassword.isNotEmpty()

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseStoreFilePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            val releasePepperHex = providers.environmentVariable("PM_ENC_V2_PEPPER_HEX").orNull?.trim().orEmpty()
            externalNativeBuild {
                cmake {
                    arguments(
                        "-DPM_ENC_V2_USE_DEV_PEPPER:BOOL=OFF",
                        "-DPM_ENC_V2_PEPPER_HEX:STRING=$releasePepperHex",
                    )
                }
            }
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            buildConfigField("String", "SYSTEM_SERVICE_BASE_URL", "\"https://pm.hs.partialy.cn/\"")
            ndk {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        
        debug {
            externalNativeBuild {
                cmake {
                    arguments("-DPM_ENC_V2_USE_DEV_PEPPER:BOOL=ON")
                }
            }
            applicationIdSuffix = ".debug"
            isMinifyEnabled = false
            // isShrinkResources = true
            isCrunchPngs = false
            isJniDebuggable = false
            isPseudoLocalesEnabled = false
            buildConfigField("String", "SYSTEM_SERVICE_BASE_URL", "\"http://192.168.9.100:53380/\"")
            ndk {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        buildConfig = true
        viewBinding = true
        compose = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

hilt {
    enableAggregatingTask = true
}

dependencies {
    implementation(libs.quickjs.kt)
    // AndroidX 核心库
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.lifecycle.livedata.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.navigation.fragment.ktx)
    implementation(libs.androidx.navigation.ui.ktx)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.androidx.transition.ktx)

    // Fragment KTX
    implementation(libs.androidx.fragment.ktx)
    // 大屏分栏与窗口指标
    implementation(libs.androidx.window)

    // 图片加载
    implementation(libs.coil)
    implementation(libs.coil.svg)
    implementation(libs.glide)
    implementation(libs.androidx.palette.ktx)

    // 网络请求
    implementation(libs.retrofit)
    implementation(libs.converter.gson)
    implementation(libs.gson)
    implementation(libs.logging.interceptor)
    implementation(libs.okhttp)
    implementation(libs.socket.io.client) {
        exclude(group = "org.json", module = "json")
    }

    // 序列化
    implementation(libs.kotlinx.serialization.json)

    // 协程
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.core)

    // Media3
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.ui)
    implementation(libs.media3.common)
    implementation(libs.jtransforms)

    // 添加 MediaCompat 支持
    implementation(libs.androidx.media)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    // Hilt 聚合任务继承 KSP 的处理器依赖，使用当前编译器对应的 Kotlin 元数据读取器。
    ksp(libs.kotlin.metadata.jvm)

    // 完整歌词页中的 Accompanist 渲染组件
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.accompanist.lyrics.ui)
    implementation(libs.accompanist.lyrics.core)

    // 音频标签
    implementation(libs.jaudiotagger)

    // 扫码
    implementation(libs.zxing.android.embedded)

    // 主题
    implementation(libs.material.v1120)
    implementation(libs.lottie)

    // 测试
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    // Lifecycle
    implementation(libs.lifecycle.viewmodel.ktx)
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.livedata.ktx)
}

// 普通原生轻提示只允许 PmMessage；调试异常复制是唯一故障降级白名单。
val verifyMessageUsage by tasks.registering {
    group = "verification"
    description = "检查原生轻提示统一入口与故障降级白名单"
    val javaSourceDir = layout.projectDirectory.dir("src/main/java").asFile
    val sources = fileTree(javaSourceDir) { include("**/*.kt", "**/*.java") }
    val reportFile = layout.buildDirectory.file("reports/verifyMessageUsage.ok")
    inputs.files(sources).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(reportFile)
    doLast {
        val forbidden = Regex("""\b(?:showMessage|emitToast)\b|ListenTogetherUiEvent\.Toast|\bToast\s*\.\s*makeText\s*\(""")
        val allowedPath = "cn/partialy/pm/utils/GlobalExceptionHandler.kt"
        val allowedCall = "Toast.makeText(context, R.string.debug_stack_copied, Toast.LENGTH_SHORT).show()"
        val violations = sources.files.flatMap { file ->
            val relative = file.relativeTo(javaSourceDir).invariantSeparatorsPath
            file.readLines().mapIndexedNotNull { index, line ->
                if (forbidden.containsMatchIn(line) && !(relative == allowedPath && line.trim() == allowedCall))
                    "$relative:${index + 1}" else null
            }
        }
        check(violations.isEmpty()) { "请使用 PmMessage：\n${violations.joinToString("\n")}" }
        val marker = reportFile.get().asFile
        marker.parentFile.mkdirs()
        marker.writeText("ok\n")
    }
}
tasks.named("preBuild") { dependsOn(verifyMessageUsage) }

// 所有业务等待动画必须复用 PM 品牌加载；有确定数值的进度条不在此限制内。
val verifyBrandLoadingUsage by tasks.registering {
    group = "verification"
    description = "禁止业务等待态使用普通转圈"
    val sourceRoot = layout.projectDirectory.dir("src/main").asFile
    val sources = fileTree(sourceRoot) { include("res/layout*/**/*.xml", "java/**/*.kt", "java/**/*.java", "assets/shared/brand-loading-data.js", "assets/shared/message.global.js", "res/raw*/pisamusic_loading.json") }
    inputs.files(sources).withPathSensitivity(PathSensitivity.RELATIVE)
    doLast {
        val violations = sources.files.flatMap { file ->
            val relative = file.relativeTo(sourceRoot).invariantSeparatorsPath
            val text = file.readText()
            if (file.extension == "xml") {
                Regex("""<(?:ProgressBar|android\.widget\.ProgressBar|[\w.]*CircularProgressIndicator)\b[^>]*>""")
                    .findAll(text).filterNot { it.value.contains("progressBarStyleHorizontal") || it.value.contains("android:indeterminate=\"false\"") }
                    .map { "$relative: " + it.value.lineSequence().first() }.toList() +
                    if (text.contains("<androidx.swiperefreshlayout.widget.SwipeRefreshLayout")) listOf("$relative: use PmBrandSwipeRefreshLayout") else emptyList()
            } else if (file.extension == "kt" || file.extension == "java") {
                Regex("""\b(?:ProgressBar|CircularProgressIndicator)\s*\(""").findAll(text)
                    .map { "$relative: " + it.value }.toList() +
                    if (text.contains("R.drawable.ic_loading_loop_24") &&
                        relative !in setOf("java/cn/partialy/pm/ui/widget/PlaybackButtonStateRenderer.kt",
                            "java/cn/partialy/pm/ui/comment/SongCommentAdapter.kt")) listOf("$relative: legacy rotating icon") else emptyList()
            } else if (file.name == "message.global.js" && text.contains("animate-spin")) {
                listOf("$relative: use PmBrandLoading")
            } else emptyList()
        }
        val light = sourceRoot.resolve("res/raw/pisamusic_loading.json").readText().trim()
        val dark = sourceRoot.resolve("res/raw-night/pisamusic_loading.json").readText().trim()
        val webData = sourceRoot.resolve("assets/shared/brand-loading-data.js").readText()
        check(webData.contains("window.PmBrandLoadingData={light:$light,dark:$dark};")) {
            "内置 H5 品牌加载数据与 Android 昼夜 JSON 不一致"
        }
        check(violations.isEmpty()) { "请使用 PmLoadingAnimationView：\n" + violations.joinToString("\n") }
    }
}
tasks.named("preBuild") { dependsOn(verifyBrandLoadingUsage) }
