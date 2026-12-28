# SampleSync: specification

Describes version 0.11.5.

## Goal

Connect the sampler to your phone and open the app. It shows which samples on the phone are not on the sampler yet, each with a suggested category. Correct what is wrong, tap **SYNC**, and the samples are on the SD card, sorted by category.

The other way round, it plays the music you exported on the sampler, and gets it to your phone or to another app.

## Choices

| Topic | Choice |
|---|---|
| Sources | Folders on the phone, with Splice's as the default, and files or zips shared from other apps |
| Folders | One Shots or Loops first, then the category |
| Review | A list of suggestions, then one Sync button |
| Changing a category | Tap a sample: it plays, and you pick a category on a grid of pads. The app then jumps to the next undecided sample. |
| Packs | The list is grouped by pack; a whole pack can be synced or skipped at once |
| File names | Kept as they are |
| Undecided samples | Not synced; they stay in the list |
| Unwanted samples | A Skip pad; **UNSKIP** brings them back |
| Already synced | The app remembers this. What you delete or move on the MPC doesn't come back, unless you ask for it. |
| Learning | None, the rules are fixed |
| Starting | You open the app yourself. Going through the list also works without the sampler. |
| Language | English |

## Folders on the card

```
MPC-Sample/Samples/User/SampleSync/
  One Shots/  Kicks, Snares, Claps, Hats, Cymbals, Percussion, Bass, Melodic, Vocals, FX
  Loops/      Drums, Hats, Percussion, Bass, Melodic, Vocals, FX
```

All sources share these folders. `SampleSync` can be changed in Settings to another folder below `Samples/User`; samples that are on the card already stay where they are.

A folder is only made when a sample goes into it. The MPC shows new folders without a restart.

## Finding the category

The app looks at the file name, then at the folders the file is in (`Category.kt`). The Splice app keeps its tags private, and the WAV files don't contain them.

1. **Loop or one-shot:** `loop` or `one_shot` in the name decides. Otherwise a separate number from 60 to 180 (the tempo) makes it a loop. Without a tempo it is a one-shot.
2. **Category:** a word list, for example `kick` → Kicks, `shaker` → Percussion, `erhu` → Melodic.
3. **More than one category in a name:** Vocals and FX win. A drum loop with `kick` or `snare` in its name stays Drums. If the name has `loop` or `one_shot`, the words before it count first (`percussion_loop_wonky_snare` → Percussion). Percussion in front wins, bass beats synth, and `808` only means bass if no other word names a category (`TR-808 Snare` is a snare). Anything else is undecided.
4. **Folders:** used when the file name doesn't settle the category, or whether it is a loop; the innermost folder counts first. Only plain names count, such as `Kicks`, `03 - Snares` or `Drum Loops`: every word has to be a category word, a number or a general word. The name of a pack is no hint.
5. **Kick, snare, clap and cymbal loops** go to Loops/Drums.

The file name rules compared with Splice's own tags for a library of 4,647 samples, which was also used to tune the rules:

| | Result |
|---|---|
| Category, where name and tags both give one clear category | 3,188 of 3,260 equal (98%) |
| Loop or one-shot | 4,594 of 4,647 equal (99%) |
| Undecided | 114 of 4,647 (2.5%) |

How well the rules work for packs from other makers has not been measured.

## Screen

- **Display:** the connection with the MPC and the number of new samples. A 4x4 pad grid is the status light. Tap to try again.
- **Tabs:** New (samples that still have to go to the MPC), On MPC (samples that are there) and Exports (your own music, to take from the MPC).
- **Empty list:** an explanation of where samples can come from.
- **List in New:** one line per sample. Samples without a category come first, with their pack; then one group per pack, with the category of each sample. Tap the name of a pack to close or open it. Packs with more than one sample have **SYNC** and **SKIP**, with the number of samples; **SKIP** includes those without a category.
- **Below that list:** how many samples on the phone are also on the MPC, with **REMOVE FROM PHONE**, and the way to Skipped.
- **Skipped:** samples that were skipped, and synced samples that are no longer on the MPC, marked as such. The app never sends these by itself. **UNSKIP** puts a sample or a whole pack back in New, with the category it had. **DELETE** removes the app's copies of skipped samples that were shared.
- **Panel after tapping a sample in New:** a player, a One Shot/Loop switch, the category pads and Skip. Elsewhere only the player.
- **Main button:** **SYNC**, **STOP** during a sync, and **UNSKIP** in Skipped. **SYNC** is off while the MPC is not connected. The other tabs have their own buttons instead.
- **After a sync:** how many samples were copied, failed or still need a category. Failed samples stay in the list.
- **Settings:** the folders on the phone, the folder on the MPC, and the licenses.
- **Screen reader:** says whether a sample is open or marked, and how a sync ended, not each file in between.
- **Phone on its side:** the list stands next to the rest, instead of below it.
- **Colours:** those of the MPC Sample: an off-white body, grey buttons, light pads on dark blue, a black display with yellow, and the orange, cyan, green and red of its lit buttons. The button grey and the red are a little darker than on the device, so that white text is readable.
- **Errors:** every failure gets a title and advice (`Problem.kt`), never the text or name of an exception.

## Writing to the MPC

- The app only writes in the category folders below its folder in `Samples/User`, whose name can't point outside it. One place in the code enforces this (`MpcWriter.allowed()`).
- It never overwrites a file and never deletes a sample.
- The one other file it writes is the hidden list of origins, see below. It only adds lines to it.
- A file is first copied under a temporary name. It gets its real name once the size and the content (SHA-256) of what was sent are right; a sample that changed on the phone since it was read is not copied. The app only deletes its own temporary files.
- If the same file is there already, the sample counts as synced. If the content differs, ` (2)` is added to the name.
- It checks for enough free space before every copy.
- With more than one card that has an `MPC-Sample` folder, it asks which one to use.
- Nothing is installed or configured on the MPC. Developer Mode must be on.
- Samples are copied unchanged.

## Moving samples on the MPC

- The On MPC tab lists the samples in the category folders on the card. Below each name stands its source and pack, if they are known; the player shows them too, and `on phone` if it is there too.
- Without a connection it shows the last known list with its date, to look through. Only samples that are also on the phone can be played then, and nothing can be moved.
- Tapping one plays it straight from the MPC. The app keeps one connection ready while it is on the screen, because making one takes about a second (`Spare.kt`).
- The pads are the folders: One Shot or Loop, then a category with its number of samples. The list shows that folder only, one line per sample; long names are cut in the middle.
- **MOVE** turns the pads into destinations. A tap on one moves the sample there. **SELECT**, or press and hold, marks several samples, and **ALL** the whole folder.
- A sample whose name clearly points to another category gets that category behind its name and stands first; its folder gets a dot, and after **MOVE** the suggested pad is green. One shot or loop alone counts only if the name says `loop` or `one shot`.
- There is no such mark for a sample that the user moved here, synced with a category of their own choice, or kept: **MOVE**, then the folder it is in. The app remembers this per folder, name and size.
- A move is a rename within the app's folder; nothing is copied or deleted. If the name is taken, ` (2)` is added.
- **UNDO** reverses the last move, until the next one, the next start of the app or a lost connection.
- If the connection drops during a move, the app continues afterwards without moving anything twice.
- If the sample was synced, its new category is remembered.
- Saved projects should not notice a move: they refer to samples by name in their own `_[ProjectData]` folder, and the manual says that saving copies the files. In a test with version 0.11.3 a saved project still played a sample that was moved afterwards. The manual does not say whether an unsaved project still needs the original.

## Exports and other files

- **Exports** lists the audio in `Samples/User/Export` and the folders in it, newest first. Files in a folder, such as stems, are one group that starts closed. The groups of a song stand together where its newest file would, with the song's own files before those in deeper folders.
- Tapping a file plays it straight from the MPC, also during a sync. The player shows its folder, size and date, and `on phone` when this very version was saved (since 0.11.5: exports saved before show it again after another **SAVE**).
- **SHARE** hands one or more files to another app, which reads them from the MPC. The cable has to stay connected until that app is done.
- **SAVE** copies files to `Music/MPC Exports` on the phone, in the same folders, or to `Download/MPC Exports` when they aren't audio. A copy that fails or is stopped leaves nothing behind, and the same file isn't saved twice. Files with the same name and size are compared by content; a new mix gets a number. Saved files don't show up in New.
- **All files on the card** shows Projects, Samples, Expansions and each whole card, without hidden files. Files that aren't audio can be saved and shared, not played.
- **Android's file picker** has SampleSync as a source, so other apps can open files on the MPC. Only Android itself can look through the list; another app gets to read just the files that were picked or shared, and nothing outside the cards (`MpcProvider.kt`).
- All of this only reads. Nothing outside the app's own folder can be changed.

## Where a sample came from

- The app's folder on the card holds one hidden file, `.samplesync-origins`, with a line per sample: SHA-256, size, date of the sync, source, pack, name on the phone and an end mark, with tabs between them (`Origin.kt`). The date is empty for a sample that was synced before version 0.10.
- It is one file because every file takes a whole block on the card, 128 KB on the one that was tested. The information is not put in the WAV itself, because the app would no longer recognise the sample.
- The phone keeps a copy. On connecting it reads the list on the card and adds what it doesn't know yet, so the labels also come back after a fresh install. The first origin of a sample stays.
- Connecting doesn't write to the card. The list is completed at the end of a sync, and by **REMOVE FROM PHONE** before anything is removed. The MPC can be switched off right after a sync: its button shuts it down properly, which writes everything to the card. Pulling the power or the card right after a sync is not safe. Both also add samples that were synced earlier, as long as the phone knows their origin.
- If only writing the list fails, the sync or removal goes on. The phone's copy still has the origin, and the next time adds it.
- Lines are only added. A line that was cut off by a lost connection has no end mark; it is ignored, and that sample is added again. Lines of samples that are gone stay.
- A sample is matched by name and size, which survive a move. If that isn't conclusive, the app reads the file and goes by its content, once per file (`Origins.kt`).
- For shared files the source is "Shared" and the pack is the name of the zip. The app doesn't know which website it came from.
- Samples that were already off the phone before version 0.10 have no label.

## Recognising samples

- A sample is identified by the SHA-256 of its content, so a renamed or newly downloaded file isn't sent twice.
- What was chosen and sent is stored on the phone (`Ledger.kt`).
- On connecting, the app also looks for new samples in the category folders on the card, by name, size and SHA-256. Samples it finds count as synced, with the category of their folder. This also works after a fresh install.
- A synced sample counts as gone when no file in the category folders has its name and size, or its content.
- Samples elsewhere on the card don't count as synced.

## Sources

- **Folders:** any folder in the phone's storage, picked with Android's folder picker. It is read through Android's media index with read-only audio access, so no other permission is needed. Android doesn't allow the Downloads folder itself, only folders in it. The pack is the first folder below it. `Download/Splice/Samples` is there from the start and can be removed (`Source.kt`).
- **Sharing:** audio files and zips that another app shares, and zips opened with SampleSync. The app copies them to its own storage, because Android only gives it access for a moment. The zip's name is the pack; loose files go in the pack "Shared" (`Inbox.kt`).
- **Zips:** only the audio is unpacked, with its folders. Nothing is added if the zip is damaged, has a password or doesn't fit on the phone. Names in a zip can't point outside the app's folder.
- **Formats:** WAV, AIFF, FLAC, MP3 and OGG. Only WAV has been tried on a real MPC. For a shared file the app looks at the content: M4A and AAC are refused, whatever they are called, and a name without a known extension gets the one that fits. Before 0.11.4 it went by what the other app said, and an M4A ended up on the MPC as an MP3 that did not play well.
- The same content from two sources is one sample.

## Removing samples from the phone

- **REMOVE FROM PHONE** first looks up every synced sample on the card, by name, size and SHA-256.
- It also reads the files on the phone again. One that changed since it was synced stays.
- Only samples that are really there go to the phone's trash, after Android has asked for confirmation. They can be restored for 30 days.
- The app deletes its own copies of shared samples after the same check, for good. The file or zip that was shared stays where it was. When both kinds go, the app first says how many of each, because Android only asks about the files.
- After the last yes, it compares its own copies with the card once more before it deletes them. The app's own question disappears when the app comes back or the connection changes.
- Samples that were deleted or changed on the MPC stay on the phone.

## Connection

- **USB network:** SFTP to `root@192.168.155.1`, without a password. The MPC's SSH key is remembered and checked. With another key it says DIFFERENT MPC; a tap asks whether to use that MPC from now on, which clears nothing else.
- **Without an IPv4 address:** the MPC sometimes starts without one. The app then tries its link-local IPv6 address, only on a direct cable with one device on it (`LinkLocal.kt`).
- **Interruptions:** the USB network sometimes goes silent and recovers by itself within about a minute. The app reconnects and continues where it was (`Resume.kt`).

## Known limits

- When the MPC started without an IPv4 address, the IPv6 route did not help in the two cases seen on a phone, and the MPC has to be restarted. Android doesn't route anything to a cable network before it has an IPv4 address, so the app finds the MPC but can't connect to it. Why the MPC has no address is unknown.
- The cause of the silent USB network, on the phone or the MPC, is unknown. It was seen on a Pixel 9a.
- How the Splice app reacts to removed files has not been checked.

## Out of scope for now

Deleting or renaming samples on the MPC, learning rules, audio analysis, a notification on connecting, and downloading from links.

## Done when

- The automated tests pass: category rules, name clashes, interrupted copies, a full card, the list of origins, reading and jumping around in a file, and never writing outside the category folders.
- A sync works on a real MPC and the samples play there.
- A second sync sends nothing again, also not after a sample was deleted on the MPC.
