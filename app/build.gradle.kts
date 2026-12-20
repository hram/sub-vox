plugins {
    id("com.android.application") version "8.7.3"
    kotlin("android") version "2.1.20"
}

android {
    namespace = "dev.hram.subvox"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.hram.subvox"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }

dependencies {
    implementation("androidx.activity:activity-ktx:1.10.0")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")
}

tasks.withType<Test>().configureEach {
    systemProperty("subvox.projectDir", project.projectDir.absolutePath)
}

tasks.register<JavaExec>("videoOcrCli") {
    dependsOn("compileDebugKotlin", "compileDebugUnitTestKotlin", "compileDebugJavaWithJavac", "compileDebugUnitTestJavaWithJavac")
    classpath = files(
        layout.buildDirectory.dir("tmp/kotlin-classes/debug"),
        layout.buildDirectory.dir("tmp/kotlin-classes/debugUnitTest"),
        layout.buildDirectory.dir("intermediates/javac/debug/classes"),
        layout.buildDirectory.dir("intermediates/javac/debugUnitTest/classes"),
        configurations.getByName("debugUnitTestRuntimeClasspath"),
    )
    mainClass.set("dev.hram.subvox.VideoOcrCliKt")
    systemProperty("subvox.projectDir", project.projectDir.absolutePath)
}

