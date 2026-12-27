# Release review · Emdillo 0.4.4 (20)

27 December 2026 · Android 13 and later · `io.github.mkarpowi.mdink`

## Findings and changes

| Priority | Risk | Change made |
| --- | --- | --- |
| High | An edit could exist only in memory after a safety copy failed. Switching notes could discard it. | Finish queued edits before a document change and keep the current note open if the safety copy fails. Save or save a copy while the text is still available. |
| High | Save a copy could resolve to the original document through another Android address. | Reject matching document identities before the write. |
| High | A failed restore could delete a file after a successful write, or erase another writer’s changes. | Preserve written data and the stored recovery copy on verification failure. Limit failed-write cleanup to a confirmed empty placeholder. |
| High | Reusing an old file address could attach an unrelated draft to a new note. | Keep that draft separately recoverable from Recent. |
| High | The Talk feature lacks an in-app AI report service. | The Play build excludes voice, account and AI classes and controls. Its merged manifest has no permissions. The separate full APK retains Talk, waits for a new microphone tap per conversation and explains automatic sending before first use. |
| Medium | Android's file provider could stall the picker callback. Large titles or folder paths could exhaust memory. | Resolve names on the folder worker, ignore stale results and limit cached headings to 256 UTF-16 units plus an ellipsis. Reject unusually long paths and folders over 20,000 eligible entries with a visible message. |
| Medium | Unexpected input could reach the WebView, logs or Android file APIs. | Check content URIs, limit local WebView requests by origin, method and frame, restrict preference writes, prevent MIME sniffing and sandbox local SVG responses. Keep arbitrary console text out of diagnostic logs. |
| Medium | The earlier build produced only an APK. | Build a signed bundle, derive the offline universal APK and verify the merged manifest, packaged assets, bytecode, archive integrity, signing and ZIP alignment. |

## Verification on the release snapshot

- All seven Java suites passed. Account, model and file failure tests used local fixtures. No live sign-in or speech recognition was exercised.
- All 11 page suites passed with 599 checks. Seven suites against the staged offline page passed with 275 checks. The suites overlap.
- An additional 392 × 810 simulated phone run opened 247 documents and rendered 768 pieces with 295 checks passing. It used the project README, 240 generated notes and six store samples. The text parser also passed over all 247 files. Device performance remains unmeasured.
- Chromium rendered the six preview scenes and reached the privacy callback at 432 × 768 and 320 × 480. The offline page, styles and script matched the final release.
- Google bundletool 1.18.3 validated the signed bundle and generated the universal APK. The manifest contains the intended package, label, version, minimum SDK 33 and target SDK 36. No requested permissions or native libraries were present. The APK and AAB had identical DEX and 33 identical assets, including the offline policy.
- Both APKs passed signature and alignment checks. Their signing certificate matched the signed 0.4.2 and 0.4.3 APKs. The AAB signature verified against the existing key. Play's eventual app signing certificate still needs confirmation.
- The standalone privacy page matches the offline in-app text. The 512 × 512 icon, 1024 × 500 feature graphic and six 1080 × 1920 previews passed format checks.

## Remaining risks

An Android provider can change a file between the last check and a write. No local recovery mechanism can guarantee persistence if the device runs out of storage and Android kills the process. Keep a separate backup for important notes. The native picker, keyboard, WebView lifecycle, upgrade, process death, printing and accessibility need device tests. Check the [release checklist](README.md) before distribution.
