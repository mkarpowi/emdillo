<h1><picture><source media="(prefers-color-scheme: dark)" srcset="logo/signature-dark.svg"><img src="logo/signature.svg" width="340" alt="Emdillo"></picture></h1>

Emdillo is a Markdown reader and editor for Android 13 and later. Open a file, tap the pencil, then tap a paragraph to edit its Markdown while the rest of the page stays formatted.

<p>
  <img src="publication/art/previews/01-reading.png" width="30%" alt="Reading a field note with a checklist">
  <img src="publication/art/previews/02-editing.png" width="30%" alt="Editing a paragraph above a formatted table">
  <img src="publication/art/previews/03-chart.png" width="30%" alt="A pie chart in night mode">
</p>

These [interface previews](publication/art/README.md) use the offline editor in Chromium with sample notes.

## Choose an edition

| Edition | Features | Privacy |
| --- | --- | --- |
| Offline | Editor, search and document tools. No network or microphone permission. | [Offline policy](variants/offline/privacy.txt) |
| Full | All offline features plus optional Talk with ChatGPT or Claude, and voice input. | [Full policy](variants/full/privacy.txt) |

Both editions share the same Android package. Installing one replaces the other. Save your drafts before switching. To disconnect your ChatGPT account or remove your Claude key, do so in the full edition before installing the offline edition.

[Download Emdillo 0.5.3 for Android](https://github.com/mkarpowi/emdillo/releases/download/v0.5.3/emdillo-0.5.3.apk) · [Release notes](https://github.com/mkarpowi/emdillo/releases/tag/v0.5.3) · [Security review of 0.4.5](publication/android-security.md) · [Build and test](#build-and-test)

## Reading and writing

- Formulas (`$…$`, `$$…$$`, `\(…\)`, `\[…\]`) with KaTeX, tables, tasks, footnotes, alerts, code with colours.
- Diagrams written as text, in Mermaid's way, are drawn in the type and colours of the page: flowcharts, sequences, states, classes, entities, mind maps and pies. While you write one, the picture stands beside its text and follows it; a mistake is named with its line, and the last good picture stays. The button with three boxes starts one. Other kinds (Gantt, timeline and so on) are shown as code.
- The panel on the left slides in over the text, by its button or a swipe to the right, and goes away when a note opens, with a swipe to the left, a tap beside it, or Back. On a wide screen the pin keeps it open.
- Open a folder: its folders stand in one another with the number of notes in each, and every note is listed by the title in its header. By name or the newest first; an outline; and the previous and next note one tap away.
- Find a note by its title, name or folder, or by words in its text; a tap leads to the words.
- Make notes and folders in place, rename and delete with a long press, or with the three dots of the open note. A deleted note can be brought back from the message that says so.
- Three text sizes for hand and three for desk, size and width by hand, paper, white and night; kept separately for each kind of screen.
- Changes are written when you save. Until then they are kept inside the app. If another program changes the file, the page follows, or asks.
- Files that are not UTF-8 can be read but not changed.

## Talk in the full APK

**Upgrading from 0.4.4 or earlier?** Your notes, drafts and sign-in stay in place. Talk starts fresh because older conversation summaries cannot be tied to a specific account.

Mark a passage and tap **Talk**, or tap the speech bubble for the whole file. Say what should change, or just ask. While you talk, highlight any words, also new ones, and what you say next is about those. The changes appear in their place, old words struck through and new ones marked; go on talking until it is right, then **Keep it** (one step to undo) or **Go back**. Nothing reaches the text before that.

You choose who answers, and can change it in Settings at any time:

- **ChatGPT**, on your own Plus or Pro plan, within its limits. Tap **Continue with ChatGPT** and sign in on OpenAI's page in your browser: there is no key to enter and nothing else to install.
- **Claude**, with an API key of your own, billed by Anthropic to your account there. Tap **Use Claude**, then **Get a key**. On Anthropic's page tap **Create key**, choose **Somewhere else** and, for **Scope**, one workspace; copy the key and paste it into Emdillo once. Anthropic does not let other apps use a Claude plan directly; the Max, Ultra and Team plans include monthly API credits that you can claim on claude.ai.

If you do not want either, **Leave it out** takes it off the screen, and Settings can bring it back.

Each document has a conversation of its own, which goes on when you come back to it, also another day: "as I said about the introduction" works. A new Claude key from the same Anthropic account goes on with them; one from another account, or from one that Emdillo cannot tell, starts anew. **Settings** (the sliders at the top) has who answers, your account and **Sign out** or **Remove the key** (and **Enter a new key**, when Anthropic does not accept yours any more), the model, from the list that ChatGPT or Claude gives for your account, quick or careful answers, the language you speak, the voice that reads to you, and **Start a new conversation**.

To speak, tap **Voice** and review the first-use notice. Each new conversation waits for a new tap. Spoken questions go to ChatGPT or Claude automatically with the note. "Keep it", "go back", "read it", "mute" and "stop" are for Emdillo itself; the microphone button turns it off at once. The voices are those of your device, and each is heard when you choose it; **More voices** opens Android's own page, where others can be downloaded. One marked "uses the internet" sends the words it reads to its maker.

What goes where: when you ask something, and only then, the marked passage and, for context, the note it is in go to OpenAI or to Anthropic, whichever you chose, under your own account and its settings; Emdillo asks OpenAI not to store the answers. Emdillo makes no other connection, and the page that shows your documents is kept off the network. Emdillo never sees your password; the keys it gets instead are kept in its private folder, and signing out takes them back. Your Claude key is encrypted with a key that Android guards, and neither the page nor the logs ever see it. Your words and the answers are kept there too, for each document, shortened and without the document, ChatGPT's apart from Claude's, and are deleted when you sign out, remove the key or enter one from another account. Speech is turned into text by the device's own speech service, which may be an online one.

## Keyboard shortcuts

Ctrl+S save, Ctrl+E write, Ctrl+F find, Ctrl+Shift+F find in all notes, Ctrl+O open, Ctrl+N new, Ctrl+/ whole Markdown, Ctrl+B and Ctrl+I, Ctrl+Z and Ctrl+Y, Ctrl+P print, Ctrl+\ side panel, Ctrl+plus and minus size, Alt+left and right width, Alt+up and down the note before and after.

In the full APK, Ctrl+K opens Talk, Ctrl+Enter keeps a revision and Ctrl+M toggles the microphone during voice mode.

## Build and test

    ANDROID_JAR=/path/to/android-33/android.jar ./build.sh     # makes out/emdillo.apk
    PLAY=1 ANDROID_JAR=/path/to/android-33/android.jar ./build.sh  # offline out/emdillo.aab and out/emdillo-play.apk
    tests/run.sh OUT [list-of-markdown-files]                   # the core, on a JDK
    tests/play.sh OUT                                          # offline assets after tests/run.sh
    tests/page.sh OUT t_read.js                                 # the page, in mutool; also t_files.js, t_panel.js, t_diagram.js, t_write.js, t_talk.js, t_claude.js, t_fix.js, t_again.js, t_again2.js, t_random.js, t_real.js
    CHROME=/path/to/chrome-headless-shell tests/look.sh OUT     # the page in a real browser, at five widths, after tests/run.sh

Use Bash, a JDK, AAPT2, zipalign, D8, apksigner, zip and unzip. Set `D8` and `APKSIGNER` to the corresponding JARs outside Termux. Play builds also use Python 3 and a digest-checked Google bundletool 1.18.3. Set `BUNDLETOOL` to the local JAR or allow the script to fetch it. Run the page tests with MuPDF’s `mutool` and an absolute output directory. They use a small stand-in for a browser, which is quick but knows nothing of styles or sizes. `tests/look.sh` opens the same page in Chrome and checks that nothing is cut off, covered or off the screen, and that an edit reaches the file. [Chrome for Testing](https://googlechromelabs.github.io/chrome-for-testing/) has a `chrome-headless-shell`.

`src/` contains the editor and Android layer. The selected `variants/` directory supplies the native integration and privacy notice. The Play build compiles a limited set of Java files and stages the offline page in a temporary directory. It checks the signed bundle, universal APK, manifest, bytecode and packaged assets before replacing any outputs.

The first full APK build can create a signing key. Play builds require an existing directory containing `key.p12` and `pass`. The [packaging script](tools/package.sh) defines the default key directory, signing alias and optional upload key settings. Keep a secure backup outside the project. See the [release checklist](publication/README.md).

## Licence

MIT. The libraries and the typeface have their own licences, listed in `assets/notices.txt`.
