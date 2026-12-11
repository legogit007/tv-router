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
//
// Constraints: AGP 9.5.3 (the newest stable release) brings in build-time
// libraries with published advisories. They run only inside Gradle and are never
// packaged in the app, but the constraints raise them to fixed releases
// (Gradle: "Upgrading versions of transitive dependencies"). Drop a constraint
// once AGP itself depends on that version or newer.
buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
        constraints {
            classpath("com.google.guava:guava:33.8.0-jre") {
                because("GHSA-xxph-c9ww-hj94 fixed in 33.7.2")
            }
            classpath("org.apache.commons:commons-lang3:3.22.0") {
                because("GHSA-j288-q9x7-2f5v fixed in 3.18.0")
            }
            classpath("org.apache.httpcomponents:httpmime:4.5.14") {
                because("4.5.6 asks for httpclient 4.5.6 (GHSA-7r82-7xv7-xcpj, fixed in 4.5.13)")
            }
            classpath("org.bitbucket.b_c:jose4j:0.9.7") {
                because("GHSA-3677-xxcr-wjqv fixed in 0.9.6")
            }
            // Bouncy Castle modules must share one version.
            listOf("bcprov", "bcpkix", "bcutil").forEach { module ->
                classpath("org.bouncycastle:$module-jdk18on:1.87") {
                    because("GHSA-wg6q-6289-32hp, GHSA-9pwp-9qqc-pr26, GHSA-qp49-qgx5-5m26 fixed in 1.85")
                }
            }
            classpath("org.jdom:jdom2:2.0.6.1") {
                because("GHSA-2363-cqg2-863c fixed in 2.0.6.1")
            }
        }
    }
}

plugins {
    id("com.android.application") version "9.5.3" apply false
    id("com.android.test") version "9.5.3" apply false
    // Baseline Profile Gradle plugin, same release as Macrobenchmark: 1.5.0,
    // the newest stable (androidx benchmark releases page, 2026-09-09).
    id("androidx.baselineprofile") version "1.5.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
