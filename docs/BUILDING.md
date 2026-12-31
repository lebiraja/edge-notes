# Building

You need JDK 17 or newer, the Android SDK with platform 37, about 10 GB of disk space and 8 GB of free memory.

```sh
git clone https://github.com/lebiraja/edge-notes.git
cd edge-notes/Android/src
./gradlew :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

The small speech models are in the repository, so the clone is about 170 MB. The larger ones are downloaded inside the app.

| Option | Effect |
| :--- | :--- |
| `-Pemulator` | Builds for an x86_64 emulator instead of an arm64 phone |
| `-PtestCopy` | Builds `app.edgenotes.test`, which installs beside the real app and never touches its recordings |

## Tests

```sh
./gradlew :app:testDebugUnitTest
```

These check speaker grouping and mixed-language text against reference results, plus language choice, summary parsing, PDF text, the diary's dates and what a laptop may copy. They do not run the models.

## Signing

Without a key of your own, the build uses your computer's debug key. Android only installs an update over an app signed with the same key, so a build from another computer will not update yours, and uninstalling to get around that deletes all recordings.

To use a permanent key, create a folder called `signing` **next to** the cloned repository, never inside it, containing `edgenotes.jks` and `keystore.properties`:

```properties
storePassword=...
keyAlias=...
```

The key must use the same password as the keystore. Back it up; it cannot be replaced.

## Models that need a Hugging Face login

The recorder's models do not need one. Some Edge Gallery chat models do; see [Google's notes](upstream/DEVELOPMENT.md).

## Rebuilding the bundled models

`lid.onnx` and `features.onnx` were made with the scripts in `tools/models`. They are the original working scripts: they expect a `models` and `data` folder laid out as in the code and need PyTorch, torchaudio, SpeechBrain and ONNX Runtime.

## Merging Edge Gallery updates

```sh
git remote add upstream https://github.com/google-ai-edge/gallery.git
git fetch upstream
git merge upstream/main
```

Conflicts should be limited to the few files marked "Modified in 2026" in their headers.
