# Third-party notices

Full texts of licences other than Apache 2.0 are in [`third_party/licenses`](third_party/licenses). The Apache 2.0 text is in [`LICENSE`](LICENSE).

## Base project

[Google AI Edge Gallery](https://github.com/google-ai-edge/gallery), copyright Google LLC, Apache 2.0, from commit `8f9a716b`. Its full git history is kept in this repository. Modified files say so in their header. Edge Gallery has its own dependencies; the app lists them under its open-source licences screen.

## Bundled in this repository

Paths are under `Android/src/app/`.

| File | What it is | Source | Licence | Changes |
| :--- | :--- | :--- | :--- | :--- |
| `src/main/assets/speech/segmentation.onnx` | pyannote segmentation 3.0: who is speaking when | [pyannote](https://huggingface.co/pyannote/segmentation-3.0), ONNX export by [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) | MIT | None |
| `src/main/assets/speech/speaker_fast.onnx` | CAM++ `zh_en_16k-common_advanced`: voiceprints for grouping | [3D-Speaker](https://github.com/modelscope/3D-Speaker), ONNX export by sherpa-onnx | Apache 2.0 | Renamed |
| `src/main/assets/speech/speaker.onnx` | ResNet34-LM trained on VoxCeleb: voiceprints for matching | [WeSpeaker](https://huggingface.co/Wespeaker/wespeaker-voxceleb-resnet34-LM), ONNX export by sherpa-onnx | CC BY 4.0 | Renamed |
| `src/main/assets/speech/lid.onnx` | ECAPA-TDNN spoken language detector | [SpeechBrain VoxLingua107](https://huggingface.co/speechbrain/lang-id-voxlingua107-ecapa) | Apache 2.0 | Converted to ONNX and limited to six languages, with [`export_language_id.py`](tools/models/export_language_id.py) |
| `src/main/assets/speech/features.onnx` | Audio features, no trained weights | This project, [`export_features.py`](tools/models/export_features.py) | Apache 2.0 | |
| `src/main/assets/speech/tokens_*.txt` | Token lists of the transcription models below | Same as those models | MIT, CC BY 4.0 | Renamed |
| `libs/sherpa-onnx-static-2.0.4.aar` | Speech runtime | [sherpa-onnx 2.0.4](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4) | Apache 2.0; contains ONNX Runtime (MIT) | Renamed |

## Downloaded by the app

| Model | Source | Licence |
| :--- | :--- | :--- |
| IndicConformer CTC for Tamil, Malayalam, Telugu, Kannada and Hindi | [AI4Bharat](https://github.com/AI4Bharat/IndicConformerASR), 8-bit ONNX exports by [NiranjanYadavIN](https://huggingface.co/NiranjanYadavIN/indicconformer-sherpa-onnx) | MIT (model), Apache 2.0 (export repository) |
| Parakeet TDT-CTC 110M for English, CTC branch | [NVIDIA](https://huggingface.co/nvidia/parakeet-tdt_ctc-110m), ONNX export by [csukuangfj](https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000), made 8-bit by [VocaHQ](https://huggingface.co/VocaHQ/sherpa-onnx-nemo-parakeet-tdt-ctc-110m-en-int8) | CC BY 4.0 |
| FastConformer CTC for English (`sherpa-onnx-nemo-fast-conformer-ctc-en-24500`), no longer offered but still used where it was already downloaded | [NVIDIA NeMo](https://github.com/NVIDIA/NeMo), via sherpa-onnx and the same export repository | CC BY 4.0, as stated by the export repository |
| Gemma 4 E2B | [Google, LiteRT-LM build](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm) | Apache 2.0 |

Other chat models offered by Edge Gallery have their own terms, shown on their model pages.

## Libraries added to Edge Gallery

- [ONNX Runtime](https://github.com/microsoft/onnxruntime) 1.28.0, copyright Microsoft Corporation, MIT
- [AndroidX Room](https://developer.android.com/jetpack/androidx/releases/room) 2.8.4, Apache 2.0

## Test data

`src/test/resources/*.json` holds model outputs and voiceprints computed from [FLEURS](https://huggingface.co/datasets/google/fleurs) clips (Google, CC BY 4.0). No audio is included.

## Names

Google, Gemma, Android and other names belong to their owners and are used only to say what this project is built from. The app icon is our own and is under the same licence as the code.
