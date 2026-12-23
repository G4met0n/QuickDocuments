# Contributing to QuickDocuments

Thank you for your interest in contributing to QuickDocuments (`QDocs`)!

## Prerequisites
- Android Studio (or Android SDK with API 35/36 installed)
- JDK 17+

## Building & Running Tests

```bash
# Run unit tests across all modules
./gradlew testDebugUnitTest

# Build a debug APK
./gradlew :app:assembleDebug

# Build a minified release APK (uses debug key unless RELEASE_KEYSTORE_* env vars are set)
./gradlew :app:assembleRelease
```

## Guidelines
- **100% offline & privacy-first:** Do not add `INTERNET` permissions, analytics, trackers, or third-party cloud dependencies.
- **No personal data or secrets:** Never commit signing keystores (`*.jks`, `*.keystore`), `local.properties`, local file paths, or real user documents/screenshots.
- **Pull requests:** Fork the repository, create a feature branch, add or update unit tests for your changes, verify `./gradlew testDebugUnitTest` passes, and open a pull request describing what changed and why.
