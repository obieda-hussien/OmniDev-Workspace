plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.whatsapp"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.whatsapp"
        minSdk = 24
        targetSdk = 36
    }
}

androidComponents {
    beforeVariants(selector().withBuildType("release")) { it.enable = false }
}

dependencies {
    implementation(libs.androidx.core.ktx)
}
