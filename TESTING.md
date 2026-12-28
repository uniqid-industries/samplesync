# Still to test

What the automated tests can't cover: these need a real phone and a real MPC Sample. Tick an item once it worked, with the version, and add what new versions bring.

## Samples (up to version 0.10)

- [x] On MPC shows a label with the source of each sample, and the player shows the pack and `on phone` (0.11: folders and a shared zip)
- [x] The MPC doesn't show `.samplesync-origins` (0.11.1)
- [x] After a sync, `.samplesync-origins` is on the card and complete (0.11.1: **REMOVE FROM PHONE** had nothing to add)
- [ ] **REMOVE FROM PHONE** with origins that are not on the card yet: it writes them first
- [x] The labels are still there after the samples are gone from the phone (0.11.2)
- [x] A sync since version 0.9, and the list in New with samples in it (0.11.1)
- [x] Switching the MPC off with its own button right after a sync: the new samples are complete after a restart (0.11.3)
- [x] Skipped: **SKIP** and **UNSKIP** (0.11.3)
- [x] Skipped: samples that are no longer on the MPC (0.11.3)
- [x] The last known list in On MPC, without a connection (0.11.3)
- [x] Moving several samples at once, and **UNDO** (0.11.1)
- [x] Keeping a sample in its folder through **MOVE** (0.11.3)
- [x] A saved project that uses a sample which is then moved (0.11.3)
- [x] Sharing from other apps, such as a browser and a file manager (0.11.3)
- [ ] AIFF, FLAC, MP3 and OGG on the MPC
- [ ] How well the categories are guessed for packs that are not from Splice

## Exports and files (version 0.11)

- [x] Exports lists everything in the Export folder, newest first, with the right dates (0.11.3)
- [x] The way real exports are put in folders fits the groups in the list (0.11, but see below)
- [x] An export plays, also after moving the slider, and stops at the end (0.11)
- [x] A sample in On MPC plays without a noticeable wait (0.11.3)
- [x] **SHARE** one export to another app (0.11)
- [x] **SHARE** several exports at once (0.11.2)
- [x] **SAVE** one export (0.11)
- [x] **SAVE** a folder of stems; they are in `Music/MPC Exports` (0.11.2)
- [x] **STOP** during **SAVE**, and unplugging the cable during it: no half file is left (0.11.3)
- [x] Saving the same export twice gives one file (0.11.2)
- [x] Listening to an export during a sync (0.11.3)
- [x] All files on the card: opening folders and going back (0.11)
- [x] All files on the card: sharing a project file (0.11.3)
- [x] SampleSync as a source in Android's file picker (0.11.1)
- [x] The message in the file picker when the MPC is not connected (0.11.3)

## Found while testing

- [x] Sharing to Gmail failed in 0.11, while Drive worked: Gmail asks for the file from its main thread, where Android forbids network use. Fixed in 0.11.1.
- [x] The name of a zip took much room from the name of the sample in On MPC. Narrower in 0.11.1.
- [x] In Exports the stems of a song stood above its mixes. Fixed in 0.11.1.
- [x] Opening a folder in All files on the card took a few seconds, because every folder made a new connection. Fixed in 0.11.3.
- [ ] Right after plugging in the cable the app may briefly say RESTART YOUR MPC, when the MPC's network address takes longer than four seconds. It then connects by itself.
- [x] **REMOVE FROM PHONE** with files from folders and shared samples together: Android only asks about the files (29 of 76), while the app's own copies of the shared samples would go with them, for good. Since 0.11.2 the app names both first.
- [x] On MPC shows source and pack below each name (0.11.2).
- [x] A shared M4A got the name of an MP3, because the other app said so, and did not play well on the MPC. Since 0.11.4 the app looks at the content and refuses M4A and AAC with an explanation.

## The move to Gradle, Kotlin and Compose

The app should not change for the user. Install over the existing one with `adb install -r`, never remove it: that deletes its data.

- [x] Gradle build of the same code: installs over 0.11.4 and still has the choices, folders, origins, Skipped and shared samples
- [x] Gradle build: connects without DIFFERENT MPC, syncs a sample and plays one from the MPC
- [x] Core and connection in Kotlin, with Bouncy Castle 1.87: connects without DIFFERENT MPC, syncs new samples, and they play on the MPC
- [x] The same build: **MOVE** and **UNDO** on the MPC, and playing a sample and an export from it
- [x] The same build: unplugging the cable during a sync and plugging it back in. The sync stopped in the middle of a sample; the next one finished it.
- [x] Reading the phone, the player, the network and the file picker in Kotlin: installs over the last one and still shows the same samples
- [x] The same build: playing a sample and a long export from the MPC, moving the slider, and a sample from the phone
- [x] The same build: **SAVE** an export, also twice, and reading it through SampleSync in Android's file picker: the same content, nothing outside the card, no writing
- [x] The same build: **SHARE** an export to another app
- [x] The same build: sharing an audio file or zip to the app
- [x] The same build: plugging in the MPC while the app is open, and the message without it
- [x] All logic in `AppModel`: installs over the last one, and nine screens without the MPC are the same to the pixel
- [x] The same build: the screens with the MPC connected, playing, marking samples, all files on the card, and **SAVE** (the same content)
- [x] The same build: choosing a category in New, syncing, and pulling the cable during a **SAVE**
- [x] The same build: moving one sample, and **UNDO**: the card is as it was
- [x] The same build: sharing an export, and turning the phone during a **SAVE**
- [x] The screens in Compose, without the MPC, compared with the ones before: New, Skipped, On MPC, Exports, the player, Settings and its dialogs
- [x] The same build: Exports and all files with the MPC connected, playing an export, and **SAVE**
- [x] The same build: large text, and turning the phone. On its side there was no room for the list, as in older versions; it now stands next to the rest.
- [x] The same build: the list with the phone on its side
- [x] The same build: TalkBack, also for marked and open samples, press and hold, and during a sync (it tells the result, not every file name)
- [x] The same build: scrolling a long list, dragging the slider, and Back
- [x] The same build: a wrong name for the folder on the MPC
- [x] The same build: adding and removing a folder on the phone
- [ ] The same build: adding a folder during a sync, and a folder that can't be used
- [x] The same build: moving one sample, and **UNDO**: the card is as it was
- [x] The same build: syncing, **SHARE** and **REMOVE FROM PHONE**
- [ ] The same build: **STOP** during a sync
- [x] The same build: press and hold, moving several samples at once, and **UNDO**
- [x] **REMOVE FROM PHONE** with shared samples: the second check after the yes, and leaving the app while the question is open
- [ ] **SAVE** of a new mix with the same name and length as one that was saved: both are on the phone, and the new one plays
- [ ] DIFFERENT MPC: a tap, **Use it**, and it connects (needs another MPC, or one with its software reinstalled)
- [ ] Switching to another app during a long sync, for a minute: does it go on, or continue afterwards?
- [ ] A first start, without any data: the questions Android asks, and the empty screens
