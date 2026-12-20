pluginManagement {
    resolutionStrategy { eachPlugin { if (requested.id.id.startsWith("com.android.")) useModule("com.android.tools.build:gradle:${requested.version}") } }
    repositories {
        // Actions runners have direct access to the upstream plugin repositories.
        // Keep the local mirrors out of the CI classpath resolution path.
        if (System.getenv("GITHUB_ACTIONS") != "true") {
            maven("https://maven.aliyun.com/repository/google")
            maven("https://maven.aliyun.com/repository/public")
        }
        google()
        mavenCentral()
        gradlePluginPortal()
        maven("https://jitpack.io")
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral(); maven("https://jitpack.io"); maven("https://maven.aliyun.com/repository/google"); maven("https://maven.aliyun.com/repository/public") }
}
rootProject.name = "Lucent Player"
include(":lucent-ui", ":app")
