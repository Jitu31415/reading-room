import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Release signing. keystore.properties is git-ignored; see README "Releasing an update".
val keystoreProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.reader()?.use { load(it) }
}

android {
    namespace = "app.readingroom"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.readingroom"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "1.9"
        // Lets the in-app update check compare what is bundled with the latest upstream release.
        buildConfigField("String", "UPDATE_REPO", "\"${providers.gradleProperty("updateRepo").get()}\"")
        buildConfigField("String", "NEWPIPE_VERSION", "\"${libs.versions.newpipeExtractor.get()}\"")
    }

    signingConfigs {
        if (keystoreProps.getProperty("storePassword", "").isNotBlank()) create("release") {
            storeFile = file(keystoreProps.getProperty("storeFile"))
            storePassword = keystoreProps.getProperty("storePassword")
            keyAlias = keystoreProps.getProperty("keyAlias")
            keyPassword = keystoreProps.getProperty("keyPassword").ifBlank { storePassword }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            // Kept off on purpose: NewPipeExtractor uses reflection-adjacent code (Rhino) and
            // needs hand-written keep rules before shrinking is safe. See README.
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // NewPipeExtractor is compiled for Java 17 and uses java.time / java.nio APIs.
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
                "META-INF/INDEX.LIST",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
            )
        }
    }

    testOptions { unitTests.isReturnDefaultValues = true }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.foundation.ExperimentalFoundationApi",
            "androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "androidx.media3.common.util.UnstableApi",
            "kotlinx.coroutines.ExperimentalCoroutinesApi",
        )
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.core)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.work.runtime.ktx)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.session)
    implementation(libs.media3.ui)
    implementation(libs.guava)

    implementation(libs.okhttp)
    implementation(libs.jsoup)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.newpipe.extractor)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

/** Builds the signed release and puts the two files a GitHub release needs into dist/. */
tasks.register("buildUpdate") {
    group = "build"
    description = "Signed ReadingRoom.apk + update.json in dist/, ready to attach to a GitHub release."
    dependsOn("assembleRelease")
    val signed = android.signingConfigs.findByName("release") != null
    val apk = layout.buildDirectory.file("outputs/apk/release/app-release.apk")
    val dist = rootProject.layout.projectDirectory.dir("dist")
    val code = android.defaultConfig.versionCode
    val name = android.defaultConfig.versionName
    val notes = providers.gradleProperty("notes").getOrElse("")
    doFirst { check(signed) { "No signing key: fill in keystore.properties first (see DEVELOPMENT.md, Releasing an update)." } }
    doLast {
        val out = dist.asFile.apply { mkdirs() }
        val bytes = apk.get().asFile.readBytes()
        out.resolve("ReadingRoom.apk").writeBytes(bytes)
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val manifest = linkedMapOf("versionCode" to code, "versionName" to name, "size" to bytes.size, "sha256" to sha, "notes" to notes)
        out.resolve("update.json").writeText(groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(manifest)) + "\n")
        println("dist/ReadingRoom.apk and dist/update.json are ready: version $name ($code)")
    }
}
