# Storia by DSK

**Chat with AI characters and play interactive illustrated stories — everything runs on your Android phone.**

[Español](README.es.md)

## Screenshots
<p align="center">
<img src="docs/screenshots/01.jpg" width="23%" />
<img src="docs/screenshots/02.jpg" width="23%" />
<img src="docs/screenshots/03.jpg" width="23%" />
<img src="docs/screenshots/04.jpg" width="23%" />
</p>

## Features
- **Chat** with characters you create (or let the AI invent): streaming replies, long-term memory with automatic summaries, a character voice, and "illustrate this message" to draw the scene. Search, sort, rename and export every chat.
- **Assistant**: the bare model, no system prompt or characters, for any other task. Saved conversations with search, sort, favorites, folders, password lock and export; type what you want and turn it into an **image** or **audio** with two buttons above the text box (also per bubble).
- **Interactive stories**: the AI narrates, offers options and you can also write your own action. Structured turns (grammar-constrained JSON), world and characters generated from one idea (random premise, custom genre), options for the protagonist (gender, name), length, complexity, difficulty and narration person, undo, automatic summary so it never forgets, optional illustration of each turn, cover and character portraits. Tap a story character to read their profile and **chat with them**. Real-time status while it thinks.
- **Voices**: on-demand text-to-speech (Supertonic 3, 31 languages, 10 voices). Voice gender matches the character; stories read dialogues with each character's own voice.
- **Images**: SDXS in one diffusion step (about 8 s per image on a flagship phone). **Improve faces** (GFPGAN) from the full-screen viewer, with a before/after slider and zoom; keep it and every place that shows the image is updated.
- **Export**: PDF book (generated cover, characters, images and chapters), plain-text chats and stories, and a complete ZIP with audios, PDF, images and texts. Save images to the phone gallery.
- Gallery with search, sort and rename; full-screen viewer with pinch zoom. Save images at 2× or 4× with on-device upscaling (Real-ESRGAN).
- Favorites and folders for chats, stories and characters; **backup** to a `.storia` file (export / import, also opened from other apps); a performance report you can copy for support; an **AI performance** screen with a fixed speed test per model (text, image, voice), live console and comparison; a **journal** of places and clues in every story.
- **Model picker** with cards (speed, size, uncensored/official, languages), multi-select delete for chats, stories and characters, a name/idea registry to keep generated names varied (clearable in Settings), automatic memory release before heavy AI jobs, and a performance mode for the model threads.
- **Model search**: browse text models (GGUF) on Hugging Face from inside the app, sorted by newest, oldest or size, with a maximum-size filter, file sizes and a fit-in-your-RAM hint. Several downloads at once with live progress bars; once downloaded they appear as one more card. The model manager has a compact or detailed view and a separate sort for each type of model.
- English / Spanish, light / dark / OLED, portrait mode, live timers on everything the AI does, stop buttons, background jobs with a notification.

## Privacy and AI content
All inference happens **on the device**: your chats, stories, images and voices are never uploaded. The app uses the internet only to download AI models (on demand, SHA-256 verified, Wi-Fi only by default). No ads, analytics or telemetry.
The default language model is **uncensored** (Llama 3.2 3B abliterated): it does not refuse requests, so you are responsible for what you create. Requests that involve minors in sexual contexts are blocked. See [NOTICE](NOTICE) for the licenses and use restrictions of every model.

## AI models
Models are **not** in the APK or in the repository (one small exception: the 2.4 MB Real-ESRGAN upscaler ships in the app). The catalog is data (`app/src/main/assets/models.json`, pinned URLs + SHA-256); files come from their original source and from the repository's [`models-v1` release](https://github.com/dskmusic/storia/releases/tag/models-v1).

| Role | Model | Size |
|---|---|---|
| Text (default, recommended) | Llama 3.2 3B (abliterated), Q4_0 | 1.9 GB |
| Text (alternatives) | Qwen3 1.7B (abliterated, faster; good for stories), Gemma 3 1B, LFM2.5 1.2B (Q4), Llama 3.2 1B (Q8, official filters; optional, enable in Settings) | 0.7–1.1 GB |
| Voice | Supertonic 3 (int8) | 145 MB |
| Images | SDXS 512 (fp16) | ~1.3 GB |
| Faces | SCRFD + ArcFace + GFPGAN (+ inswapper, non-commercial) | ~1.1 GB |

Requirements: Android 8+ (arm64) and **8 GB of RAM or more** recommended. Reference speed on a Xiaomi 14T Pro: about 15 tokens/s writing, 30 tokens/s reading the prompt.

## Build
Open the folder in Android Studio and press ▶, or run `./gradlew assembleDebug`. Only `arm64-v8a` is built. The language runtime is llama.cpp (prebuilt libraries) with a small JNI layer in `app/src/main/cpp`; voice, image and face models run on ONNX Runtime.

## Release
GitHub → Actions → **Build release APK** builds the signed APK and AAB (secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`).

## Architecture
Kotlin + Jetpack Compose (Material 3). `ui` screens · `llm` engine, runners for chat and stories, memory · `tts` speech · `ai` image, face and model management · `data` JSON persistence · `export` PDF / ZIP / text.

## License
Apache 2.0 — see [LICENSE](LICENSE) and [NOTICE](NOTICE). Made with ❤️ by [DSK](https://www.dskmusic.com/dsk_dev_redirect.php) · dskmusicapps@gmail.com
