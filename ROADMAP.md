# Future work

Ideas and open points after version 0.11. How the app works now is in [SPEC.md](SPEC.md). Move an item there once it is built. What still has to be tried on a real phone and MPC is in [TESTING.md](TESTING.md).

## To find out

- [ ] Why the USB network goes silent on a Pixel 9a. The app reconnects by itself.
- [ ] Why the MPC sometimes starts without an IPv4 address.
- [ ] Whether to take the IPv6 route (`LinkLocal`) out of the app. It finds the MPC but can't connect to it: Android only sets up routing for a cable network once that has an IPv4 address, and until then answers "network is unreachable". Seen on a Pixel 9a; an app can't change this. Telling a cable without an address from no cable at all has to stay.
- [ ] How the Splice app reacts when its files are removed.

## Before the repository is public

- [ ] Check all files and the whole history for personal details.
- [ ] Decide whether to offer a signed APK as a release.

## Ideas, not decided

The most useful ones first, each with what makes it fit this app.

- **Show when the cable can be unplugged:** say on the display that another app is still reading a shared file, and that it is done. Now only a sync, a move and a save show that they are busy.
- **Convert M4A and AAC to WAV** when they are shared, as phones and video apps often make those.
- **Search in On MPC**, by name, tempo and key. Many sample names hold those (`90`, `Dm`), so the app could show every loop that fits the project you are working on.
- **Back up projects** to the phone, whole folders at once. It only reads from the card, and there is no other copy when a card fails.
- **More kinds of audio to New:** the sound of a shared video, and formats the MPC can't play, such as voice messages, turned into WAV by Android itself.
- **Record with the phone** and cut off the silence. The recording appears in New like any other sample.
- **Space and duplicates:** how full the card is, and which samples are on it more than once. Only to look at, because the app doesn't delete on the MPC.
- **Notes on exports**, such as "too much bass", to read back at the next session.
- **Loop playback** for loops, to hear how they repeat.
- Learn from the user's choices when guessing a category
- A notification when the MPC is connected and there are new samples
- Audio analysis for samples whose name says nothing
