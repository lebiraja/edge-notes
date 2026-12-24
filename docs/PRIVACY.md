# Privacy

**Your recordings stay on your own devices.** Recording, transcription, speaker matching and summaries all run on the phone. The recorder code has no server and uploads nothing. The one way out besides sharing is copying notes to your own laptop, described below.

## What is stored

Audio, transcripts, summaries, and for each voice a short sample and a voiceprint (numbers describing how the voice sounds). They are private to the app and excluded from Android's cloud backup. They are not separately encrypted, so they rely on your phone's own encryption and lock.

The diary also asks for your fingerprint, face or PIN before it opens. That hides the screens from someone holding your unlocked phone; it does not encrypt the files.

Delete a recording from its menu, and remove a voice with **Forget** under **Voices**. Uninstalling deletes everything.

## Copying to your laptop

If the Remote It Up app is installed on the same phone, it can read your notes and copy them to your own laptop over its encrypted link, once the transcript and summary are finished. There is no cloud service in between.

- **Copied:** titles, summaries, transcripts with speaker names, and the audio.
- **Never offered:** the diary, weekly stories, voiceprints and voice samples.
- **Moved to the diary later:** the note is no longer offered, and Remote It Up is told that it was withdrawn so that the laptop's copy can be removed. For this the app remembers the note's number and recording time, even after you delete it.
- **Who can read:** only apps signed with Edge Notes' own key or Remote It Up's. Android refuses every other app, and nothing can be changed or deleted this way.

Copies on the laptop are outside this app's control, including after you delete a note here or uninstall the app.

## When the app uses the internet

- **Model downloads** from Hugging Face, which sees your IP address like any website.
- **Edge Gallery features**, such as its model list and skills you choose to use. These follow Google's code, not ours.
- **Google's libraries.** Edge Gallery includes Firebase Analytics and ML Kit. This repository has no Firebase configuration, but during testing the app was still seen contacting `firebaselogging.googleapis.com`. We have not confirmed exactly what those requests contain. None of the recorder's code sends anything to them.
- **Sharing**, when you choose to share a PDF or text with another app.

## Other people

Voice matching remembers people across recordings. Ask before recording someone, and use **Forget** if they do not want to be recognised.
