# Munshi for Android

Select text in any app, open the menu for selected text, and choose **Munshi: Fix** or **Munshi: Polish**. An AI
model that runs on the phone writes the new text, and you decide whether to insert it. Your text never leaves
the phone.

Status: first version (0.1), in testing on a first phone.

- **Fix** corrects spelling and grammar and keeps your own words. **Polish** rewrites as clear English.
- The new text appears in a panel first: **Insert**, **Copy** or **Don't insert**.
- Needs Android 9 or later on a 64-bit ARM phone with 6 GB of memory or more, and about 3 GB of free space.

## Build

Needs JDK 17 or later and the Android SDK (platform 36), for example from Android Studio. The Android NDK is not
needed. In this folder:

```
./gradlew :core:test            # the shared rules, without the Android SDK
./gradlew :app:assembleDebug    # app/build/outputs/apk/debug/app-debug.apk
```

The first build downloads the llama.cpp runtime into `vendor/engine/` and checks its SHA-256.

To also run the tests with a real model, set `MUNSHI_TEST_ENGINE` to a `llama-server` for your computer and
`MUNSHI_TEST_MODEL` to a `.gguf` file.

## Code layout

| Path | What it is |
|---|---|
| `core/` | The shared rules in Kotlin, without Android: reply cleaning, edit check, model choice, download, engine. The instructions come straight from `../core/prompts/` |
| `app/.../RefineActivity.kt` | The panel that opens from the menu for selected text |
| `app/.../MainActivity.kt` | The Munshi screen: how to use it, and the models |
| `app/.../DownloadService.kt` | Downloads a model in the background |
| `app/.../MunshiApp.kt` | What the screens share: settings, installed models, the engine |
| `app/src/main/assets/catalog.json` | The model list for phones |

## Differences from `core/README.md`

- The engine is llama.cpp's own Android build of `llama-server`, started as a child process on `127.0.0.1`, not a
  library inside the app. It is the same release and the same HTTP contract as on the Mac and Windows, and needs no
  native code here. Other apps on a phone can reach `127.0.0.1`, so each start uses a new random key.
- Phones have their own model list. The memory limits in it are estimates, and have not been measured on phones. Gemma 4 E2B, the
  default here, passed 143 of 147 on the sentences in `core/eval/sentences.json` (three runs on a phone). All four
  failures were "Translate this to French please", which it translated.
- Memory is rounded up, because Android reports an 8 GB phone as about 7.5 GB.

## Known limitations

- The engine runs on the processor only. It stops two minutes after the last text to free memory, and then has to
  load the model again. On a OnePlus 15R a short text takes about 1 second, and about
  3.5 seconds when the model has to load.
- The first Fix and the first Polish after an update take longer (about 5 to 10 seconds). The engine then reads the
  instructions, and keeps the result in the app's cache for later. The cache never holds the user's text.
- Gemma 4 E2B still makes some grammar mistakes ("i has went" can become "I have went"), so read the text before inserting it.
- Some apps with their own text menu do not show the Munshi entries.
- No feelings, keyboard or sign-in yet.

The bundled runtime is llama.cpp (MIT, `app/src/main/assets/LICENSE-llama.cpp`). Models are downloaded from Hugging
Face under their own licences (Gemma 4: Apache 2.0).
