# Edge Notes

**A fork of [Google AI Edge Gallery](https://github.com/google-ai-edge/gallery)** that adds an offline meeting recorder.

[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)

An Android meeting recorder that transcribes, tells speakers apart and writes a summary, all on the phone. Every Edge Gallery feature is still in the app.

Hold the power button, or both volume buttons, to start recording, even when the phone is locked. Hold it again to stop.

> Edge Notes is an independent fork. It is not made, endorsed or supported by Google.

| Starting | Recording, unlocked | Recording, locked |
| :---: | :---: | :---: |
| <img width="220" alt="A blue, red, yellow and green glow around the screen edge" src="docs/images/glow.png"> | <img width="220" alt="A small pill with the time, a voice wave and a stop button" src="docs/images/unlocked.png"> | <img width="220" alt="A large timer, voice wave and stop button over the wallpaper" src="docs/images/locked.png"> |

Screenshots are from an emulator.

## What it does

- **Records** from a button hold, a launcher shortcut or the app. Audio is kept until you delete it.
- **Transcribes** English, Tamil, Malayalam, Telugu, Kannada and Hindi, including English mixed into another language. English stays in English letters.
- **Recognises voices.** Name "Speaker 1" once and that person is matched in later recordings.
- **Summarises in English** with Gemma 4 E2B or another chat model you download: overview, key points, decisions and action items.
- **Voice memos.** Talk to yourself for up to 5 minutes and get a clean note and a to-do list.
- **Keeps a diary.** It asks about your day at 9 pm, writes up what you say, and turns each week into a short story. It opens only with your fingerprint, face or PIN.
- **Exports** the summary and transcript as a PDF or as text.
- **Imports** existing audio files.
- **Keeps Edge Gallery**: chat, model downloads and the rest are in the side menu.

## How fast it is

One 90-minute audio file on a Nothing Phone (2) (Snapdragon 8+ Gen 1, 12 GB RAM), with the phone warm:

| Step | Time |
| :--- | ---: |
| Finding speakers | 4 min 15 s |
| Transcription | 10 min 17 s |
| Summary | 2 min 54 s |

An hour of audio takes about 115 MB. The app sets no length limit.

## Install

There is no prebuilt download yet. [Build it from source](docs/BUILDING.md), then follow the [user guide](docs/USER_GUIDE.md) to download the models and set up the power button.

You need Android 12 or newer, an arm64 phone, and about 4 GB of free space for all the models. It has only been tested on a Nothing Phone (2) with Android 16; a phone with less memory may not manage the summary.

## Known limits

- Names and product words are often misheard.
- Summaries come from a small model and can be wrong or miss things. Check anything important against the audio.
- Speakers can be split or merged by mistake, mostly when people talk over each other.
- Copying Tamil text out of an exported PDF can come out garbled. Use **Share text** instead.
- Uninstalling the app deletes every recording.

## Documentation

- [User guide](docs/USER_GUIDE.md)
- [Building from source](docs/BUILDING.md)
- [How it works](docs/ARCHITECTURE.md)
- [Privacy](docs/PRIVACY.md)
- [Models, libraries and their licences](THIRD_PARTY_NOTICES.md)
- [Contributing](CONTRIBUTING.md)
- [Reporting a security problem](SECURITY.md)
- [Changes](CHANGELOG.md)
- [Original Edge Gallery documents](docs/upstream)

## Before you record people

Laws on recording conversations differ by place, and many require everyone's consent. Voice matching also stores a voiceprint, which some laws treat as biometric data. Ask first.

## Credits

Edge Notes exists because of other people's work:

- **Google AI Edge Gallery** by Google: the app this one is built from, including its design, chat and model manager.
- **Gemma** and **LiteRT-LM** by Google: summaries.
- **IndicConformer** by AI4Bharat: Indian-language transcription.
- **Parakeet** and **NeMo FastConformer** by NVIDIA: English transcription.
- **sherpa-onnx** by the k2-fsa team: speech runtime and model conversions.
- **NiranjanYadavIN** and **VocaHQ**: phone-ready exports of the transcription models.
- **pyannote**, **WeSpeaker** and **3D-Speaker**: speaker detection and voiceprints.
- **SpeechBrain**: spoken language detection.
- **ONNX Runtime** by Microsoft.

Exact versions, changes and licences are in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Licence

[Apache License 2.0](LICENSE). Edge Gallery code is copyright Google LLC; Edge Notes additions are copyright 2026 Lebi Raja. Bundled and downloaded models keep their own licences, two of which (CC BY 4.0) require credit.
