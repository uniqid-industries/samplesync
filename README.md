# SampleSync

An Android app that puts the samples on your phone on the SD card of an Akai MPC Sample, over the USB cable, sorted by category instead of by pack.

1. Download samples with the Splice app, or share audio files or a zipped sample pack from any app to SampleSync.
2. Connect the MPC (Developer Mode on) and open SampleSync.
3. Check the suggested categories. Tap a sample to hear it and pick another one on the pads.
4. Tap **SYNC**, for everything or for one pack.

```
MPC-Sample/Samples/User/SampleSync/
  One Shots/  Kicks, Snares, Claps, Hats, Cymbals, Percussion, Bass, Melodic, Vocals, FX
  Loops/      Drums, Hats, Percussion, Bass, Melodic, Vocals, FX
```

- In **Settings** you can add other folders on the phone, and change the folder on the MPC.
- The category comes from the file name, or else from the folder a sample is in. When that doesn't settle it, the sample waits on top of the list until you choose.
- The app remembers what it sent. Samples you delete on the MPC move to **Skipped** and don't come back, unless you tap **UNSKIP**.
- **REMOVE FROM PHONE** moves synced samples to the phone's trash. It first checks that each one is on the MPC, and asks you to confirm.
- Is a sample in the wrong folder? Open **On MPC**, tap it, then **MOVE** and the right category. **UNDO** puts it back. A dot marks folders with samples that seem to belong elsewhere. Save your project on the MPC first.
- On the MPC it only adds and moves files in the folders above. It never overwrites or deletes a sample.
- **On MPC** shows where each sample came from. The app keeps this in one small hidden file in its folder on the card.

How it works in detail: [SPEC.md](SPEC.md). What may come next: [ROADMAP.md](ROADMAP.md).

A personal project, version 0.10. Not affiliated with or endorsed by Akai Professional, inMusic or Splice.

## Build

The build runs in a Docker image, offline. To make that image, once: download `build-tools_r36_linux.zip` and `platform-36_r02.zip` from `https://dl.google.com/android/repository/` to `toolchain/dl/`. Their hashes are checked against `toolchain/SHA256SUMS`.

```sh
docker build --platform linux/amd64 -t samplesync-build toolchain/   # once
sh test/run-test.sh   # must print RULES PASS, LEDGER PASS, PROBLEMS PASS, RESUME PASS, INBOX PASS and ALL PASS
sh build.sh           # makes out/samplesync.apk
```
