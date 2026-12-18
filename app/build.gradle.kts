plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.lsi.netconfd"
    ndkVersion = "28.2.13676358"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.lsi.netconfd"
        minSdk = 24
        targetSdk = 36
        versionCode = 5
        versionName = "0.4"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.constraintlayout)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
val bundleYang by tasks.registering(Sync::class) {
    from(rootProject.file("mobile/yang"))
    from(rootProject.file("../yuma123-2.15/netconf/modules")) {
        include("ietf/**/*.yang", "ietf-derived/**/*.yang", "netconfcentral/**/*.yang", "yuma123/**/*.yang")
    }
    into(layout.buildDirectory.dir("generated/yangAssets/modules"))
}
android.sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/yangAssets").get().asFile)
tasks.named("preBuild") { dependsOn(bundleYang) }
