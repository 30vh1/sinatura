plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "app.pdfsigner.core"
    compileSdk = 36
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        // PdfBox-Android calls android.util.Log; let the JVM stubs return defaults in unit tests.
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// PdfBox-Android pulls the jdk15to18 flavour of BouncyCastle; use the jdk18on flavour only,
// otherwise the same classes end up on the classpath twice.
configurations.all {
    exclude(group = "org.bouncycastle", module = "bcprov-jdk15to18")
    exclude(group = "org.bouncycastle", module = "bcpkix-jdk15to18")
    exclude(group = "org.bouncycastle", module = "bcutil-jdk15to18")
}

dependencies {
    api(libs.pdfbox.android)
    implementation(libs.bouncycastle.pkix)
    implementation(libs.bouncycastle.prov)

    testImplementation(libs.junit)
    // EU DSS: the European Commission's reference validator, used only in tests to check our output.
    testImplementation(libs.dss.pades.pdfbox)
    testImplementation(libs.dss.validation)
    testImplementation(libs.dss.policy.jaxb)
    testImplementation(libs.dss.utils.apache)
    testImplementation(libs.dss.crl.parser)
    testImplementation(libs.dss.cms.`object`)
    testImplementation(libs.slf4j.simple)
}

// On a device PdfBox-Android reads its CMaps/fonts from the AAR's assets via PDFBoxResourceLoader.
// In JVM unit tests it falls back to the classpath, so unpack those assets as test resources.
val pdfboxAar: Configuration by configurations.creating { isTransitive = false }
dependencies { pdfboxAar(libs.pdfbox.android) }
val unpackPdfboxAssets by tasks.registering(Sync::class) {
    from({ zipTree(pdfboxAar.singleFile) }) {
        include("assets/**")
        eachFile { path = path.removePrefix("assets/") }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("pdfbox-test-resources"))
}
android.sourceSets.getByName("test").resources.srcDir(layout.buildDirectory.dir("pdfbox-test-resources"))
tasks.matching { it.name.endsWith("UnitTestJavaRes") }.configureEach { dependsOn(unpackPdfboxAssets) }
