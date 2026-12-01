# PRO IPTV — v0.4.0

This milestone adds provider profiles and a username/password-only default-provider login flow on top of the Xtream Codes live-TV prototype.

## Features in this build
- Kotlin + Jetpack Compose dark interface
- Purple Premium vector launcher icon and purple dark palette
- Xtream Codes account authentication via `player_api.php`
- Live category and stream retrieval
- Category filtering
- Media3 / ExoPlayer playback for `.ts` live stream URLs
- HLS playback module included for compatible streams
- Wide-screen layout for Android TV and compact layout for phones/tablets
- Back action exits playback to the channel list
- Default provider portal is configured by the distributor in `DEFAULT_PROVIDER_URL` in `MainActivity.kt`; customers then enter only username and password
- Optional custom provider mode; users can save multiple provider names and portal URLs locally and reuse them
- Provider profiles are stored locally; account username/password are not persisted

## Build in Android Studio
1. Install Android Studio with Android SDK Platform 35 and JDK 17.
2. Open this folder as a project.
3. Allow Gradle sync and dependency downloads.
4. Connect an Android TV/Google TV device or Android phone.
5. Select **Build > Build Bundle(s) / APK(s) > Build APK(s)**.

APK output (after building):
`app/build/outputs/apk/debug/app-debug.apk`

## Test account
For the default-provider experience, set `DEFAULT_PROVIDER_URL` in `MainActivity.kt` to the provider portal before building the customer APK. The customer then enters only username and password. For another provider, the user selects “Başka sağlayıcı”, enters the provider name and portal URL once, and saves it. The app does not include channels, accounts or subscriptions.

## Security note
This prototype supports HTTP and HTTPS because some IPTV servers expose only HTTP endpoints. HTTP does not encrypt credentials or streams in transit. Prefer HTTPS and use only trusted networks/providers. Credentials are currently held in screen memory only and are not persisted.

## Current limitations
- This is a development milestone, not a production release.
- M3U playlist import, EPG/XMLTV, VOD, series, favorites and parental controls are not included yet. Provider portal profiles are included, but credentials are intentionally not saved.
- Some providers use non-standard Xtream endpoints or stream extensions; compatibility testing may require adjustments.
- No DRM circumvention or unauthorized stream access is implemented.

Package ID: `com.proiptv.app`
Version: `0.4.0`

## Build status
Source only. Android SDK and Gradle were unavailable in the preparation environment; no APK was compiled or device-tested.
