# Emdillo 0.4.5 · Google Play release checklist

**Status**  Signed candidate for internal testing. No Play submission, approval or live privacy URL has been confirmed.

## Choose the right file

| File in the release kit | Use |
| --- | --- |
| `emdillo-0.4.5-play.aab` | Upload to the Google Play internal test track. |
| `emdillo-0.4.5-play.apk` | Install locally to test the offline app built from that bundle. |
| `listing/en-US/` | Copy the title, descriptions and release notes into Play Console. |
| [Artwork](art/README.md) | Use the icon and feature graphic. Verify the six previews against Android before supplying screenshots. |
| [Privacy page](privacy.html) | Host this page at a stable public HTTPS URL before submission. |
| [Security review](android-security.md) | Tests, changes and remaining limitations. |

The separate `emdillo-0.4.5-full.apk` includes Talk and microphone support. Keep it out of Play testing and distribution. The offline listing and declarations cover only the offline edition. Adding Talk to Play would require an in-app reporting path for offensive AI responses and a fresh review of its data disclosures, access requirements and content safeguards. See [Google Play's AI policy](https://support.google.com/googleplay/android-developer/answer/13985936).

Both APKs have the same Android package and share data. Installing one can replace the other. Save drafts before switching and sign out of Talk first if you want to revoke access. The offline build leaves earlier account data in private storage and cannot sign you out.

## Before the first upload

- [ ] In Play Console, confirm developer verification, [package registration](https://support.google.com/googleplay/android-developer/answer/16984799) and availability of the package ID in [AndroidManifest.xml](https://github.com/mkarpowi/emdillo/blob/main/AndroidManifest.xml) with version code 21. The installed label is Emdillo. The target is API 36 and the minimum is API 33. Confirm any current [target API requirements](https://support.google.com/googleplay/android-developer/answer/16561298) in Console.
- [ ] Confirm the name and artwork rights in your launch markets. This preparation does not establish trademark clearance.
- [ ] Choose the developer identity, distribution countries and price. Suggested category is Productivity. Confirm the [public support email](https://support.google.com/googleplay/android-developer/answer/13634081) that will appear in the listing.
- [ ] Protect updates for existing installations. Compare the **app signing** certificate in Console to the fingerprint below. During initial [Play App Signing setup](https://developer.android.com/studio/publish/app-signing), use Play's guided existing-key flow if you want updates over sideloaded versions. Use the Console's encrypted transfer steps. Keep the keystore and passphrase out of Git, support posts and release files. A separate upload certificate alone cannot preserve update compatibility.
- [ ] This AAB uses the existing key for upload. If Console already requires a different upload identity, configure the registered key in the [packaging script’s upload settings](https://github.com/mkarpowi/emdillo/blob/main/tools/package.sh), rebuild and recheck the bundle. Keep a secure backup of both identities.
- [ ] Host [privacy.html](privacy.html) without a login, geographic restriction or edit access. Verify it from a signed-out browser. The in-app policy is under Settings → Privacy policy. It lists the public project issue tracker and warns against posting private information. If the contact or policy changes, update `variants/offline/privacy.txt`, run `python3 tools/render-policy.py` and rebuild. See [User Data](https://support.google.com/googleplay/android-developer/answer/10144311).

Existing app signing certificate SHA-256

```text
75beb9e885af390030f9b81ea03c945b597063d5b8c781aa2d58f33daa19b103
```

## Draft Play Console declarations

Confirm these against every artifact you distribute through Play before attesting. [Data safety guidance](https://support.google.com/googleplay/android-developer/answer/10787469) covers all active versions and regions.

| Field | Proposed answer for this offline release |
| --- | --- |
| App access | All features available without sign-in. Choose a Markdown file or folder through Android's picker. |
| Advertising | No ads, ad SDK or advertising ID. |
| Accounts | No account creation or sign-in. |
| Data safety | No user data collected or shared by the app. No app-operated network service, analytics SDK or remote crash reporter. Selected providers may sync files. Users can send content to their chosen clipboard, print service or external app. |
| Sensitive permissions | No manifest permissions. File and folder grants come from the system picker or other apps. |
| Content and audience | General-purpose writing tool. Complete the rating questionnaire and select the intended ages and countries in Console. No public user feed, social messaging, marketplace or AI generation in this build. |
| Support | [Project issues](https://github.com/mkarpowi/emdillo/issues) for public, non-sensitive reports. Supply a monitored public support email in Console. |

## Internal testing before rollout

- [ ] Install the Play test release on Android 13 and a current Android device. Test both a fresh installation and an upgrade from a signed earlier APK with a disposable draft. Verify that the draft, folder access, preferences, reading position and existing files survive.
- [ ] Open the included sample folder. Check a local and cloud-backed document, denied access, offline provider errors, read-only files, Save, Save a copy, rename, delete, restore, an external edit conflict and reopening after process death. Use throwaway copies.
- [ ] Check the native privacy dialog, back navigation, external links, PDF printing, text selection, local images, large type, TalkBack, rotation, dark mode and a narrow screen with the keyboard open. Verify the absence of Talk, account prompts and microphone access.
- [ ] Check the six browser previews on real devices, replacing them with Android captures if needed. Follow [Play screenshot guidance](https://support.google.com/googleplay/android-developer/answer/9866151). Review the Play pre-launch report and resolve any release-blocking failures.
- [ ] If the account is personal and was created after November 13, 2023, [Google requires closed testing](https://support.google.com/googleplay/android-developer/answer/14151465) with at least 12 testers continuously opted in for at least 14 days before applying for production access.
- [ ] Check the release in Console, submit it for review and monitor crashes, ANRs and save failures after rollout. Increment the version code for a replacement bundle after Play accepts an upload.
