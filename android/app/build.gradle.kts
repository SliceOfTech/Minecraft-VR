plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "org.opencardboardlink.mcvr"
    compileSdk = 35
    ndkVersion = "27.0.12077973"
    defaultConfig {
        applicationId = "org.opencardboardlink.mcvr"
        minSdk = 23
        targetSdk = 23
        versionCode = 1
        versionName = "0.1.0"
        // Only 32-bit, as the old versions of the game are: the library is loaded into the game's process.
        ndk { abiFilters += "armeabi-v7a" }
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_static" } }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    // The libraries must be files on the phone, so that the game and the helper can load them.
    packaging { jniLibs { useLegacyPackaging = true } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    lint { disable += "ExpiredTargetSdkVersion" }
}
dependencies { testImplementation("junit:junit:4.13.2") }
