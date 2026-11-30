plugins {
    id("com.android.application")
    // The Flutter Gradle Plugin must be applied after the Android and Kotlin Gradle plugins.
    id("dev.flutter.flutter-gradle-plugin")
}

// Push needs the Firebase project's file (android/app/google-services.json of project campusstay-fpt-7e4f4, never
// committed); without it the app builds and simply does not register for push.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

android {
    namespace = "vn.fpt.campusstay.student"
    compileSdk = flutter.compileSdkVersion
    ndkVersion = flutter.ndkVersion

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        applicationId = "vn.fpt.campusstay.student"
        // Android 8.0 (API 26) or later, like the native app it replaces.
        minSdk = maxOf(26, flutter.minSdkVersion)
        targetSdk = flutter.targetSdkVersion
        versionCode = flutter.versionCode
        versionName = flutter.versionName
    }

    // The team's shared debug key: Google accepts the app's ID tokens only from an APK signed with a key whose SHA-1
    // is an Android OAuth client of the Google Cloud project, so every developer's build signs with this one file
    // instead of their own ~/.android/debug.keystore.
    // SHA-1 3D:52:BC:AE:0E:74:E2:B2:A9:E3:E9:2B:29:77:39:EB:03:A3:CB:DD. It only signs debug and demo builds; the
    // Play Store upload key stays out of Git (key.properties).
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            // Signed with the debug key until the app is published: `flutter build apk --release` works for demos.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

flutter {
    source = "../.."
}
