# Contributing

Bug reports and pull requests are welcome.

**Reporting a bug.** Include the phone model, Android version, what you did and what happened. Transcripts, recordings and logs can contain private speech, so remove anything you would not post in public.

**Sending code**
1. [Build the app](docs/BUILDING.md) and run the unit tests.
2. Keep new recorder code in the `notes` package. Touch Edge Gallery's files only when you must, so its updates stay easy to merge.
3. Give new files the Apache header, and note your change in the header of any Google file you modify.
4. If a change affects accuracy or speed, say how you measured it.

**Rules that protect people's recordings**
- Never change the `applicationId`.
- When a table changes, raise the version in `NotesDatabase.kt`, add a migration and commit the new schema file.
- Nothing recorded, transcribed or summarised may leave the phone unless the user shares it. The one exception is `NotesProvider`, which lets Remote It Up copy notes to the user's own laptop. It must never show the diary.

**Adding a model or dataset.** Its licence must allow redistribution and commercial use. Add it to `THIRD_PARTY_NOTICES.md` in the same pull request.

Contributions are accepted under the [Apache License 2.0](LICENSE). Problems in Edge Gallery itself belong in [its repository](https://github.com/google-ai-edge/gallery/issues).
