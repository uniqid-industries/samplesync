# SampleSync: specification

Describes version 0.5.

## Goal

Connect the sampler to your phone and open the app. It shows which Splice samples are not on the sampler yet, each with a suggested category. Correct what is wrong, tap **SYNC**, and the samples are on the SD card, sorted by category.

## Choices

| Topic | Choice |
|---|---|
| Folders | One Shots or Loops first, then the category |
| Review | A list of suggestions, then one Sync button |
| Changing a category | Tap a sample: it plays, and you pick a category on a grid of pads. The app then jumps to the next undecided sample. |
| File names | Kept as Splice made them |
| Undecided samples | Not synced; they stay in the list |
| Unwanted samples | A Skip pad; they can be brought back from the Skipped tab |
| Already synced | The app remembers this. What you delete or move on the MPC doesn't come back, unless you ask for it. |
| Learning | None, the rules are fixed |
| Starting | You open the app yourself. Going through the list also works without the sampler. |
| Language | English |

## Folders on the card

```
MPC-Sample/Samples/User/Splice/
  One Shots/  Kicks, Snares, Claps, Hats, Cymbals, Percussion, Bass, Melodic, Vocals, FX
  Loops/      Drums, Hats, Percussion, Bass, Melodic, Vocals, FX
```

A folder is only made when a sample goes into it. The MPC shows new folders without a restart.

## Finding the category

The app looks only at the file name (`Category.java`). The Splice app keeps its tags private, and the WAV files don't contain them.

1. **Loop or one-shot:** `loop` or `one_shot` in the name decides. Otherwise a separate number from 60 to 180 (the tempo) makes it a loop. Without a tempo it is a one-shot.
2. **Category:** a word list, for example `kick` → Kicks, `shaker` → Percussion, `erhu` → Melodic.
3. **More than one category in a name:** Vocals and FX win. A drum loop with `kick` or `snare` in its name stays Drums. If the name has `loop` or `one_shot`, the words before it count first (`percussion_loop_wonky_snare` → Percussion). Percussion in front wins, bass beats synth, and `808_kick` is a kick. Anything else is undecided.
4. **Kick, snare, clap and cymbal loops** go to Loops/Drums.

Compared with Splice's own tags for a library of 4,647 samples, which was also used to tune the rules:

| | Result |
|---|---|
| Category, where name and tags both give one clear category | 3,188 of 3,260 equal (98%) |
| Loop or one-shot | 4,594 of 4,647 equal (99%) |
| Undecided | 114 of 4,647 (2.5%) |

## Screen

- **Display:** the connection with the MPC and the number of new samples. A 4x4 pad grid is the status light. Tap to try again.
- **Tabs:** New, Synced and Skipped.
- **List:** undecided samples first, then by folder. Each row shows the name, category and pack.
- **Panel after tapping a sample:** a player, a One Shot/Loop switch, the category pads and Skip. On the other tabs it has **SEND AGAIN** or **BRING BACK**.
- **Main button:** **SYNC**, **STOP** during a sync, and **REMOVE FROM PHONE** on the Synced tab. It is off while the MPC is not connected.
- **After a sync:** how many samples were copied, failed or still need a category. Failed samples stay in the list.
- **Colours:** those of the MPC Sample: an off-white body, grey buttons, light pads on dark blue, a black display with yellow, and the orange, cyan, green and red of its lit buttons. The button grey and the red are a little darker than on the device, so that white text is readable.
- **Errors:** every failure gets a title and advice (`Problem.java`), never the text or name of an exception.

## Writing to the MPC

- The app only writes in the category folders below `Samples/User/Splice/`. One place in the code enforces this (`MpcWriter.allowed()`).
- It never overwrites a file and never deletes a sample.
- A file is first copied under a temporary name. It gets its real name once the size is right. The app only deletes its own temporary files.
- If the same file is there already, the sample counts as synced. If the content differs, ` (2)` is added to the name.
- It checks for enough free space before every copy.
- With more than one card that has an `MPC-Sample` folder, it asks which one to use.
- Nothing is installed or configured on the MPC. Developer Mode must be on.
- Samples are copied unchanged.

## Recognising samples

- A sample is identified by the SHA-256 of its content, so a renamed or newly downloaded file isn't sent twice.
- What was chosen and sent is stored on the phone (`Ledger.java`).
- On connecting, the app also looks for new samples in the category folders on the card, by name, size and SHA-256. Samples it finds count as synced, with the category of their folder. This also works after a fresh install.
- Samples elsewhere on the card don't count as synced.

## Removing samples from the phone

- **REMOVE FROM PHONE** first looks up every synced sample on the card, by name, size and SHA-256.
- Only samples that are really there go to the phone's trash, after Android has asked for confirmation. They can be restored for 30 days.
- Samples that were deleted or changed on the MPC stay on the phone.

## Connection

- **Source:** `Download/Splice/Samples/<pack>/`, read through Android's media index with read-only audio access.
- **USB network:** SFTP to `root@192.168.155.1`, without a password. The MPC's SSH key is remembered and checked.
- **Without an IPv4 address:** the MPC sometimes starts without one. The app then tries its link-local IPv6 address, only on a direct cable with one device on it (`LinkLocal.java`).
- **Interruptions:** the USB network sometimes goes silent and recovers by itself within about a minute. The app reconnects and continues where it was (`Resume.java`).

## Known limits

- When the MPC started without an IPv4 address, the IPv6 route did not help in the one case seen on a phone, and the MPC had to be restarted. The cause is unknown.
- The cause of the silent USB network, on the phone or the MPC, is unknown. It was seen on a Pixel 9a.
- How the Splice app reacts to removed files has not been checked.

## Out of scope for now

Moving or deleting samples on the MPC, learning rules, audio analysis, a notification on connecting, and sources other than Splice.

## Done when

- The automated tests pass: category rules, name clashes, interrupted copies, a full card, and never writing outside the category folders.
- A sync works on a real MPC and the samples play there.
- A second sync sends nothing again, also not after a sample was deleted on the MPC.
