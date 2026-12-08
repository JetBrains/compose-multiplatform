#!/bin/bash
set -euo pipefail

ANDROID_PLATFORM=android-37.0
ANDROID_BUILD_TOOLS=37.0.0
ANDROID_CMD_TOOLS_VERSION=13114758

downloadLinuxSDK() {
    mkdir -p "out"
    curl --silent --show-error -o out/commandlinetools-linux.zip https://dl.google.com/android/repository/commandlinetools-linux-${ANDROID_CMD_TOOLS_VERSION}_latest.zip
    unzip -o -d out/android-sdk-linux out/commandlinetools-linux.zip
    rm out/commandlinetools-linux.zip
    echo y | "out/android-sdk-linux/cmdline-tools/bin/sdkmanager" --sdk_root=out/android-sdk-linux --channel=1 "platform-tools" "platforms;$ANDROID_PLATFORM" "build-tools;$ANDROID_BUILD_TOOLS"
    echo y | "out/android-sdk-linux/cmdline-tools/bin/sdkmanager" --sdk_root=out/android-sdk-linux --licenses > /dev/null
    export ANDROID_HOME=$PWD/out/android-sdk-linux
}

downloadMacOsSDK() {
    mkdir -p "out"
    curl --silent --show-error -o out/commandlinetools-mac.zip https://dl.google.com/android/repository/commandlinetools-mac-${ANDROID_CMD_TOOLS_VERSION}_latest.zip
    unzip -o -d out/android-sdk-darwin out/commandlinetools-mac.zip
    rm out/commandlinetools-mac.zip
    echo y | "out/android-sdk-darwin/cmdline-tools/bin/sdkmanager" --sdk_root=out/android-sdk-darwin --channel=1 "platform-tools" "platforms;$ANDROID_PLATFORM" "build-tools;$ANDROID_BUILD_TOOLS"
    echo y | "out/android-sdk-darwin/cmdline-tools/bin/sdkmanager" --sdk_root=out/android-sdk-darwin --licenses > /dev/null
    export ANDROID_HOME=$PWD/out/android-sdk-darwin
}

if [[ "$OSTYPE" == "linux-gnu"* ]]; then
    downloadLinuxSDK
elif [[ "$OSTYPE" == "darwin"* ]]; then
    downloadMacOsSDK
elif [[ "$OSTYPE" == "cygwin" ]]; then
    echo "Please download Android SDK manually (https://developer.android.com/studio)"
elif [[ "$OSTYPE" == "msys" ]]; then
    echo "Please download Android SDK manually (https://developer.android.com/studio)"
elif [[ "$OSTYPE" == "win32" ]]; then
    echo "Please download Android SDK manually (https://developer.android.com/studio)"
else
    echo "Unknown OS"
fi

# Export ANDROID_HOME as for other build steps
echo "ANDROID_HOME=$ANDROID_HOME"
echo "##teamcity[setParameter name='env.ANDROID_HOME' value='$ANDROID_HOME']"
