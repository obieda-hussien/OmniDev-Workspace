import java.util.Properties

plugins {
    alias(libs.plugins.owasp.dependencycheck)
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val omniLocalProperties = Properties().apply {
    val local = rootProject.file("local.properties")
    if (local.isFile) {
        local.inputStream().use { stream -> load(stream) }
    }
}

fun omniSetting(name: String): String? =
    providers.gradleProperty(name).orNull
        ?: providers.environmentVariable(name).orNull
        ?: omniLocalProperties.getProperty(name)

/**
 * The version he installs, taken from the CI run so two builds are two versions.
 *
 * Android will not install an APK over one with a higher versionCode, and a build that keeps
 * versionCode 1 for ever cannot replace the build before it. The number comes from the workflow run,
 * which only ever goes up, and the delivered file name carries the version read back out of the APK.
 * A local build keeps 1 / "1.0" so nothing changes for a developer build.
 *
 * It is read from the environment GitHub already sets rather than from a flag, so a new CI job cannot
 * forget to pass it. In CI with no run number the build fails instead of falling back to 1: an APK
 * named after a version it does not carry reaches him as INSTALL_FAILED_VERSION_DOWNGRADE and reads
 * like a signing problem.
 */
val omniCiRun = System.getenv("GITHUB_RUN_NUMBER")?.takeIf { it.isNotBlank() }
val omniInCi = System.getenv("GITHUB_ACTIONS") == "true"
if (omniInCi && omniCiRun == null) {
    throw GradleException(
        "GITHUB_RUN_NUMBER is not set: every CI build must carry the workflow run number as its " +
            "versionCode so it installs over the last one."
    )
}
val omniVersionCode = (omniSetting("omniVersionCode") ?: omniCiRun ?: "1").toIntOrNull()
    ?: throw GradleException("omniVersionCode must be a number")
val omniVersionName = omniSetting("omniVersionName")?.takeIf { it.isNotBlank() }
    ?: omniCiRun?.let { "0.1.$it" }
    ?: "0.1.0"

val omniSharedDebugSigning = listOf(
    "OMNI_SHARED_DEBUG_STORE_FILE",
    "OMNI_SHARED_DEBUG_STORE_PASSWORD",
    "OMNI_SHARED_DEBUG_KEY_ALIAS",
    "OMNI_SHARED_DEBUG_KEY_PASSWORD"
).map(::omniSetting)

val omniSharedReleaseSigning = listOf(
    "OMNI_SHARED_RELEASE_STORE_FILE",
    "OMNI_SHARED_RELEASE_STORE_PASSWORD",
    "OMNI_SHARED_RELEASE_KEY_ALIAS",
    "OMNI_SHARED_RELEASE_KEY_PASSWORD"
).map(::omniSetting)

// The private CI may intentionally build Admin unsigned when the protected
// release keystore is unavailable or invalid. This is opt-in and is only used
// by the dedicated Admin job; normal release builds keep their existing signer.
val omniAdminUnsignedRelease =
    omniSetting("OMNI_ADMIN_UNSIGNED_RELEASE")
        ?.toBooleanStrictOrNull()
        ?: false

android {
    namespace = "com.omnidev.workspace"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.omnidev.workspace"
        minSdk = 24 // Supports a broad device range; some advanced capabilities require Android 11 or later.
        targetSdk = 36
        versionCode = omniVersionCode
        versionName = omniVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // ── NDK / llama.cpp native inference ──────────────────────────────
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17 -O3"
                arguments += listOf(
                    "-DLLAMA_NATIVE=OFF",
                    "-DLLAMA_BUILD_TESTS=OFF",
                    "-DLLAMA_BUILD_EXAMPLES=OFF",
                    "-DLLAMA_BUILD_SERVER=OFF"
                )
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // ══════════════════════════════════════════════════════════════════════════════
    // 5-Tier Product Flavors (tier dimension)
    // ══════════════════════════════════════════════════════════════════════════════
    //  lite  → Google Play B2C Free (scrubbed; NO root/Shizuku/Accessibility, but
    //          now includes Persistent Memory & Vector Knowledge Base tools)
    //  norm  → B2C Basic (Accessibility + Terminal, no root, no Shizuku)
    //  pro   → B2C Premium God Mode (Shizuku + Pentesting + full Swarm)
    //  oem   → B2B OEM / Custom ROM (separate signed broker, local SLM, no root/Shizuku)
    //  admin → 🔑 MASTER KEY (lead-developer-only testing build). EVERY capability
    //          is unlocked: root + Shizuku + Accessibility + Deep Security +
    //          Device Admin wipe + Local SLM + System Integration + zero-click
    //          auto-approval. NEVER distributed — used for rapid end-to-end QA.
    // ══════════════════════════════════════════════════════════════════════════════
    flavorDimensions += "tier"

    productFlavors {
        create("lite") {
            dimension = "tier"
            // lite keeps the canonical Play Store applicationId (no suffix)
            versionNameSuffix = "-lite"
            resValue("string", "app_name", "OmniDev Lite")

            buildConfigField("boolean", "ALLOW_AGENT", "false")
            buildConfigField("boolean", "ALLOW_TEAM", "false")
            buildConfigField("boolean", "ALLOW_LOCAL_VOICE", "true")
            buildConfigField("boolean", "ALLOW_ASSISTANT", "true")
            buildConfigField("boolean", "ALLOW_BUBBLE", "true")
            buildConfigField("String",  "TIER",                     "\"LITE\"")
            buildConfigField("boolean", "ALLOW_ROOT",               "false")
            buildConfigField("boolean", "ALLOW_SHIZUKU",            "false")
            buildConfigField("boolean", "ALLOW_ACCESSIBILITY",      "false")
            buildConfigField("boolean", "ALLOW_DEEP_SECURITY",      "false")
            buildConfigField("boolean", "AUTO_APPROVE_CONFIRMATIONS","false")
            buildConfigField("boolean", "ALLOW_DEVICE_ADMIN_WIPE",  "false")
            buildConfigField("boolean", "ENABLE_LOCAL_SLM",         "true")
            buildConfigField("boolean", "ALLOW_SYSTEM_INTEGRATION", "false")

            // Smaller APK for Play Store; only arm64 (main production ABI)
            ndk {
                abiFilters.clear()
                abiFilters += "arm64-v8a"
            }
        }

        create("norm") {
            dimension = "tier"
            applicationIdSuffix = ".norm"
            versionNameSuffix   = "-norm"
            resValue("string", "app_name", "OmniDev Standard")

            buildConfigField("boolean", "ALLOW_AGENT", "true")
            buildConfigField("boolean", "ALLOW_TEAM", "false")
            buildConfigField("boolean", "ALLOW_LOCAL_VOICE", "true")
            buildConfigField("boolean", "ALLOW_ASSISTANT", "true")
            buildConfigField("boolean", "ALLOW_BUBBLE", "true")
            buildConfigField("String",  "TIER",                     "\"NORM\"")
            buildConfigField("boolean", "ALLOW_ROOT",               "false")
            buildConfigField("boolean", "ALLOW_SHIZUKU",            "false")
            buildConfigField("boolean", "ALLOW_ACCESSIBILITY",      "true")
            buildConfigField("boolean", "ALLOW_DEEP_SECURITY",      "false")
            buildConfigField("boolean", "AUTO_APPROVE_CONFIRMATIONS","false")
            buildConfigField("boolean", "ALLOW_DEVICE_ADMIN_WIPE",  "false")
            buildConfigField("boolean", "ENABLE_LOCAL_SLM",         "false")
            buildConfigField("boolean", "ALLOW_SYSTEM_INTEGRATION", "false")

            ndk {
                abiFilters.clear()
                abiFilters += "arm64-v8a"
            }
            externalNativeBuild {
                cmake {
                    arguments += "-DOMNIDEV_DISABLE_NATIVE=ON"
                }
            }
        }

        create("pro") {
            dimension = "tier"
            applicationIdSuffix = ".pro"
            versionNameSuffix   = "-pro"
            resValue("string", "app_name", "OmniDev Pro")

            buildConfigField("boolean", "ALLOW_AGENT", "true")
            buildConfigField("boolean", "ALLOW_TEAM", "true")
            buildConfigField("boolean", "ALLOW_LOCAL_VOICE", "true")
            buildConfigField("boolean", "ALLOW_ASSISTANT", "true")
            buildConfigField("boolean", "ALLOW_BUBBLE", "true")
            buildConfigField("String",  "TIER",                     "\"PRO\"")
            buildConfigField("boolean", "ALLOW_ROOT",               "true")
            buildConfigField("boolean", "ALLOW_SHIZUKU",            "true")
            buildConfigField("boolean", "ALLOW_ACCESSIBILITY",      "true")
            buildConfigField("boolean", "ALLOW_DEEP_SECURITY",      "true")
            buildConfigField("boolean", "AUTO_APPROVE_CONFIRMATIONS","false")
            buildConfigField("boolean", "ALLOW_DEVICE_ADMIN_WIPE",  "true")
            buildConfigField("boolean", "ENABLE_LOCAL_SLM",         "true")
            buildConfigField("boolean", "ALLOW_SYSTEM_INTEGRATION", "false")
            // ABI-specific delivery is configured by the distributor.
        }

        create("oem") {
            dimension = "tier"
            applicationIdSuffix = ".oem"
            versionNameSuffix   = "-oem"
            resValue("string", "app_name", "OmniDev OEM")

            buildConfigField("boolean", "ALLOW_AGENT", "true")
            buildConfigField("boolean", "ALLOW_TEAM", "true")
            buildConfigField("boolean", "ALLOW_LOCAL_VOICE", "true")
            buildConfigField("boolean", "ALLOW_ASSISTANT", "true")
            buildConfigField("boolean", "ALLOW_BUBBLE", "true")
            buildConfigField("String",  "TIER",                     "\"OEM\"")
            buildConfigField("boolean", "ALLOW_ROOT",               "false") // OEM uses the separate signed ROM broker, not su
            buildConfigField("boolean", "ALLOW_SHIZUKU",            "false")
            buildConfigField("boolean", "ALLOW_ACCESSIBILITY",      "false")
            buildConfigField("boolean", "ALLOW_DEEP_SECURITY",      "false")
            buildConfigField("boolean", "AUTO_APPROVE_CONFIRMATIONS","false")  // Explicit OEM approvals
            buildConfigField("boolean", "ALLOW_DEVICE_ADMIN_WIPE",  "false") // OEM policy: wipe disabled
            buildConfigField("boolean", "ENABLE_LOCAL_SLM",         "true")  // Offline llama.cpp
            buildConfigField("boolean", "ALLOW_SYSTEM_INTEGRATION", "true")  // Separate signed ROM broker
        }

        // ──────────────────────────────────────────────────────────────────────
        //  🔑 ADMIN — Master-key developer testing build. EVERY flag is true.
        //  NOT distributed to any end-user. Used exclusively by the lead
        //  developer for rapid end-to-end QA of every tool, every permission,
        //  every privileged path. Zero restrictions, zero confirmation prompts.
        // ──────────────────────────────────────────────────────────────────────
        create("admin") {
            dimension = "tier"
            // PRODUCTION PACKAGE. The admin build is what reaches his Telegram and what he installs and
            // tests, so com.omnidev.workspace.admin is permanent: changing it orphans every install on
            // his phone and the only fix is an uninstall and a reinstall. Do not tidy this suffix, do not
            // move admin onto the base applicationId, and do not reorder the flavors.
            applicationIdSuffix = ".admin"
            // applicationIdSuffix = ".admin"
            // The installed manifest reads 1.0.N-admin while the delivered file reads 1.0.N. Both are
            // right: the suffix names the variant, the file name is what he reads. Do not remove it to
            // make the two match, and do not move it onto the base version name.
            versionNameSuffix   = "-admin"
            resValue("string", "app_name", "OmniDev Admin")

            buildConfigField("boolean", "ALLOW_AGENT", "true")
            buildConfigField("boolean", "ALLOW_TEAM", "true")
            buildConfigField("boolean", "ALLOW_LOCAL_VOICE", "true")
            buildConfigField("boolean", "ALLOW_ASSISTANT", "true")
            buildConfigField("boolean", "ALLOW_BUBBLE", "true")
            buildConfigField("String",  "TIER",                     "\"ADMIN\"")
            buildConfigField("boolean", "ALLOW_ROOT",               "true")
            buildConfigField("boolean", "ALLOW_SHIZUKU",            "true")
            buildConfigField("boolean", "ALLOW_ACCESSIBILITY",      "true")
            buildConfigField("boolean", "ALLOW_DEEP_SECURITY",      "true")
            buildConfigField("boolean", "AUTO_APPROVE_CONFIRMATIONS","false")  // Explicit Admin approvals
            buildConfigField("boolean", "ALLOW_DEVICE_ADMIN_WIPE",  "true")
            buildConfigField("boolean", "ENABLE_LOCAL_SLM",         "true")  // Offline llama.cpp
            buildConfigField("boolean", "ALLOW_SYSTEM_INTEGRATION", "true")  // Enable all system hooks
            // ADMIN keeps the full ABI set (arm64-v8a + x86_64) inherited from
            // defaultConfig and fully participates in externalNativeBuild / CMake
            // so that llama.cpp native inference is compiled for this variant.
        }
    }

    // ── Optional shared source folders ────────────────────────────────────────
    // liteNorm/:      code shared by both consumer tiers (lite + norm)
    // proOem/:        code shared by both privileged tiers (pro + oem)
    // proOemAdmin/:   code shared by ALL privileged tiers (pro + oem + admin) —
    //                 e.g. SLM bootstrapping, privileged execution facade adapters.
    //                 Admin is treated as the "super-set" of pro + oem so it
    //                 inherits every high-privilege facade automatically.
    sourceSets {
        listOf("norm", "pro", "oem", "admin").forEach { getByName("test" + it.replaceFirstChar { c -> c.uppercase() }).java.srcDir("src/testAdvanced/java") }
        listOf("norm", "pro", "oem", "admin").forEach { getByName("test" + it.replaceFirstChar { c -> c.uppercase() }).java.srcDir("src/testAgent/java") }
        listOf("lite", "norm", "pro", "oem", "admin").forEach { getByName("test" + it.replaceFirstChar { c -> c.uppercase() }).java.srcDir("src/sharedTest/java") }
        getByName("androidTest").java.srcDir("src/sharedTest/java")
        listOf("pro", "oem", "admin").forEach { getByName("test" + it.replaceFirstChar { c -> c.uppercase() }).java.srcDir("src/testTeam/java") }
        listOf("lite", "norm", "pro", "admin").forEach { getByName(it).java.srcDir("src/noOem/java") }
        listOf("norm", "pro", "oem", "admin").forEach { getByName(it).java.srcDir("src/advanced/java"); getByName(it).assets.srcDir("src/advanced/assets"); getByName(it).res.srcDir("src/advanced/res") }
        listOf("norm", "pro", "oem", "admin").forEach { getByName(it).java.srcDir("src/agent/java") }
        listOf("pro", "oem", "admin").forEach { getByName(it).java.srcDir("src/team/java") }
        listOf("lite", "norm").forEach { getByName(it).java.srcDir("src/noTeam/java") }
        listOf("pro", "admin").forEach { getByName(it).java.srcDir("src/shizuku/java") }
        listOf("lite", "norm", "oem").forEach { getByName(it).java.srcDir("src/noShizuku/java") }
        getByName("lite").java.srcDir("src/liteNorm/java")
        getByName("norm").java.srcDir("src/liteNorm/java")
        getByName("pro").java.srcDir("src/proOem/java")
        getByName("oem").java.srcDir("src/proOem/java")
        getByName("pro").java.srcDir("src/proOemAdmin/java")
        getByName("oem").java.srcDir("src/proOemAdmin/java")
        getByName("admin").java.srcDir("src/proOemAdmin/java")
    }

    signingConfigs {
        if (omniSharedDebugSigning.all { !it.isNullOrBlank() }) {
            create("omniSharedDebug") {
                storeFile = rootProject.file(omniSharedDebugSigning[0]!!)
                storePassword = omniSharedDebugSigning[1]
                keyAlias = omniSharedDebugSigning[2]
                keyPassword = omniSharedDebugSigning[3]
            }
        }
        if (omniSharedReleaseSigning.all { !it.isNullOrBlank() }) {
            create("omniSharedRelease") {
                storeFile = rootProject.file(omniSharedReleaseSigning[0]!!)
                storePassword = omniSharedReleaseSigning[1]
                keyAlias = omniSharedReleaseSigning[2]
                keyPassword = omniSharedReleaseSigning[3]
            }
        }
    }

    buildTypes {
        debug {
            signingConfigs.findByName("omniSharedDebug")?.let { signingConfig = it }
        }
        release {
            signingConfig = if (omniAdminUnsignedRelease) {
                null
            } else {
                signingConfigs.findByName("omniSharedRelease")
                    // Intentionally unsigned without the production signer; never use a debug key.
            }
            isMinifyEnabled = true
            isShrinkResources = true // Reduce packaged resources after ProGuard.
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        // Java 17 for the Android and Compose toolchain.
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true // Expose build configuration constants to application code.
    }

    packaging {
        jniLibs {
            // Replaces android:extractNativeLibs="false" in AndroidManifest.xml
            // (AGP 7.1+ preferred location for this flag)
            useLegacyPackaging = false
        }
    }
}

// Admin is a private developer identity. By default it must use the dedicated
// shared Omni release signer and must never silently fall back to the debug key.
// The private CI can explicitly request an unsigned Admin package for local
// offline signing by setting OMNI_ADMIN_UNSIGNED_RELEASE=true.
tasks.configureEach {
    val isAdminReleasePackagingTask =
        name == "packageAdminRelease" ||
            name == "assembleAdminRelease" ||
            name == "bundleAdminRelease"

    if (isAdminReleasePackagingTask) {
        doFirst {
            if (!omniAdminUnsignedRelease) {
                check(omniSharedReleaseSigning.all { !it.isNullOrBlank() }) {
                    "Admin release requires explicit OMNI_SHARED_RELEASE_* signing credentials, " +
                        "or OMNI_ADMIN_UNSIGNED_RELEASE=true for a deliberately unsigned package"
                }
            }
        }
    }

    if (omniAdminUnsignedRelease &&
        Regex("^(assemble|package|bundle)(Lite|Norm|Pro|Oem)Release$").matches(name)
    ) {
        doFirst {
            error("OMNI_ADMIN_UNSIGNED_RELEASE is restricted to Admin release tasks")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// ── Auto-initialise llama.cpp git submodule before native build ──────────────
val initLlamaCppSubmodule by tasks.registering {
    val marker = file("src/main/cpp/llama.cpp/CMakeLists.txt")
    onlyIf { !marker.exists() }
    doLast {
        try {
            exec {
                workingDir = rootProject.rootDir
                commandLine("git", "submodule", "update", "--init", "--recursive", "--depth", "1")
            }
        } catch (e: Exception) {
            logger.warn("Could not initialise the llama.cpp submodule (${e.message}).")
        }
        if (marker.exists()) {
            logger.lifecycle("llama.cpp source tree present — CMake will use it (no download).")
        } else {
            // .gitmodules declares the submodule but this snapshot tracks no gitlink, so the update
            // above is a no-op. There is no stub: CMake downloads the pinned llama.cpp tag and the
            // build fails if that is impossible (see src/main/cpp/CMakeLists.txt).
            logger.lifecycle("llama.cpp submodule not populated — CMake will download the pinned release (network required).")
        }
    }
}

tasks.configureEach {
    if (name.startsWith("configureCMake") ||
        name.startsWith("buildCMake") ||
        name.startsWith("externalNativeBuild")) {
        dependsOn(initLlamaCppSubmodule)
    }
}

// ── Standard excludes the native model engine; Lite retains offline inference ──────────────────────
// llama.cpp is ~40 MB of binaries and 4+ minutes of CMake. For the Play-Store
// Standard (norm) tier does not ship local SLM inference, so we
// disable the entire externalNativeBuild pipeline for those flavor variants.
android.applicationVariants.configureEach {
    val flavor = productFlavors.firstOrNull()?.name
    if (flavor == "norm") {
        val variantName = name.replaceFirstChar { it.uppercase() }
        tasks.matching { task ->
            val n = task.name
            n == "configureCMake${variantName}" ||
            n == "buildCMake${variantName}" ||
            n == "externalNativeBuild${variantName}" ||
            n == "configureCMakeDebug[arm64-v8a]${variantName}" ||
            n == "configureCMakeRelWithDebInfo[arm64-v8a]${variantName}" ||
            n.startsWith("configureCMake${variantName}") ||
            n.startsWith("buildCMake${variantName}") ||
            n.startsWith("externalNativeBuild${variantName}")
        }.configureEach {
            enabled = false
        }
    }
}

dependencies {
    implementation(project(":neural-core"))
    constraints {
        // DataStore/AndroidX can retain an older Lite protobuf runtime. This is a
        // minimum on an existing transitive module, not another bundled SDK.
        implementation("com.google.protobuf:protobuf-javalite:4.36.2")
        // Minimums only: constraints never add Jackson to an APK that does not already contain it.
        implementation("com.fasterxml.jackson.core:jackson-core:2.23.0")
        implementation("com.fasterxml.jackson.core:jackson-databind:2.23.0")
    }
    add("oemImplementation", project(":oem-system-contract"))
    // OmniLink typed IPC + embedded-agent gateway.
    // Stable tagged OmniLink protocol shared by Workspace and connected apps.
    implementation("com.github.obieda-hussien.OmniLinkSDK:omni-link-sdk:v3.1.0")
    // Authenticated encrypted desktop/device transport (desktop_link tool). CI already stages this module.
    implementation("com.github.obieda-hussien.OmniLinkSDK:omni-link-transport:v3.1.0")

    implementation("androidx.webkit:webkit:1.17.0")
    listOf("norm", "pro", "oem", "admin").forEach { add("${it}Implementation", "org.eclipse.jgit:org.eclipse.jgit:8.0.0.202612020050-r") }
    // Direct offline PCM recognition; no Android/Google SpeechRecognizer startup sounds.
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("net.java.dev.jna:jna:5.19.1@aar")

    // ── Core & Lifecycle ──
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    // ── Compose BOM & UI ──
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)

    // ── Navigation & ViewModel ──
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // ── Data & Storage (Room + DataStore) ──
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // ── Coroutines & Serialization ──
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // ── Shizuku (The God-Mode Key) ──
    // Shizuku implementations and dependencies are compiled only for Pro/Admin.
    add("proImplementation", libs.shizuku.api)
    add("adminImplementation", libs.shizuku.api)
    add("proImplementation", libs.shizuku.provider)
    add("adminImplementation", libs.shizuku.provider)

    // ── Web Scraping & Auth ──
    implementation(libs.androidx.browser)
    listOf("norm", "pro", "oem", "admin").forEach {
        add("${it}Implementation", "com.google.android.gms:play-services-auth:22.0.0")
    }
    implementation(libs.jsoup)

    // ==========================================================
    // AI agent libraries.
    // ==========================================================
    
    // All provider/MCP/connector requests use OkHttp directly.
    implementation(libs.okhttp)
    
    // WorkManager for scheduled background work.
    implementation(libs.androidx.work.runtime.ktx)
    
    // CameraX, ML Kit, Retrofit and Window were unused. Do not ship their SDKs,
    // transitive Play Services/model assets or startup providers in any flavor.

    // ── Testing ──
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.org.json)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
}
android {
    lint {
        abortOnError = false
    }
}

dependencyCheck {
    failOnError = false
    autoUpdate = false // prevent long downloads in CI without NVD key
}

// Check the resolved graph, including indirect dependencies; shrinking an APK is
// not a substitute for keeping prohibited SDKs out of the Lite build entirely.
tasks.register("verifyLiteRuntimeDependencies") {
    group = "verification"
    doLast {
        val modules = configurations.getByName("liteReleaseRuntimeClasspath")
            .incoming.resolutionResult.allComponents.mapNotNull { it.moduleVersion }
            .map { "${it.group}:${it.name}:${it.version}" }.sorted()
        val prohibited = listOf("dev.rikka.shizuku:", "org.eclipse.jgit:",
            "androidx.camera:", "androidx.window:", "com.google.mlkit:",
            "com.google.android.gms:", "com.squareup.retrofit2:")
        val leaked = modules.filter { name -> prohibited.any(name::startsWith) }
        val report = layout.buildDirectory.file("reports/lite-runtime-dependencies.txt").get().asFile
        report.parentFile.mkdirs()
        report.writeText(modules.joinToString("\n", postfix = "\n"))
        check(leaked.isEmpty()) { "Prohibited SDKs in Lite runtime graph: $leaked" }
        logger.lifecycle("Verified ${modules.size} Lite runtime modules; report: $report")
    }
}

tasks.register("writeRuntimeDependencyInventories") {
    group = "verification"
    doLast {
        listOf("lite", "norm", "pro", "oem", "admin").forEach { flavor ->
            val modules = configurations.getByName("${flavor}ReleaseRuntimeClasspath")
                .incoming.resolutionResult.allComponents.mapNotNull { it.moduleVersion }
                .map { "${it.group}:${it.name}:${it.version}" }.distinct().sorted()
            val report = layout.buildDirectory.file("reports/runtime-dependencies/$flavor.txt").get().asFile
            report.parentFile.mkdirs()
            report.writeText(modules.joinToString("\n", postfix = "\n"))
        }
    }
}
