// AGP 9.5.3 (developer.android.com/build/releases/gradle-plugin)
// (requires Gradle >= 9.6.0, JDK 17, supports up to API 37). AGP 9 has
// built-in Kotlin, so the org.jetbrains.kotlin.android plugin is not applied
// (developer.android.com/build/migrate-to-built-in-kotlin).
//
// Kotlin: AGP 9 bundles KGP 2.2.10; the AGP 9.0 release notes ("Upgrade to a
// higher KGP version") say to put a newer KGP on the buildscript classpath.
// This is KGP 2.4.21 (Maven Central). The Compose
// compiler plugin version must match the Kotlin version
// (developer.android.com/develop/ui/compose/compiler).
buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    }
}

plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
