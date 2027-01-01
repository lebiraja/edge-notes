# How it works

The recorder lives in `Android/src/app/src/main/java/com/google/ai/edge/gallery/notes`. The rest is Edge Gallery with small changes to navigation, the manifest and the build.

| Package | Contents |
| :--- | :--- |
| `notes` | `NotesService` (records and runs the pipeline), `RecordActivity` (what a button hold opens) |
| `assist` | Makes the app selectable as the phone's assistant |
| `audio` | Microphone, WAV files, import |
| `pipeline` | Speakers, transcription, summary |
| `data` | Room database and files |
| `export` | PDF, and the read-only provider that Remote It Up copies notes from |
| `ui` | Screens, edge glow |

## Pipeline

Only one large step is in memory at a time. Each finished step is saved, so work continues after a crash or restart.

1. **Record.** The camcorder microphone mode at 48 kHz stereo, saved as 16 kHz mono WAV. In our phone test it picked up speech about 200 times stronger than the voice-recognition mode.
2. **Find speakers** (`SpeakerStage`, `SpeakerBatch`). Ten-second windows, each overlapping the next by half, go through pyannote segmentation in batches. CAM++ makes a voiceprint for each voice in each window, and all voiceprints are grouped at once. WeSpeaker then merges duplicates and matches named voices (`SpeakerLinker`).
3. **Transcribe** (`TranscribeStage`, `SpeechBlend`). The English model and one Indian-language model both read the audio. The more confident one is used moment by moment, with a cost for switching, so English words inside Tamil speech stay in English.
   The Indian language is chosen per speaker, by a vote between the language detector and how well each model fits (`LanguageVote`). Only a sample of each speaker is read in every enabled language.
4. **Summarise** (`SummaryStage`, `SummaryPrompt`). The transcript goes to a chat model through LiteRT-LM, on the GPU if possible and otherwise the CPU. Long meetings are split, each part becomes short notes, and the notes are combined. Short recordings of one person (`SummaryPrompt.isMemo`) are treated as voice memos: one question for the clean note and a second for the tasks, because a phone-sized model drops tasks when asked for both at once.

## Fitting the phone

`PhoneFit` sets what depends on the hardware.

- **Threads.** The first recording over 5 minutes is used to time the speech model with 2, 4, 6 and 8 threads. It stops when more threads save less than 8%, and keeps the result until Android is updated. Until then, and for the small models, it is 4 threads or fewer.
- **Memory.** Below 8 GB, speakers are analysed 4 windows at a time instead of 8, the chat model gets a 4096-token window instead of 8192, and the smallest downloaded chat model is used unless another was chosen.

The speech models are the same on every phone, and they run on the processor, not on a GPU or NPU. The Speech page shows what was chosen.

## Diary

A diary entry is a recording with `diaryDay` set, so it goes through the same pipeline. `SummaryStage` then writes it up as a diary entry instead of meeting notes.

- `Diary` has the date rules: when a day starts, which weeks need a story, and when the next reminder is due.
- `NotesService` writes waiting weekly stories after the recording queue is empty. Changing an entry deletes its week's story, so it is written again.
- `DiaryReminder` sets one exact alarm at a time, and sets it again after it fires, after a restart, an update or a clock change, and when the app opens.
- `DiaryLock` hides the diary screens behind Android's own fingerprint, face or PIN prompt. It guards the screens only; the files are protected by Android's app storage, like every other recording.
- Entries never create or change a saved voice, because Voices is not locked. `NotesRepository.removeDiaryFromVoices` clears up when a recording is moved into the diary.

## Copying to a laptop

`NotesProvider` (`content://app.edgenotes.notes`) is read only and guarded by `app.edgenotes.permission.READ_NOTES`, which Android gives only to apps signed with this app's key or Remote It Up's. A key is `<id>-<createdAt>`.

| Request | Answer |
| :--- | :--- |
| query `/notes` | `key`, `status`, `revision` and `audioBytes` of every note |
| query `/notes/<key>` | One finished note, with its transcript as JSON |
| open `/notes/<key>/audio` | The WAV file of a finished note |
| call `withdrawn` with `keys` | Which of those are now in the diary, or were moved there and then deleted |

- `LaptopNotes` has the rules. `visible` is the only gate, so lists, notes and audio cannot disagree about the diary.
- Only a note with status `DONE` can be read. Others are listed with their status, so that the laptop does not take its copy for deleted while a note is written up again.
- `revision` is a hash of what the note says, so the laptop fetches a note again only when it changed.
- `Withdrawn` saves a note's key before the note moves into the diary, and drops it after the note has moved back. A crash in between hides a note; it never shows an entry.
- `NotesRepository` announces database changes, at most every two seconds, while the app is running anyway.

## Storage

| What | Where |
| :--- | :--- |
| Audio and voice samples | `files/recordings`, `files/voices`, private to the app |
| Transcripts, summaries, weekly stories, voiceprints | `notes.db`, private to the app |
| Keys of notes moved into the diary | `files/withdrawn`, private to the app |
| Downloaded models | `Android/data/app.edgenotes/files` |

## Lock screen

As the assistant app, `NotesAssistantService` is called when power is held, including on the lock screen. It opens `RecordActivity`, a see-through window that toggles recording. `RecordActivity` is also an accessibility shortcut target, so Android can open it when both volume buttons are held; the app has no accessibility service. It shows no past notes, because anyone can see a lock screen.

## Measured accuracy

Small tests during development, so treat them as rough:

- Ten made-up meetings of one to eight people: the right number of people in nine, with about 86% of speech given to the right person.
- Picking the language of 160 single clips: 154 right.
