# Future work

Ideas and open points after version 0.9. How the app works now is in [SPEC.md](SPEC.md). Move an item there once it is built.

## Next: where a sample came from

With several sources it is hard to find the origin of a sample on the MPC. The app only knows the source and pack while the sample is on the phone.

- [ ] Keep one hidden file in the app's folder on the card, with one line per sample: SHA-256, source, pack, original name and date. Keep a copy on the phone.
- [ ] Only add lines. Skip an incomplete last line, left by a lost connection, and add that sample again later.
- [ ] Look samples up by content, so that moving or renaming doesn't matter. Lines of samples that are gone can stay.
- [ ] Limit this in `MpcWriter` to exactly this one file. The rule for samples stays: never overwrite, never delete.
- [ ] Show the source as a small label in On MPC, instead of `on phone`. Show source, pack and `on phone` in the player.
- [ ] Fill in samples that are already on the MPC, as long as they are on the phone too. This has to happen before **REMOVE FROM PHONE**. The rest gets no label.

Why it is done this way:

- **One file, not one per sync:** the card that was tested has blocks of 128 KB, so every small file takes that much.
- **Not in the WAV itself:** that changes the content, and the app would no longer recognise the sample.
- **Tried on a real MPC:** its browser doesn't show a file whose name starts with a dot, and adding to an existing file over SFTP works.
- **Limit:** for shared files the app knows the name of the zip, not the website it came from.

## Still to test on a real phone and MPC

- [ ] A sync with 0.9, and the list in New with samples in it
- [ ] Skipped: **SKIP**, **UNSKIP**, and samples that are no longer on the MPC
- [ ] The last known list in On MPC, without a connection
- [ ] **UNDO**, moving several samples at once, and keeping a sample in its folder through **MOVE**
- [ ] A saved project that uses a sample which is then moved
- [ ] Sharing from other apps, such as a browser and a file manager
- [ ] AIFF, FLAC, MP3 and OGG on the MPC
- [ ] How well the categories are guessed for packs that are not from Splice

## To find out

- [ ] Why the USB network goes silent on a Pixel 9a. The app reconnects by itself.
- [ ] Why the MPC sometimes starts without an IPv4 address, and why the IPv6 route didn't help then.
- [ ] How the Splice app reacts when its files are removed.

## Before the repository is public

- [ ] Check all files and the whole history for personal details.
- [ ] Decide whether to offer a signed APK as a release.

## Ideas, not decided

- Learn from the user's choices when guessing a category
- A notification when the MPC is connected and there are new samples
- Audio analysis for samples whose name says nothing
