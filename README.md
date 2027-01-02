# Boshi AI Keyboard v0.3 (Android preview)

**No manual dictionary download or import is required.** This build packages the GPL Boshiamy character table into the APK at build time. It works offline after installation.

## How to use
1. Download the **latest successful** `Boshi-debug.apk` from [Releases](https://github.com/yichincho/Boshi/releases/tag/preview).
2. Install the APK, open the **Boshi AI Keyboard** settings, and check the displayed number of loaded mappings. It should be well over 10,000.
3. Open **System → Languages & input → On-screen keyboard**, enable Boshi, then select it as the input method.
4. Type Latin Boshiamy codes and select an offline phrase candidate. The optional AI action needs a user-provided Gemini or NVIDIA API key.
5. If desired, use the remaining **Rime YAML / TSV** import button to override the built-in dictionary.

## Dictionary source and license
- Upstream: https://github.com/jdh8/ibus-boshiamy
- Original table: https://github.com/jdh8/ibus-boshiamy/blob/master/boshiamy.txt
- Header states LGPL for the file and GPL for the table; treat redistribution conservatively under GPL terms. Keep upstream author attribution and corresponding source accessible. Build workflow fetches this source and generates an ASCII-letter-code subset in `app/src/main/assets/boshiamy.tsv`.
- Main original application source is available in this repository under MIT. The combined distributed application/dictionary package is subject to applicable GPL/copyleft conditions. See upstream licenses before redistributing modified builds.

## Limitations
This is an experimental **native Android keyboard**, not a full port of Trime/Rime. Its bundled dictionary currently excludes codes that include punctuation or other non-letter symbols. It supports offline multi-character segmentation, not true Rime contextual prediction. On-device tests have not yet been performed. API keys are encrypted per provider with an Android Keystore AES-GCM key (same approach as yichincho/buylist). Text is sent to the cloud only when AI is configured; avoid sensitive text in AI mode. Learned words (picks, next-word pairs, phrases) are kept in an app-private SQLite database on the phone and re-analysed by a periodic JobScheduler job; they are never uploaded.

## Build
GitHub Actions builds Android debug APK with Android SDK 35 and Java 17, validates the downloaded dictionary (more than 10,000 entries), then releases a directly downloadable APK at:
https://github.com/yichincho/Boshi/releases/download/preview/Boshi-debug.apk

Other source files: `CodeDecoder.java` reads the bundled asset by default, `DictionaryImporter.java` supports optional custom table import, and `SettingsActivity.java` shows the mapping count and AI controls.


## v0.7 input behavior
- The period key displays and inserts ASCII `.` in Chinese and English modes. In Chinese mode, pending code `s` followed by `.` inserts `？` without committing the `s` candidate. Other codes still commit normally before the period.
- One to five Chinese characters use offline candidates and learned ordering only. AI (including the manual AI key) requires at least six Chinese characters; Latin codes, spaces, digits, and punctuation do not count.
- AI supplements local candidates after a 400 ms pause. Pending decoded phrases get full-sentence alternatives; after committing text, AI suggests continuations for the current sentence. Sentence-ending punctuation and newlines reset the context.
- Existing automatic AI and provider controls remain effective. Password fields do not send AI requests. Local candidates stay available during requests and on failure; stale responses cannot replace candidates after typing, deletion, language switching, or leaving a field.
- Run rule regression checks with Java 17: `javac -d /tmp/boshi-tests app/src/main/java/tw/boshi/keyboard/InputRules.java tests/InputRulesTest.java && java -cp /tmp/boshi-tests tw.boshi.keyboard.InputRulesTest`. GitHub Actions runs these checks and compiles the APK for pull requests.

## v0.7.1: offline next-word candidates without learning history
The keyboard now bundles conversation seeds plus up to 60,000 frequent phrases from [Rime essay](https://github.com/rime/rime-essay/tree/054920de4f54c9e5994276a96a4fc2a35cb51aa3) (LGPL-3.0). The original authors, license, GPL text, pinned source URL, and modification notice are packaged under `assets/rime-essay/`. `scripts/build_offline_lexicon.py` selects and orders the phrases; the original unmodified vocabulary is available at that source URL.

After committing a character, local suggestions combine personal followers with built-in completions, using the longest matching suffix of up to four characters. For example, after `有`, tapping `時間` appends only `時間`. No API key, prior training, or learning switch is needed for built-in suggestions. Disabling learning still allows built-in candidates; password fields and English mode suppress them. Pending Boshiamy codes continue to show the normal decoder candidates. AI keeps the six-character gate.

## v0.8.0: keyboard speech-to-text
Tap the microphone at the right of the Boshi candidate row, allow microphone access on first use, then tap it again after returning to the input field. Speak Mandarin; the phone recognition service is requested to use `zh-TW`. Tap ■ to stop, or pause for the service to finish. Partial text is previewed only in the candidate row; a final result is inserted once at the original input connection for editing. Boshi never sends the chat message, creates an audio file, or attaches audio. The system speech provider may process speech over its network according to its own settings; no Boshi Gemini/NVIDIA key is needed.

If no speech provider is installed/enabled, Boshi displays a setup hint. Denied microphone access, no match, network failures, timeouts, and a busy provider show retry guidance. Finish pending Boshiamy selection before dictating. Typing, moving the cursor, changing fields, hiding the keyboard, and service destruction cancel speech and reject late results. Password/numeric/phone fields do not start speech recognition. The active microphone changes to a stop button, then a waiting indicator while final recognition completes; it cannot restart until the previous result/error is complete.

## v0.9.0: custom quick phrases
Open **常用字串／快捷片語管理** in Boshi settings. Add a 1–16 letter shortcut, a candidate display name, and the full text (up to 10,000 UTF-16 characters, including punctuation, whitespace, emoji and line breaks). Up to 200 entries can be saved, edited, renamed or deleted. Data is kept in a separate app-private preference store; clearing learned words does not delete these explicit shortcuts.

In the Chinese keyboard, an exact shortcut displays all matching **📌 name** candidates alongside the original decoder candidates. Tap that name to insert the full literal content. Space/punctuation keep the normal decoder behavior; custom text expands only by tapping its pinned candidate. English/password fields do not show shortcut candidates. Reopening the keyboard reloads saved changes.

Quick phrase insertion itself does not call AI, rewrite text, send an editor action, or record the expanded paragraph as a learned code/word or habit. Pending exact shortcut codes suppress AI candidate generation. The existing configured AI can still use editor context after subsequent normal typing.

## v0.9.1: multiple phrases for the same decomposition code
A code such as `sub` may be assigned to multiple phrases, including entries with the same display name. All matching pinned candidates appear together before the normal decoder candidates; repeated-code candidates include short text previews to distinguish their contents. Each entry has a stable ID, so editing, changing its code, or deleting one affects only that entry.

Storage version 2 preserves stable IDs and duplicate-code entries. Version 1 dictionaries from v0.9.0 are read without losing text and receive entry IDs; the next save writes version 2. The app-private preference key is unchanged, and no migration clears user data.

## v0.10.0: caps lock, code-as-English, homophones
- **Caps lock:** in English mode, tapping ⇧ turns it into ⇪ and every letter stays uppercase until ⇪ is tapped again. Switching 中/英 resets to lowercase.
- **Forgot to switch to English:** long-press the pending code shown at the left of the candidate row (e.g. `hello`). Those letters are inserted exactly as typed and the keyboard switches to English mode. A short tap only shows a hint.
- **同音字:** long-press any candidate (decoder candidates, suggestions or AI results). The row lists characters with the same reading as its last character, same tone first, then other tones of the same syllable, each with its shortest Boshiamy code as a reminder of how to type it. Tap one to insert it in place of the candidate; for a phrase such as `你好`, only the last character is replaced. Tap ✕ to return to the normal candidates.
- Readings come from [Rime Terra Pinyin](https://github.com/rime/rime-terra-pinyin) (CC BY-SA 3.0, derived from CC-CEDICT), pinned in the build workflow. `scripts/build_homophones.py` keeps single-character readings of at least 5% weight, only for characters in the bundled Boshiamy table, ordered by Rime essay frequency. Attribution is packaged under `assets/terra-pinyin/`. Everything works offline.

## v0.10.1: emoji row in number mode
Tap **?123**: a new top row offers 👍 👏 🎉 ❤️ 😊 🙏 💪 😂. Tapping one inserts it directly. If a Boshiamy code is still pending, its first candidate is committed before the emoji, the same as other symbol keys. Letter mode is unchanged.

## v0.11.0: fixed signing key, quick-phrase backup
- **Updates keep your data:** every published APK is now signed with one fixed key, so later versions install over the old one and keep quick phrases, AI keys and learned words. Builds before v0.11.0 used a temporary key each time; moving from those to v0.11.0 needs one uninstall, so back up quick phrases first. Never uninstall to update after that.
- **Quick-phrase export/import:** in **常用字串／快捷片語管理**, **匯出全部** copies every phrase to the clipboard as text and offers to save or share it. **匯入** accepts that text (or a hand-written list) and only adds entries; identical ones are skipped and nothing is overwritten. Format:
  ```
  === addr 地址
  台北市中正區…
  === mail Email
  hello@example.com
  ```
  Each entry starts with `=== code name` (code: 1–16 letters; name optional), followed by its content lines. Trailing blank lines are dropped. Content lines that themselves begin with `=== ` are exported with a leading `\`.
- **Maintainers:** the build reads repository secrets `BOSHI_KEYSTORE_BASE64` (base64 of the PKCS#12 key, alias `boshi`) and `BOSHI_KEYSTORE_PASSWORD`. Without them, main-branch builds stop instead of publishing an APK that cannot update the installed app; the workflow also checks the APK certificate SHA-256 before release.

## v0.11.1: current NVIDIA models
NVIDIA retired every model Boshi used to suggest (Llama 3.3 70B, Llama 4 Maverick, Qwen 3.5 397B, DeepSeek V3.1, Kimi K2, gpt-oss 120B/20B); they now answer HTTP 410 "end of life". The default NVIDIA model is now `z-ai/glm-5.3-flash`, and the suggested list contains only models confirmed live on 2026-12-12 by [yichincho/ai-models](https://github.com/yichincho/ai-models). A saved model that is known to be retired falls back to the default automatically, and an HTTP 410 error now says the model was retired.

## v0.11.2: Gemini 3.8 Flash by default
The default Gemini model is now `gemini-3.8-flash`, and the suggested list is `gemini-3.8-flash`, `gemini-3.6-flash`, `gemini-3.5-flash-lite` and `gemini-flash-latest`. A saved Gemini 2.5 (Flash, Flash Lite, Pro) or Gemini 3.1 Flash Lite choice switches to Gemini 3.8 Flash automatically. **選擇模型** still shows only the models your key can use right now.

## v0.11.3: bottom row above the navigation bar
On Android 15 and later the keyboard is drawn behind the system navigation bar, which covered the bottom row (中, ?123, space, Enter). The keyboard now adds the navigation bar's height below that row, for both button and gesture navigation.

## v0.11.4: number pad
**?123** now opens a 3×3 number pad (1 2 3 on top) with `+` `−` `×` `÷` `=` `%` on the left. `−` types an ASCII `-`; long-press `×` for `*` and `÷` for `/`. The emoji row stays on top. **符號** opens a second page with the remaining symbols and full-width punctuation; **123** returns to the pad and **ABC** to the letters.

## v0.11.5: numeric quick-phrase codes
A quick-phrase code can be 1–16 letters or 1–16 digits (not mixed). Type the digits, in Chinese or English mode, and tap the **📌** candidate: the digits are replaced by the phrase. Only the whole number before the cursor matches, so code `12` does not appear inside `512`. Quick phrases, letter codes included, now also work in number and phone fields; password and PIN fields still show none. An app that accepts only digits may still reject other characters in the phrase.

## v0.11.6: @ on the number pad
The number pad now has `@` where `=` was. `=` is on the **符號** page.

## v0.11.7: voice input reliability and key colors
The voice key is amber while starting, red once the speech service reports that the microphone is open, and blue while converting. Google's speech service is tried first, then the system default, then other installed services, if one fails or does not respond within 6 seconds. If the final result is missing, the words already previewed are inserted. An app refreshing its field, or the cursor moving, no longer cancels dictation; the text goes in at the current cursor. Errors stay in the candidate row until the next key.

## v0.11.8: microphone permission status
The microphone button in Boshi settings shows the permission: green when it is on, amber when it is off. The recording colors (amber, red, blue) are on the keyboard's 🎤 key. The settings and quick-phrase screens now stay clear of the status bar, navigation bar and keyboard on Android 15 and later.

## v0.12.0: clipboard and recent screenshot quick-paste
- **Toolbar icons:** the keyboard top bar now has a clipboard icon (notepad) and a settings gear icon whenever no Boshiamy code is pending.
- **Clipboard panel:** tap the clipboard icon to toggle the clipboard on/off, view recent screenshots and copied text, or tap any item to paste it directly. Sensitive system clips (`EXTRA_IS_SENSITIVE`) are skipped.
- **Recent screenshot quick-paste:** in Boshi settings (**⚙ → 剪貼簿**), **啟用剪貼簿** and **在剪貼簿中儲存最近的螢幕截圖** are enabled by default, with a live green/amber photo permission status button. After taking a screenshot and returning to an image-capable input box (such as Gemini), the latest screenshot thumbnail appears directly on the keyboard top bar; tapping it attaches the image via `InputConnection.commitContent` served through Boshi's private read-only `ClipboardImageProvider` without opening the photo gallery.

## v0.12.1: faster voice input startup
- **Remembers the working speech service:** once a speech service opens the microphone, Boshi saves it and tries it first on every subsequent tap instead of repeatedly waiting on a hung service.
- **Better default priority & faster fallback:** starts with the phone's system default speech service, then Google Speech Recognition & Synthesis (`com.google.android.tts`), then Google App (`com.google.android.googlequicksearchbox`), then other installed services. Any service that times out or faults is demoted to the end, and the silent-start failover timeout when fallback services exist is reduced from 6 seconds to 2.5 seconds.


