# CLAUDE.md

**SampleSync**: Android app that copies samples from the phone to an Akai MPC Sample, by category, and plays, saves and shares the exports on it. They come from folders (Splice's by default) or are shared to the app. Behaviour and design choices are in `SPEC.md`; keep it up to date. What still needs a real phone and MPC is in `TESTING.md`: tick what worked, add what a new version brings.

## Parts
- `Category` guesses from the file name, then the folders. `Ledger` remembers choices and what was sent, by SHA-256. Both know nothing of Android.
- `MpcClient` connects and reads (SFTP, `root@192.168.155.1`, no password). **`MpcWriter` is the only class that writes or moves files**; `MpcKex` adds ssh-ed25519 to JSch 0.1.55, which makes it by its name.
- `Origin` is where a sample came from, one line in a list on the card; `Origins` matches those lines with files.
- `Mpc` finds the USB network. `LinkLocal` is the second way, over IPv6, for when the MPC starts without an IPv4 address.
- `Resume` reconnects and continues when the USB network goes silent for a while, which happens on the Pixel 9a. Work on the MPC goes through it. `Spare` keeps one connection ready for short reads.
- `Problem` turns every failure into a title and advice for the user. Never show an exception's own text or name; log it.
- `Library` reads the samples: `Source` is a folder, read through MediaStore; `Inbox` holds the app's own copies of shared files and unpacks zips. Shared files are untrusted input.
- `MpcProvider` is the card in Android's file picker and behind Share, read-only and limited by `MpcClient.isCardPath()`.
- `AppModel` is the app without its screen: all state and actions. After each change it makes a new `UiState`, plain data that describes everything on the screen; what has to happen once is an `Effect`. Blocking work goes through its `run()`, on a thread of its own, and catches its own exceptions there: a `catch` around coroutine code would swallow cancellation.
- `Screen` and `Dialogs` draw `UiState` with Compose and pass on what the user does; they decide nothing. `Look` has the colours, typefaces and the button (`Key`), `PadGrid` the status light. `MainActivity` puts them on and is the way to and from other apps. `Player` is the `Playback` of the app.

What it stores, on the phone and on the card, has to stay readable for older versions.

## Rules
- Never overwrite or delete a sample on the MPC. Every write goes through `MpcWriter.allowed()`: only files in the category folders below the chosen folder in `Samples/User`. The one exception is `MpcWriter.remember()`, which only adds lines to `.samplesync-origins` in that folder.
- Only remove a sample from the phone after finding its exact content (SHA-256) on the card in the same action, and only after the user confirms: through Android's own question, or the app's for its own copies of shared samples. The one exception is **DELETE** in Skipped, also after a question: it deletes the app's copies of samples the user skipped, which need not be on the card.
- Never write to the MPC's system folders (`/usr`, `/etc`, `/var/lib`) or change other software on it: it must not be bricked. Avoid searches over the whole card; they are very slow.
- MPC without an IPv4 address: reach it from the Mac over IPv6 (`ping6 ff02::1%<iface>`, then ssh with `HostKeyAlias=192.168.155.1`).
- Supply chain: only Ubuntu's signed apt archive, Google's SDK zips and Maven repository, Maven Central and gradle.org. Everything but Ubuntu's own packages (signed, but without a fixed version; Java is one of them) is pinned: `toolchain/SHA256SUMS`, a SHA-256 for every file in `gradle/verification-metadata.xml`, and lockfiles. `gradle/signers.txt` says who signed each file; a changed signer needs an explanation. Never weaken verification to get a build going. Ask before adding a source, a dependency or a version.
- Only `sign.sh` touches `keys/`; Gradle and its plugins never see it.
- `targetSdk` stays 36: 37 makes Android enforce its local network permission, which the connection falls under.
- Package and app id: `com.uniqidindustries.samplesync`. Changing the id makes it a different app for Android.
- Colours are those of the MPC Sample itself; see `Look`. Keep text contrast at 4.5:1 or more.
- UI texts in English. No trademarked logos or fonts.
- `keys/` (not in git) signs the app: without it the app can't be updated.

## Build and test
`./verify.sh` builds, tests and lints, offline in the image `samplesync-gradle`, on a copy of the files git knows about. It must end with `VERIFIED`. Then `sh sign.sh` makes `out/samplesync.apk`. See the README for how to make the image. `toolchain/run.sh 'command'` runs anything else in it, such as `sh toolchain/tests.sh` for just the tests, or with `--tests '*WriterTest'` for one. `AppModelTest` runs the whole app against the simulated MPC. `UnchangedTest` fails when the category rules or file names come out differently than in 0.11.4: only change its values when that is the intention. After changing a version: `toolchain/update-deps.sh`, `toolchain/check-deps.sh`, review the differences, make the image again.
