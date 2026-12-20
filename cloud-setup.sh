#!/usr/bin/env bash
# Setup script for the Claude Code cloud environment (paste into the environment's
# "Setup script" box). Installs the Android SDK so the session can build the APK.
# Needs dl.google.com in the environment's Allowed domains (Network access: Limited).
set -uo pipefail
# Never block the session: if anything fails, the GitHub Actions workflow builds the APK instead.
install_sdk() {
set -e

export ANDROID_HOME=/opt/android-sdk
mkdir -p "$ANDROID_HOME/cmdline-tools"
cd /tmp
# Command-line tools (version may change; see developer.android.com/studio#command-line-tools-only)
curl -fsSL -o cmdtools.zip https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
unzip -q cmdtools.zip -d "$ANDROID_HOME/cmdline-tools"
mv "$ANDROID_HOME/cmdline-tools/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest"
yes | "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --licenses > /dev/null
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" "platform-tools" "platforms;android-35" "build-tools;35.0.0" > /dev/null

cat >> /etc/profile.d/android.sh <<'EOF'
export ANDROID_HOME=/opt/android-sdk
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
EOF
echo "Android SDK ready"
}
install_sdk || echo "Android SDK install failed; build the APK with GitHub Actions instead"
exit 0
