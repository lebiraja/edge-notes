# Privacy

**Your recordings stay on your phone.** Recording, transcription, speaker matching and summaries all run locally. The recorder code has no server and uploads nothing.

## What is stored

Audio, transcripts, summaries, and for each voice a short sample and a voiceprint (numbers describing how the voice sounds). They are private to the app and excluded from Android's cloud backup. They are not separately encrypted, so they rely on your phone's own encryption and lock.

Delete a recording from its menu, and remove a voice with **Forget** under **Voices**. Uninstalling deletes everything.

## When the app uses the internet

- **Model downloads** from Hugging Face, which sees your IP address like any website.
- **Edge Gallery features**, such as its model list and skills you choose to use. These follow Google's code, not ours.
- **Google's libraries.** Edge Gallery includes Firebase Analytics and ML Kit. This repository has no Firebase configuration, but during testing the app was still seen contacting `firebaselogging.googleapis.com`. We have not confirmed exactly what those requests contain. None of the recorder's code sends anything to them.
- **Sharing**, when you choose to share a PDF or text with another app.

## Other people

Voice matching remembers people across recordings. Ask before recording someone, and use **Forget** if they do not want to be recognised.
