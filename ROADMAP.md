# Future work

Ideas and open points after version 0.10. How the app works now is in [SPEC.md](SPEC.md). Move an item there once it is built.

## Still to test on a real phone and MPC

- [ ] The origin of samples: the labels, and the list on the card after a sync and before **REMOVE FROM PHONE**
- [ ] A sync since 0.9, and the list in New with samples in it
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
