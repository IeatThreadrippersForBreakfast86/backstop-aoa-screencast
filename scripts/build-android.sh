#!/usr/bin/env bash
# Build the Backstop AOA Screencast Android APK without Android Studio.
# Needs JDK 17 and the Android SDK (platform 35, build-tools 35.0.0).
# The app uses only Android platform APIs: no AndroidX, no Google Play services.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${ROOT}/android"

if [[ -z "${ANDROID_HOME:-}" && -z "${ANDROID_SDK_ROOT:-}" ]]; then
    for candidate in "${HOME}/Android/Sdk" "${HOME}/android-sdk" "/opt/android-sdk"; do
        if [[ -d "${candidate}" ]]; then
            export ANDROID_HOME="${candidate}"
            export ANDROID_SDK_ROOT="${candidate}"
            break
        fi
    done
fi

if [[ -z "${ANDROID_HOME:-}" && -z "${ANDROID_SDK_ROOT:-}" ]]; then
    echo "Set ANDROID_HOME to your Android SDK directory (it must contain platforms/android-35)." >&2
    exit 1
fi

if [[ -f gradle/wrapper/gradle-wrapper.jar ]]; then
    chmod +x ./gradlew
    ./gradlew --no-daemon assembleDebug "$@"
else
    # The wrapper jar is a binary file. Android Studio regenerates it, or you can use a
    # system Gradle 8.9 install instead.
    if ! command -v gradle >/dev/null 2>&1; then
        echo "No Gradle wrapper jar and no gradle command. Open android/ in Android Studio," >&2
        echo "or install Gradle 8.9, or run: cd android && gradle wrapper --gradle-version 8.9" >&2
        exit 1
    fi
    gradle --no-daemon assembleDebug "$@"
fi

mkdir -p "${ROOT}/dist"
cp -f app/build/outputs/apk/debug/app-debug.apk "${ROOT}/dist/Backstop-AOA-Screencast-debug.apk"

echo
echo "APK: ${ROOT}/dist/Backstop-AOA-Screencast-debug.apk"
echo "Install it on the phone by copying the file and tapping it, or with your preferred"
echo "normal APK installer. Backstop AOA Screencast does not use ADB."
echo "The application ID is org.backstop.aoascreencast."
