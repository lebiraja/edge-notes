# Changes

## Unreleased

- English spoken with an Indian accent is no longer written in Tamil, Telugu or Kannada letters, and Tamil phrases inside English speech are kept
- A new English model that makes fewer mistakes and is smaller. Get it with Update on the Speech page
- Short recordings are transcribed several times faster, because only the models a recording needs are opened
- A damaged speech model is downloaded again instead of failing the recording, and one unreadable piece no longer stops the rest
- A recording that crashes the app three times is set aside, so the others go on and it can be deleted
- Deleting a recording also deletes what had been transcribed of it so far, and leftovers from earlier deletions are removed
- Transcription finds the fastest number of processor threads for each phone, and phones with less than 8 GB of memory use smaller steps
- Its own app icon and splash screen, in place of Edge Gallery's
- Holding both volume buttons can start and stop a recording, so Edge Notes no longer has to replace the phone's assistant
- Notes and recordings can be copied to your own laptop through the Remote It Up app; the diary never is
- Diary: spoken daily entries, a 9 pm reminder, a calendar, a weekly story and a screen lock
- A named person is no longer listed again as a new speaker, and older duplicates join them
- Short recordings of one person become a clean note with a to-do list instead of meeting notes
- One side menu on every home screen, with Notes and Settings always in it and the open page highlighted

## 2026-12-23: first public version

Based on Google AI Edge Gallery 1.0.25 (commit `8f9a716b`).

Added
- Recorder with a power-button hold, lock-screen controls and an edge glow
- Transcription in six languages, with English mixed into the others
- Speaker separation, and voices that keep their names between recordings
- English summaries, including long meetings summarised in parts
- PDF and text export, audio import
- Recovery: each finished step is saved, and recording stops safely when storage runs out

Changed from Edge Gallery
- The app opens on Notes; Edge Gallery's home is in the side menu
- App id `app.edgenotes` and name "Edge Notes", so both apps can be installed
- arm64 only by default
- Recordings, transcripts and voiceprints are excluded from cloud backup
- Removed Google's Pages, benchmark and discussion workflows; moved its documents to `docs/upstream`
