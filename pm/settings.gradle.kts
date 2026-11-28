pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
    val requiredJdk = File("D:/Application/Java/JDK17").canonicalFile
    val actualJdk = File(System.getProperty("java.home")).canonicalFile
    check(actualJdk == requiredJdk && JavaVersion.current() == JavaVersion.VERSION_17) {
        "pm 的 Windows Gradle JDK 必须为 $requiredJdk，当前为 $actualJdk（Java ${JavaVersion.current()}）。" +
            "请检查 Android Studio 的 Gradle JDK 设置，或通过 gradlew.bat 启动。"
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "pm"
include(":app")
