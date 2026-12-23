import org.gradle.api.file.DuplicatesStrategy

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.desktop)
}

val appVersion = "1.1.0"

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

/*
 * The signing core and most of the UI are the Android app's own source files. They are copied into
 * the build directory with a few names swapped for their desktop equivalents, so there is a single
 * copy to maintain:
 *  - PdfBox-Android (com.tom_roush) becomes Apache PDFBox 3, whose loader has moved;
 *  - Android resources and the back button go through small stand-ins in app.pdfsigner.platform.
 * If shared code starts using another Android API, the desktop build fails to compile.
 */
val swaps = linkedMapOf(
    "com.tom_roush.pdfbox" to "org.apache.pdfbox",
    "PDDocument.load(" to "org.apache.pdfbox.Loader.loadPDF(",
    "android.graphics.Bitmap" to "app.pdfsigner.platform.Bitmap",
    "androidx.compose.ui.graphics.asImageBitmap" to "app.pdfsigner.platform.asImageBitmap",
    "androidx.compose.ui.res." to "app.pdfsigner.platform.",
    "androidx.activity.compose.BackHandler" to "app.pdfsigner.platform.BackHandler",
)
fun Sync.swapNames() = filter { line: String -> swaps.entries.fold(line) { l, (from, to) -> l.replace(from, to) } }

val sharedSources by tasks.registering(Sync::class) {
    inputs.property("swaps", swaps)
    from(rootProject.file("signing-core/src/main/kotlin"))
    from(rootProject.file("android/src/main/kotlin")) {
        include("app/pdfsigner/PlacementView.kt", "app/pdfsigner/StampPreview.kt")
        include("app/pdfsigner/ui/AppIcons.kt", "app/pdfsigner/ui/SignerScreen.kt", "app/pdfsigner/ui/Theme.kt", "app/pdfsigner/ui/VerificationScreen.kt")
    }
    into(layout.buildDirectory.dir("shared/main"))
    swapNames()
}
val sharedTests by tasks.registering(Sync::class) {
    inputs.property("swaps", swaps)
    from(rootProject.file("signing-core/src/test/kotlin")) { exclude("**/IosInteropTest.kt") }
    into(layout.buildDirectory.dir("shared/test"))
    swapNames()
}

/** R.string.*, R.plurals.* and R.drawable.* for the shared UI: each constant is the resource's name. */
val generateR by tasks.registering {
    val base = rootProject.file("android/src/main/res/values/strings.xml")
    val extra = file("src/main/strings/values/strings.xml")
    val out = layout.buildDirectory.dir("shared/r")
    inputs.files(base, extra); outputs.dir(out)
    doLast {
        val xml = base.readText() + extra.readText()
        fun names(tag: String) = Regex("<$tag name=\"(\\w+)\"").findAll(xml).map { it.groupValues[1] }.toSortedSet()
        fun block(name: String, values: Collection<String>) =
            "    object $name {\n" + values.joinToString("") { "        const val $it = \"$it\"\n" } + "    }\n"
        out.get().file("R.kt").asFile.writeText(
            "package app.pdfsigner\n\n@Suppress(\"ClassName\")\nobject R {\n" + block("string", names("string")) +
                block("plurals", names("plurals")) + block("drawable", listOf("ic_launcher_foreground")) + "}\n",
        )
    }
}

val sharedResources by tasks.registering(Sync::class) {
    duplicatesStrategy = DuplicatesStrategy.FAIL
    from(rootProject.file("android/src/main/res")) { include("values/strings.xml", "values-es/strings.xml", "values-gl/strings.xml"); into("strings/app") }
    from("src/main/strings") { into("strings/desktop") }
    from(rootProject.file("android/src/main/res/drawable/ic_launcher_foreground.xml")) { into("drawable") }
    from(rootProject.file("signing-core/src/main/assets"))
    into(layout.buildDirectory.dir("shared/resources"))
}

val versionFile by tasks.registering(WriteProperties::class) {
    destinationFile.set(layout.buildDirectory.file("shared/version/version.properties"))
    property("version", appVersion)
}

sourceSets {
    main {
        kotlin.srcDirs(sharedSources, generateR)
        resources.srcDirs(sharedResources, versionFile.map { it.destinationFile.get().asFile.parentFile })
    }
    test { kotlin.srcDir(sharedTests) }
}

dependencies {
    implementation(compose.desktop.common)
    // Skia for the machine this build runs on; package.sh adds the other platforms' versions.
    runtimeOnly(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.compose.material:material-icons-core:1.7.3")
    implementation(libs.coroutines.swing)
    implementation(libs.pdfbox)
    implementation(libs.bouncycastle.pkix)
    implementation(libs.bouncycastle.prov)
    // Scanned PDFs often hold JBIG2 or JPEG 2000 images.
    runtimeOnly(libs.jbig2.imageio)
    runtimeOnly(libs.jpeg2000.imageio)

    testImplementation(libs.junit)
    testImplementation(libs.dss.pades.pdfbox)
    testImplementation(libs.dss.validation)
    testImplementation(libs.dss.policy.jaxb)
    testImplementation(libs.dss.utils.apache)
    testImplementation(libs.dss.crl.parser)
    testImplementation(libs.dss.cms.`object`)
    testImplementation(libs.slf4j.simple)
}

// The shared tests read the fonts and write their PDFs relative to signing-core.
tasks.test {
    systemProperty("sinatura.settings", "dev/aiazo/sinatura-test") // leave the user's own settings alone
    workingDir = layout.buildDirectory.dir("test-work").get().asFile
    val fonts = rootProject.file("signing-core/src/main/assets")
    doFirst { fonts.copyRecursively(workingDir.resolve("src/main/assets"), overwrite = true) }
}

/** One Skia native library per target, so package.sh can assemble every platform from any machine. */
val skikoTargets = listOf("macos-arm64", "macos-x64", "windows-x64", "linux-x64")
val skiko = skikoTargets.associateWith { target ->
    configurations.create("skiko-$target") { isTransitive = false }.also { conf ->
        conf.defaultDependencies {
            val version = configurations.runtimeClasspath.get().resolvedConfiguration.resolvedArtifacts
                .first { it.moduleVersion.id.name == "skiko-awt" }.moduleVersion.id.version
            add(project.dependencies.create("org.jetbrains.skiko:skiko-awt-runtime-$target:$version"))
        }
    }
}

/** Every jar the packaged app needs: the common ones in lib/, the native ones in native/<target>/. */
tasks.register<Sync>("packageInput") {
    into(layout.buildDirectory.dir("package-input"))
    from(tasks.jar) { into("lib") }
    from(configurations.runtimeClasspath) {
        exclude("skiko-awt-runtime-*", "desktop-jvm-*")
        into("lib")
    }
    skiko.forEach { (target, conf) -> from(conf) { into("native/$target") } }
    rename("^desktop\\.jar$", "sinatura-desktop.jar")
}

// `./gradlew :desktop:run` starts the app. Downloads are built by packaging/package.sh.
compose.desktop {
    application {
        mainClass = "app.pdfsigner.desktop.MainKt"
        if (System.getProperty("os.name").startsWith("Mac")) jvmArgs("--add-exports=java.desktop/com.apple.eawt.event=ALL-UNNAMED") // see PinchZoom.kt
    }
}
