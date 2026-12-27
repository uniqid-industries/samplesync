# Still to test

What the automated tests can't cover: these need a real phone and a real MPC Sample. Tick an item once it worked, with the version, and add what new versions bring.

## Samples (up to version 0.10)

- [x] On MPC shows a label with the source of each sample, and the player shows the pack and `on phone` (0.11: folders and a shared zip)
- [x] The MPC doesn't show `.samplesync-origins` (0.11.1)
- [x] After a sync, `.samplesync-origins` is on the card and complete (0.11.1: **REMOVE FROM PHONE** had nothing to add)
- [ ] **REMOVE FROM PHONE** with origins that are not on the card yet: it writes them first, and says to wait before switching off the MPC
- [x] The labels are still there after the samples are gone from the phone (0.11.2)
- [x] A sync since version 0.9, and the list in New with samples in it (0.11.1)
- [ ] Skipped: **SKIP**, **UNSKIP**, and samples that are no longer on the MPC
- [ ] The last known list in On MPC, without a connection
- [x] Moving several samples at once, and **UNDO** (0.11.1)
- [ ] Keeping a sample in its folder through **MOVE**
- [ ] A saved project that uses a sample which is then moved
- [ ] Sharing from other apps, such as a browser and a file manager
- [ ] AIFF, FLAC, MP3 and OGG on the MPC
- [ ] How well the categories are guessed for packs that are not from Splice

## Exports and files (version 0.11)

- [ ] Exports lists everything in the Export folder, newest first, with the right dates
- [x] The way real exports are put in folders fits the groups in the list (0.11, but see below)
- [x] An export plays, also after moving the slider, and stops at the end (0.11)
- [ ] A sample in On MPC plays without a noticeable wait, now that it is no longer copied first
- [x] **SHARE** one export to another app (0.11)
- [ ] **SHARE** several exports at once
- [x] **SAVE** one export (0.11)
- [ ] **SAVE** a folder of stems; they are in `Music/MPC Exports` and play there
- [ ] **STOP** during **SAVE**, and unplugging the cable during it: no half file is left
- [ ] Saving the same export twice gives one file
- [ ] Listening to an export during a sync
- [x] All files on the card: opening folders and going back (0.11)
- [ ] All files on the card: sharing a project file
- [x] SampleSync as a source in Android's file picker (0.11.1)
- [ ] The message in the file picker when the MPC is not connected

## Found while testing

- [x] Sharing to Gmail failed in 0.11, while Drive worked: Gmail asks for the file from its main thread, where Android forbids network use. Fixed in 0.11.1.
- [x] The name of a zip took much room from the name of the sample in On MPC. Narrower in 0.11.1.
- [x] In Exports the stems of a song stood above its mixes. Fixed in 0.11.1.
- [ ] Opening a folder in All files on the card takes a few seconds, because every folder makes a new connection.
- [x] **REMOVE FROM PHONE** with files from folders and shared samples together: Android only asks about the files (29 of 76), while the app's own copies of the shared samples would go with them, for good. Since 0.11.2 the app names both first.
- [x] On MPC shows source and pack below each name (0.11.2).
