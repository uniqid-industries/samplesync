# SampleSync

An Android app that puts the samples you downloaded with Splice on the SD card of an Akai MPC Sample, over the USB cable, sorted by category instead of by pack.

1. Download samples with the Splice app.
2. Connect the MPC (Developer Mode on) and open SampleSync.
3. Check the suggested categories. Tap a sample to hear it and pick another one on the pads.
4. Tap **SYNC**.

```
MPC-Sample/Samples/User/Splice/
  One Shots/  Kicks, Snares, Claps, Hats, Cymbals, Percussion, Bass, Melodic, Vocals, FX
  Loops/      Drums, Hats, Percussion, Bass, Melodic, Vocals, FX
```

- The category comes from the file name. When that doesn't settle it, the sample waits on top of the list until you choose.
- The app remembers what it sent. Samples you delete on the MPC don't come back, unless you tap **SEND AGAIN**.
- **REMOVE FROM PHONE**, on the Synced tab, moves synced samples to the phone's trash. It first checks that each one is on the MPC, and Android asks you to confirm.
- On the MPC it only adds files to the folders above. It never overwrites or deletes a sample.

How it works in detail: [SPEC.md](SPEC.md).

A personal project, version 0.5. Not affiliated with or endorsed by Akai Professional, inMusic or Splice.

## Build

The build runs in a Docker image, offline. To make that image, once: download `build-tools_r36_linux.zip` and `platform-36_r02.zip` from `https://dl.google.com/android/repository/` to `toolchain/dl/`. Their hashes are checked against `toolchain/SHA256SUMS`.

```sh
docker build --platform linux/amd64 -t samplesync-build toolchain/   # once
sh test/run-test.sh   # must print RULES PASS, LEDGER PASS, PROBLEMS PASS, RESUME PASS and ALL PASS
sh build.sh           # makes out/samplesync.apk
```
