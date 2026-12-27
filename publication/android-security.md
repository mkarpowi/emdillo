# Emdillo 0.4.5 (21) · Android security review

27 December 2026 · Full and offline editions · Based on `e1a1670`

This review covers the Android entry points, storage, editor, Talk and packaged files. Priorities reflect potential impact on users' data. The work focused on prevention and regression testing.

## Findings and fixes

| Priority | Risk | What changed |
| --- | --- | --- |
| High | An incoming document or a page request could select a file outside the intended set. | Validate the content address, requested permissions and Android grants on handoff. Require both read and write access for a new file. Limit page requests to the current note, folder entries, recent notes and recoverable drafts. Check returned tree identities. See [Android content resolver guidance](https://developer.android.com/privacy-and-security/risks/content-resolver). |
| High | A provider could return an existing file for a new copy. Recovery could put a private note in a different folder without confirmation. | Check document identity and probe new targets for content before writing. Bind each alternate recovery offer to the selected folder and require a separate confirmation. Invalidate pending folder operations, search results and cached titles when access is revoked. |
| High | Interrupted cleanup, a delayed model request or a retry during an account change could reuse another session's context. | Bind summaries, open conversations, model lists and retries to the active sign-in. Read the model list from memory. Clear the model choice on sign-out or account change. Check for duplicate callback parameters and validate the signing key metadata, audience, authorized party, subject and token times against the [OpenID Connect validation rules](https://openid.net/specs/openid-connect-core-1_0.html#IDTokenValidation). |
| High | A microphone permission result or speech callback could arrive after consent or account state changed. | Recheck the voice notice, mute state, Talk setting and active account before listening and accepting results. Reject new Talk requests while disabled. |
| Medium | An interrupted sign-in save could leave a temporary credential file outside the existing backup exclusions. | Delete abandoned temporary credentials on startup. Exclude both credential files and conversation summaries from cloud backup and device transfer. |
| Medium | Untrusted note content could reach more WebView resources or native settings than the editor needs. | Restrict navigation, resource types and bridge preferences. Serve HTML only at the bundled root, block frames and workers, and apply consistent link validation in the renderer and native bridge. See [Android WebView bridge guidance](https://developer.android.com/privacy-and-security/risks/insecure-webview-native-bridges). |
| Medium | Large or malformed inputs could stall rendering or create ambiguous structured data. | Bound paths, JSON, repeated attributes, formulas, highlighted code and diagram complexity. Fall back to readable source for oversized blocks. Reject binary notes, ambiguous JSON and invalid edit positions. |
| Privacy | Android previews and diagnostics could expose note or conversation content. | Disable recent-task snapshots, mark app clipboard copies [sensitive](https://developer.android.com/privacy-and-security/risks/secure-clipboard-handling) and omit raw provider and console diagnostics. Copies can still be pasted. |

## Verification

| Check | Result |
| --- | --- |
| Java suites, including local file, account and voice fixtures | Eight passed, including 87 access and JSON checks |
| Full editor in the page test harness | 11 suites passed, 611 checks |
| Staged offline editor in the same harness | Seven suites passed, 282 checks overlapping the full editor |
| Full APK | Signature and alignment passed. Permissions are internet, loopback and microphone. |
| Offline Play APK and AAB | Signatures, APK alignment and bundle validation passed. The merged manifest requests zero permissions. DEX and 33 assets matched across packages. The offline checks found no Talk, account or speech implementation. |
| Backup rules | Both compiled APKs contain the temporary credential exclusion for cloud backup and device transfer. |

Initial builds used a disposable key. Both 0.4.5 APKs were then signed with the existing release key and their certificates matched the published 0.4.4 APK. Sign-in tests used local fixtures. The page harness used simulated browser events.

## Remaining device checks

- On Android 13 and a current Android device, check sharing, open, create, rename, recovery and grant revocation with local and cloud providers. A provider can still change a file between the last check and a write.
- Test upgrades, process recreation and account changes with a test account. Upgrades keep the sign-in and start fresh Talk history because older summaries lack an owner marker. Unmarked files can remain in private storage until replaced or cleared. Notes and drafts are unaffected.
- Check the real browser callback, permission dialog, mute, speech cancellation and sign-out while a request is pending.
- Check WebView navigation, local pictures, formulas, printing, task previews and clipboard behavior on-device. Large formulas and code blocks may display as source. Providers that omit explicit read grants may require opening through the picker.
