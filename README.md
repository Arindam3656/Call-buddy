# CallBuddy

An Android app that answers calls you don't pick up and talks to the caller in your style, using Google Gemini (free API key).

How it works: after the phone rings for a set time, it answers, turns on speakerphone, listens to the caller through the mic, sends the audio to Gemini, and speaks the reply with the phone's text-to-speech. After the call you get a summary and the full chat.

## Install
1. Open **Releases → CallBuddy (latest build)** on your phone and download `CallBuddy.apk`.
2. Open it and allow installing from your browser if asked.

## Setup (in the app)
1. **Grant permissions**.
2. **Turn on accessibility service** → CallBuddy → On. If it says "restricted setting": App info → ⋮ → *Allow restricted settings*.
3. **Get a free Gemini API key** at aistudio.google.com, paste it in.
4. Fill in your name and how you talk, switch on **AI answers my calls**, Save.
5. Use **Start test chat** to hear it without a call.

## Limits
- Audio goes speaker → mic, so keep the phone in a quiet place. Replies take 2–3 seconds.
- Some phone brands block the mic during calls. Try the other mic sources in section 3.
- Tap **Take over call** in the notification to stop the AI and talk yourself.
