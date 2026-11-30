.PHONY: phone

# Agents: after implementing a change the user asked for, run this to send the APK without asking.
# Build the unstable debug APK (com.futo.platformplayer.d) and send it to the phone over Tailscale (PHONE=samtab for the tablet).
phone:
	apk-to-phone . :app:assembleUnstableDebug app/build/outputs/apk/unstable/debug/app-unstable-arm64-v8a-debug.apk
