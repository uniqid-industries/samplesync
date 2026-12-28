<img src="docs/icon.svg" width="96" alt="">

# SampleSync

Download samples on your phone and sync them to your Akai MPC Sample without breaking your flow. No computer needed.

SampleSync is an Android app that works over the USB cable. It sorts your samples by category instead of by pack, and gets your exports back to the phone or straight into another app.

**[Try the demo in your browser](https://uniqid-industries.github.io/samplesync/)**, with made-up samples.

<img src="docs/new.png" width="300" alt="The New tab: five new samples from three packs, each with a suggested category, and the SYNC button">
<img src="docs/on-mpc.png" width="300" alt="The On MPC tab: pads for each category, the kicks on the card with the pack each one came from, and the player">

## What you need

- An Akai MPC Sample with firmware 1.4 or later and a microSD card in it.
- A phone with Android 15 or later, and a USB-C cable that also carries data.
- The app itself: open the `.apk` from the [latest release](https://github.com/uniqid-industries/samplesync/releases/latest) on your phone. Android asks you to allow installing apps from your browser or file manager. You can also [build it yourself](#build).

Turn on Developer Mode on the MPC:

1. Hold **SHIFT** and press **PAD 8** (MIDI CONFIG).
2. Scroll down to **Dev Enhancements (Beta)** and select it. Read the warning, then press **B3** (OK).
3. Turn on **Developer Mode**.

Good to know before you do:

- Developer Mode gives full access to the MPC over the USB cable. Turn it off when you don't need it.
- It is a beta feature that Akai [gives no support for](https://support.akaipro.com/en/support/solutions/articles/69000885361-mpc-sample-1-4-dev-enhancements-beta-frequently-asked-questions), and an update of the MPC may break this app.
- SampleSync was only tested with one phone, a Pixel 9a, and one MPC Sample, which had other add-on software on it. It connects without a password. Akai says the MPC shows one to connect with; if yours insists on it, SampleSync can't connect yet.
- Make a copy of your SD card first. The app comes without any warranty.

## How it works

1. Download samples with the Splice app, or share audio files or a zipped sample pack from any app to SampleSync.
2. Connect the MPC to the phone, with Developer Mode on, and open SampleSync.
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
- **REMOVE FROM PHONE** moves synced samples to the phone's trash. SampleSync's own copies of shared samples are deleted for good. It first checks that each one is on the MPC, and asks you to confirm.
- Is a sample in the wrong folder? Open **On MPC**, tap it, then **MOVE** and the right category. **UNDO** puts it back. A dot marks folders with samples that seem to belong elsewhere. Save your project on the MPC first.
- **Exports** plays what you exported on the MPC. **SHARE** sends it to another app without copying it first, and **SAVE** keeps a copy in `Music/MPC Exports`. SampleSync is also a source in Android's file picker.
- On the MPC it only adds and moves files in the folders above. It never overwrites or deletes a sample.
- **On MPC** shows where each sample came from. The app keeps this in one small hidden file in its folder on the card.

More detail: [SPEC.md](SPEC.md). What may come next: [ROADMAP.md](ROADMAP.md). What still has to be tried: [TESTING.md](TESTING.md).

A personal project, version 0.11.5. Not affiliated with or endorsed by Akai Professional, inMusic or Splice. The code is under the [MIT License](LICENSE); the libraries in the app are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Build

The app is written in Kotlin, with Jetpack Compose for the screens. Builds run in a Docker image, without a network, on ARM and on Intel. To make that image, once: download these to `toolchain/dl/`. Their hashes are checked against `toolchain/SHA256SUMS`.

- `platform-37.1_r01.zip` and `build-tools_r36_linux.zip` from `https://dl.google.com/android/repository/`
- `gradle-9.9.4-bin.zip` from `https://services.gradle.org/distributions/`

```sh
docker build --target base -t samplesync-base -f toolchain/Dockerfile .
docker build -t samplesync-gradle -f toolchain/Dockerfile .   # downloads the plugins and libraries, checked against gradle/verification-metadata.xml
./verify.sh       # builds both APKs, runs the tests and lint; must end with VERIFIED
sh sign.sh new-key   # only the first time: makes a signing key in keys/
sh sign.sh        # makes out/samplesync.apk
```

Keep the key in `keys/`: without it you can't update the app on your phone, only remove and reinstall it. The same goes for switching between your own build and the one from the releases. To install, with USB debugging on:

```sh
adb install -r out/samplesync.apk
```

After changing the version of a library or plugin: `toolchain/update-deps.sh`, then `toolchain/check-deps.sh`, review what changed in `gradle/` and the lockfiles, and make the image again.
