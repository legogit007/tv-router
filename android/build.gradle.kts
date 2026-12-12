// Versions of everything below are in gradle/libs.versions.toml.
//
// AGP 9 has built-in Kotlin, so the org.jetbrains.kotlin.android plugin is not
// applied (developer.android.com/build/migrate-to-built-in-kotlin). AGP 9
// bundles an older KGP; the newer one on the buildscript classpath replaces it.
//
// Constraints: AGP brings in build-time libraries with published advisories.
// They run only inside Gradle and are never packaged in the app, but the
// constraints raise them to fixed releases (Gradle: "Upgrading versions of
// transitive dependencies"). Drop a constraint once AGP itself depends on that
// version or newer.
buildscript {
    dependencies {
        classpath(libs.kotlin.gradle.plugin)
        constraints {
            classpath(libs.guava) {
                because("GHSA-xxph-c9ww-hj94 fixed in 33.7.2")
            }
            classpath(libs.commons.lang3) {
                because("GHSA-j288-q9x7-2f5v fixed in 3.18.0")
            }
            classpath(libs.httpmime) {
                because("4.5.6 asks for httpclient 4.5.6 (GHSA-7r82-7xv7-xcpj, fixed in 4.5.13)")
            }
            classpath(libs.jose4j) {
                because("GHSA-3677-xxcr-wjqv fixed in 0.9.6")
            }
            listOf(libs.bouncycastle.bcprov, libs.bouncycastle.bcpkix, libs.bouncycastle.bcutil).forEach { module ->
                classpath(module) {
                    because("GHSA-wg6q-6289-32hp, GHSA-9pwp-9qqc-pr26, GHSA-qp49-qgx5-5m26 fixed in 1.85")
                }
            }
            classpath(libs.jdom2) {
                because("GHSA-2363-cqg2-863c fixed in 2.0.6.1")
            }
        }
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.androidx.baselineprofile) apply false
    alias(libs.plugins.kotlin.compose) apply false
    // Declared here so its classpath gets the constraints above (it brings
    // in an advisory-affected Guava). Applied in app/build.gradle.kts.
    alias(libs.plugins.cyclonedx) apply false
}
