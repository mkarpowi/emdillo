# Emdillo artwork for Google Play

## Listing graphics

| File | Format | Suggested alt text |
| --- | --- | --- |
| [icon.png](icon.png) | 512 × 512, 32-bit RGBA | An ivory hash mark and a coral cursor on a charcoal square. |
| [feature.png](feature.png) | 1024 × 500, 24-bit RGB | A cream notebook with a coral bookmark. The page reads “Emdillo” and “Markdown notes.” |

The icon uses the launcher mark on a full square. Google Play applies the corner mask. The feature graphic uses the Signature lettering with the cursor at the end of the name. The SVGs contain outlined letters and need no installed fonts.

To rebuild both PNGs with MuPDF, run these commands from this directory.

```sh
mutool draw -q -c rgba -w 512 -o icon.png icon.svg
mutool draw -q -c rgb -w 1024 -o feature.png feature.svg
```

## Phone previews

The [previews](previews/) show the staged offline editor in headless Chromium at 432 × 768 CSS pixels and 2.5× density. Each capture is a 1080 × 1920 RGB PNG. A temporary bridge supplied data from Emdillo’s Java core using only the [sample notes](samples/). The browser rendered the app’s actual page, styles, fonts, charts and equations.

**Confirm on Android before uploading.** These browser captures omit the Android system bars and keyboard. Fonts, WebView layout and controls may differ on the release build. Use a phone or emulator running that build for the final screenshot check.

To recreate the scenes, copy the contents of `samples/` into a folder named `Notebook` and open it in Emdillo. Keep both subfolders together so navigation and search work. Choose Baskerville and a width of 55. For the editing view, tap the pencil, tap the second paragraph and let the hint fade. For search, open the Files panel from Blue hour and enter `lighthouse`.

| Preview | Note | Theme and size | Suggested alt text |
| --- | --- | --- | --- |
| [01 Reading](previews/01-reading.png) | Blue hour.md | Paper, 22 | A morning journal entry with a quote, a three-item checklist and a link to tomorrow’s route. |
| [02 Editing](previews/02-editing.png) | Route.md | White, 24 | One paragraph shows editable Markdown while the walking times below stay formatted as a table. |
| [03 Chart](previews/03-chart.png) | Prints.md | Night, 25 | A pie chart divides 24 exhibition prints into harbour scenes, portraits and landscapes. A checklist follows. |
| [04 Formula](previews/04-formula.png) | Optics.md | White, 20 | A typeset equation and highlighted Python code calculate image height in a pinhole camera. |
| [05 Search](previews/05-search.png) | Blue hour.md | Paper, 22 | Search finds “lighthouse” in four notes and highlights each match in context. |
| [06 Flowchart](previews/06-flow.png) | Workflow.md | Night, 24 | A flowchart shows how photos and sketches from field notes come together in a printed guide. |

See Google’s [preview asset guidelines](https://support.google.com/googleplay/android-developer/answer/9866151) and [Play icon specifications](https://developer.android.com/distribute/google-play/resources/icon-design-specifications).
