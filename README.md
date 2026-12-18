# CallBuddy

An Android app that answers calls you don't pick up and talks to the caller in your style, using Google Gemini (free API key).

How it works: after the phone rings for a set time, it answers, turns on speakerphone, listens to the caller through the mic, sends the audio to Gemini, and speaks the reply with the phone's text-to-speech. After the call you get a summary and the full chat.

## Install
1. Open **Releases → CallBuddy (latest build)** on your phone and download `CallBuddy.apk`.
2. Open it and allow installing from your browser if asked.

Updates: every build is signed with the same key and gets a higher version number, so a new `CallBuddy.apk` installs over the old one and keeps your settings. (If you installed a build from before version 1.1, uninstall it once first: those were signed with a random key.)

### Signing secrets (one time, for the repo owner)
In GitHub → Settings → Secrets and variables → Actions, add:
- `SIGNING_KEYSTORE_B64`: the keystore file, base64-encoded
- `SIGNING_PASSWORD`: its password (key alias `callbuddy`)

Builds on `main` fail without them, so a wrongly signed APK is never published. Keep a backup of the keystore: if it's lost, the next APK won't install over the old one.

## Setup (in the app)
1. **Grant permissions**.
2. **Turn on accessibility service** → CallBuddy → On. If it says "restricted setting": App info → ⋮ → *Allow restricted settings*.
3. **Get a free Gemini API key** at aistudio.google.com, paste it in.
4. Fill in your name and how you talk, switch on **AI answers my calls**, Save.
5. Use **Start test chat** to hear it without a call.

## Limits
- Audio goes speaker → mic, so keep the phone in a quiet place. Replies take 2–3 seconds.
- Android 12 and newer don't let apps switch a phone call to loudspeaker, so CallBuddy taps the call screen's **Speaker** button itself (that's why the accessibility service can see the call screen). It waits for loudspeaker before greeting the caller.
- Android mutes the normal mic for apps during a call. CallBuddy's mic source is on **Auto**, which records with "Voice recognition" (allowed for accessibility services during calls) and switches to another source if Android mutes it. Each call in **See answered calls** shows which mic was used. If it still hears nothing, pick a source by hand in section 3.
- Tap **Take over call** in the notification to stop the AI and talk yourself.
