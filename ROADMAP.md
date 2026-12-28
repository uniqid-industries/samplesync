# Future work

Open points and ideas after version 0.11.5. How the app works now is in [SPEC.md](SPEC.md). Move an item there once it is built. What still has to be tried on a real phone and MPC is in [TESTING.md](TESTING.md).

The versions below are a proposal, not a decision. Each has one goal. An idea fits this app if it helps to get sounds onto the MPC, or to get music off it safely, and the MPC or another app doesn't already do that well.

## 0.12: what you add, plays

Since 0.11.4 only files that are shared one by one are checked by their content. Files in a folder or a zip still go by their name, and an Ogg file may hold Opus, as voice messages do. Those can end up on the MPC and not play.

- [ ] **Check what the MPC plays.** [Akai's list](https://www.akaipro.com/guides/mpc-sample/technical_specifications.htm): WAV, AIFF, MP3, FLAC, OGG, SND, S1S and S3S, in 16 or 24 bits at 44.1, 48 or 96 kHz. M4A and AAC are not on it. Try the common ones with small test files, and also 32-bit float and other sample rates, which the list leaves out.
- [ ] **One check for every source**, also folders and zips, by content: format, sample rate and bit depth.
- [ ] **Convert the rest to WAV** with Android's own decoders: M4A, AAC, Opus, the sound of a video. What plays already is still copied unchanged. The app has to remember the content of the original too, or it would not recognise the same file when it is shared again.
- [ ] **Loop playback** for loops, to hear how they repeat.

This also covers recording: any recorder app can share its recording to SampleSync.

Small repairs to go with it:

- [ ] Wait longer for the MPC's network address before saying RESTART YOUR MPC.
- [ ] Say on the display that another app is still reading a shared file, so it is clear when the cable can go.
- [ ] Take the IPv6 route (`LinkLocal`) out. It finds the MPC but can't connect to it: Android only sets up routing for a cable network once that has an IPv4 address, and an app can't change this. Telling a cable without an address from no cable at all has to stay.

## Found in the review of 0.11.5

Still open, the most important first.

- [ ] **Sync in the background.** Android 14 and later freezes an app ten seconds after it is cached, and nothing here prevents that. Test it on a phone first (see TESTING); if it happens, a foreground service is the answer.
- [ ] **Tests:** reading, adding, saving and deleting in `Library` with Android's storage are not covered. Neither are the last look before a rename in `MpcWriter.send()`, "the list just changed" in `remember()`, and the limit of 500 files per question.

## 0.13: nothing gets lost

A card can fail, and after **REMOVE FROM PHONE** it may hold the only copy of a sample. Projects have no other copy at all, unless you make one on a computer.

- [ ] **Find out** how large projects are, and whether a copied project opens again on the MPC. A backup that was never put back proves nothing.
- [ ] **Back up a project** as one zip, to a place picked in Android's own save screen, so it can also go to a cloud drive when the phone is nearly full.
- [ ] **Back up the samples** in the app's folder the same way, with the list of origins.
- [ ] Show which projects changed since their last backup.

It only reads from the card. Putting a backup back is done on a computer: the app doesn't write outside its own folder.

## When there are hundreds of samples

With under a hundred samples in seventeen folders, looking is quicker than searching.

- **Search in On MPC**, by name, source and pack.
- **Filter on tempo and key**, which many names hold (`90`, `Dm`), to show every loop that fits the project you are working on.

## To find out

- [ ] Whether SD Card Access also works with an Android phone. No source says so. It could be a way in without Developer Mode, though the MPC can't be used meanwhile.
- [ ] Why the USB network goes silent on a Pixel 9a. The app reconnects by itself.
- [ ] Why the MPC sometimes starts without an IPv4 address.
- [ ] How the Splice app reacts when its files are removed.

## Needs a decision first

These change a choice in the spec.

- **Open the app when the MPC is plugged in.** Android can offer this for a USB device, without anything running in the background. Whether it does so for the MPC has not been tried. Now you open the app yourself.
- **Set samples aside:** a folder of the app on the card for samples you no longer want, so you can delete them on the MPC in one go. The app itself still never deletes there.

## Probably not

- **Recording in the app:** see 0.12. It would need the microphone permission for something other apps do.
- **Duplicates on the card:** the app already doesn't send the same content twice.
- **Notes on exports:** any notes app does this.
- **Learning from choices and audio analysis:** the fixed rules matched Splice's tags in 98% of the clear cases. Only worth another look if packs from others turn out much worse.
