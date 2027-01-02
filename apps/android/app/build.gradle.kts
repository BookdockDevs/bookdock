plugins {
    id("com.android.application") version "9.2.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10"
    id("org.jetbrains.kotlin.plugin.serialization") version "2.2.10"
}

val repositoryRoot = rootProject.layout.projectDirectory.dir("../..")
val readerOutput = layout.buildDirectory.dir("nativeReader")
val readerAssets = layout.buildDirectory.dir("generated/readerAssets")
val generateNativeReader by tasks.registering(Exec::class) {
    val script = repositoryRoot.file("apps/web/scripts/build-native-reader.mjs")
    val bundle = readerOutput.map { it.file("reader-core.js") }
    inputs.file(script)
    inputs.file(repositoryRoot.file("pnpm-lock.yaml"))
    inputs.file(repositoryRoot.file("LICENSE"))
    inputs.dir(repositoryRoot.dir("apps/web/src"))
    inputs.dir(repositoryRoot.dir("apps/web/public/foliate-js"))
    inputs.dir(repositoryRoot.dir("apps/server/src"))
    inputs.dir(repositoryRoot.dir("packages/shared/src"))
    outputs.dir(readerOutput)
    workingDir(repositoryRoot)
    commandLine("node", script.asFile.absolutePath, bundle.get().asFile.absolutePath, "--shell-platform=android")
}

val stageReaderAssets by tasks.registering(Sync::class) {
    dependsOn(generateNativeReader)
    into(readerAssets)
    into("reader") {
        from(readerOutput) {
            include("reader.js", "reader-core.js", "native-domain.js", "native-ai.js", "native-catalog.js", "native-dictionary.js", "native-metadata.js", "native-personal-source.js", "native-theme-package.js", "native-reading-import.js", "native-book-export.js", "reader-highlight-worker.js", "reader-replacement-worker.js", "reading-sync-failures.json", "builtin-font-downloads.json", "BookDock-LICENSE.txt")
        }
        from(repositoryRoot.file("apps/ios/BookDock/BookDock/epub-sample.epub"))
        into("font-previews") {
            from(repositoryRoot.dir("apps/ios/BookDock/BookDock/Resources/FontPreviews"))
        }
        into("foliate-js") {
            from(repositoryRoot.dir("apps/web/public/foliate-js"))
        }
    }
    into("ai-icons") {
        from(repositoryRoot.dir("apps/web/public/ai-icons")) {
            include("*.svg")
        }
    }
}

android {
    namespace = "app.bookdock.android"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.bookdock.android"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets.named("main") {
        assets.directories.add(readerAssets.get().asFile.absolutePath)
    }
}

tasks.named("preBuild") {
    dependsOn(stageReaderAssets)
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.webkit:webkit:1.15.0")
    implementation("dev.chrisbanes.haze:haze:1.7.3")
    implementation("dev.chrisbanes.haze:haze-materials:1.7.3")
    implementation("io.github.kyant0:shapes:1.2.0")
    implementation("io.coil-kt.coil3:coil-compose:3.3.0")
    implementation("io.coil-kt.coil3:coil-svg:3.3.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.glance:glance-appwidget:1.2.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")

    debugImplementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("org.json:json:20240303")
}
