plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.lanscreenshare"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.lanscreenshare"
        minSdk = 29
        targetSdk = 35
        versionCode = 5
        versionName = "0.1.4"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.websockets)
    implementation(libs.serialization.json)
    implementation(libs.jmdns)
    implementation(libs.webrtc)
    implementation(libs.compose.material3)
    testImplementation(libs.junit)
    testImplementation(libs.ktor.client.cio)
    testImplementation(libs.ktor.client.websockets)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.android.test.junit)
    androidTestImplementation(libs.android.test.runner)
    androidTestImplementation(libs.android.test.uiautomator)
    androidTestImplementation(libs.ktor.client.cio)
    androidTestImplementation(libs.ktor.client.websockets)
    androidTestImplementation(libs.compose.ui.test.junit)
    debugImplementation(libs.compose.ui.test.manifest)
}

val receiverAssets = layout.buildDirectory.dir("generated/receiverAssets")

val buildReceiver by tasks.registering(Exec::class) {
    workingDir = rootProject.file("web")
    inputs
        .files(listOf("package.json", "package-lock.json", "vite.config.ts", "tsconfig.json").map { rootProject.file("web/$it") })
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs
        .dir(rootProject.file("web/src"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(receiverAssets)
    commandLine("npm", "run", "build", "--", "--outDir", receiverAssets.get().asFile.resolve("receiver"))
}

android.sourceSets.named("main") {
    assets.srcDir(receiverAssets)
}

tasks.named("preBuild") {
    dependsOn(buildReceiver)
}
