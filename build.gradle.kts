plugins {
 id("com.android.application") version "9.4.1" apply false
 id("com.android.library") version "9.4.1" apply false
 id("org.jetbrains.kotlin.android") version "2.4.21" apply false
 id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}

// The CI test reports stay on the runner. Include assertion details in the job log.
subprojects {
    tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
        testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
