# TA Reimburse: standards compliance (v2.8.0)

This page maps the app to the main international standards for mobile app security,
privacy, accessibility and Android quality. Every line names the code that provides the
control. **Status:** ✅ met · 🟡 partly met (reason given) · ➖ not applicable.

Assessed from the source code and automated tests. Not yet done: a penetration test by an
independent tester, and measurement on real phones.

## 1. OWASP MASVS v2 (Mobile Application Security Verification Standard)

| Control | What it asks | Status | How TA Reimburse meets it |
|---|---|---|---|
| MASVS-STORAGE-1 | Sensitive data stored securely | ✅ | Claims, bills and the database live in the app's private storage (Android file-based encryption). Sign-in tokens and passwords are encrypted with AES-256-GCM under an Android Keystore key (`service/SecretStore.kt`). Backups can be encrypted with a password (`service/BackupCrypto.kt`). |
| MASVS-STORAGE-2 | No sensitive data leaks (logs, backups, screenshots) | ✅ | Nothing goes to Google cloud backup or device transfer (`res/xml/data_extraction_rules.xml`, `allowBackup=false`). Release builds write nothing to logcat (`service/CrashLog.kt`, `proguard-rules.pro`), and the private error log holds no claim data. Claims are hidden in Recents, with an option to block screenshots (`service/AppSecurity.kt`). Notifications are private on the lock screen. |
| MASVS-CRYPTO-1 | Strong, current cryptography | ✅ | AES-256-GCM. PBKDF2-HMAC-SHA256 with 600,000 iterations (OWASP 2023 guidance) and a random salt. A 96-bit nonce per chunk, never reused. ECDSA P-256 document signatures (`service/DocSigning.kt`). No home-made algorithms. |
| MASVS-CRYPTO-2 | Keys managed securely | ✅ | Keystore keys never leave secure hardware where the phone has it. The backup key is derived from the password and never stored. |
| MASVS-AUTH-1 | Secure remote authentication | ✅ | Supabase one-time code or e-mail link; the server checks every token (`/auth/v1/user`). **v2.3:** a sign-in link is accepted only for the sign-in this phone requested in the last hour, for the same person (blocks login CSRF; `SupabaseClient.signInWithLink`). |
| MASVS-AUTH-2 | Local authentication done right | ✅ | Optional app lock uses Android's own BiometricPrompt (fingerprint, face or screen lock) after 1 minute away. Screens stay hidden and silent to screen readers until unlocked (`service/AppSecurity.kt`, `MainActivity.kt`). |
| MASVS-AUTH-3 | Extra checks for sensitive operations | ✅ | Restoring a backup and deleting all data need explicit confirmation ("type DELETE"). A protected backup needs its password. |
| MASVS-NETWORK-1 | Secure network traffic | ✅ | HTTPS only. Cleartext is disabled, and only system certificate authorities are trusted (user-installed CAs are not) (`res/xml/network_security_config.xml`). |
| MASVS-NETWORK-2 | Identity pinning where needed | 🟡 | No certificate pinning: the team server address is chosen by each firm, so there is no fixed certificate to pin. The downloaded AI model is checked against a fixed SHA-256 (`service/ai/ModelManager.kt`), so a swapped file is refused. |
| MASVS-PLATFORM-1 | Safe IPC (intents, providers) | ✅ | The FileProvider is not exported and grants per intent. Shared-in files must be `content://` URIs from other apps, at most 200 (`UriPolicy`). PendingIntents are immutable. The deep link is restricted to `tareimburse://auth` and guarded as above. |
| MASVS-PLATFORM-2 | Safe WebViews | ➖ | The app has no WebView. |
| MASVS-PLATFORM-3 | Safe user interface | ✅ | Tapjacking filter on Android 10–11 (12+ blocks untrusted overlays system-wide). Password fields are masked, with no autocorrect or keyboard learning. Recents privacy and the screenshot block are in Settings. |
| MASVS-CODE-1 | Up-to-date platform | ✅ | Target SDK 35 (Android 15), compile SDK 37, minimum SDK 29. |
| MASVS-CODE-2 | Update mechanism | 🟡 | The app isn't on Play, so updates are manual from the official link. Android refuses an update signed by anyone else. **v2.6.1:** the first key was lost, so this version is a separate app with a new key; the owner keeps a copy of it. |
| MASVS-CODE-3 | No known-vulnerable components | ✅ | Dependabot checks libraries and Actions weekly (`.github/dependabot.yml`). CodeQL security-extended scanning runs on push and weekly (`.github/workflows/codeql.yml`). |
| MASVS-CODE-4 | Input validation | ✅ | All bill fields are validated in the app (`Repository.validate`) and again on the server by triggers (`server/supabase-setup.sql`). ZIP restore blocks path traversal and size bombs (`BackupManager`). Imports reject `file://` and the app's own URIs. |
| MASVS-RESILIENCE-1 | Platform integrity | ➖ | No root or emulator blocking. For a personal claims tool this would mostly stop legitimate users; all data is protected by the controls above. |
| MASVS-RESILIENCE-2 | Tamper detection | ✅ | **v2.3:** the app checks its own signing certificate and shows a warning on unofficial copies (`Integrity` in `service/AppSecurity.kt`). |
| MASVS-RESILIENCE-3 | Obfuscation | ➖ | The app is open source on GitHub, so obfuscation would hide nothing. R8 shrinking is on. |
| MASVS-RESILIENCE-4 | Anti-debugging | ➖ | Release builds are not debuggable, and a debuggable copy is reported as unofficial. |
| MASVS-PRIVACY-1 | Minimal data use | ✅ | Bills are read on the phone (ML Kit OCR plus optional on-device AI). No analytics or ads SDKs, and ML Kit telemetry is removed (`AndroidManifest.xml`). |
| MASVS-PRIVACY-2 | No unnecessary identifiers | ✅ | No advertising ID, device ID or location. |
| MASVS-PRIVACY-3 | Transparency | ✅ | Settings → Privacy & security, plus the "Where your data goes" section of the user guide. |
| MASVS-PRIVACY-4 | User control (deletion, export) | ✅ | Back up / export at any time. **v2.3:** "Delete all data on this phone" signs out on the server, then wipes the files, database, settings and Keystore keys. |

## 2. OWASP Mobile Top 10 (2024)

| Risk | Status | Notes |
|---|---|---|
| M1 Improper credential usage | ✅ | Only the public anon key is in the app; RLS on the server decides access. Tokens are Keystore-encrypted. |
| M2 Inadequate supply-chain security | ✅ | Dependabot, CodeQL and a pinned model hash. The release APK is signed and checked by `tools/check-release.sh`. |
| M3 Insecure authentication/authorization | ✅ | Server-side RLS plus v2.2 validation triggers; v2.3 sign-in link guard. |
| M4 Insufficient input/output validation | ✅ | See MASVS-CODE-4. |
| M5 Insecure communication | ✅ | HTTPS only; system CAs only. |
| M6 Inadequate privacy controls | ✅ | See MASVS-PRIVACY. |
| M7 Insufficient binary protections | 🟡 | Tamper warning and R8; obfuscation not used (open source). |
| M8 Security misconfiguration | ✅ | `allowBackup=false`, no exported providers, no cleartext, release not debuggable. |
| M9 Insecure data storage | ✅ | See MASVS-STORAGE. |
| M10 Insufficient cryptography | ✅ | See MASVS-CRYPTO. |

## 3. Android quality and platform requirements

| Requirement | Status | Evidence |
|---|---|---|
| Target API level (Play: API 35 from Aug 2025) | ✅ | `app/build.gradle.kts` |
| 16 KB memory page size (Android 15+ devices) | ✅ | All native libraries are 16 KB-aligned (checked with `zipalign -c -P 16` and `readelf`, LOAD alignment 0x4000). |
| Edge-to-edge display | ✅ | `enableEdgeToEdge()` in `MainActivity.kt` |
| Predictive back gesture | ✅ | `android:enableOnBackInvokedCallback="true"`. Back handling uses `BackHandler` and the v2.2 safe navigation (`ui/NavSafety.kt`). |
| Runtime permissions only when needed | ✅ | Only Internet, network state, notifications and foreground data sync. The camera goes through the system camera app; files go through the system picker. |
| Foreground service type declared | ✅ | `dataSync` for the AI model download. |
| Notification privacy | ✅ | `VISIBILITY_PRIVATE` |
| Process death / restart safety | ✅ | Saved state on screens; queued imports and exports resume (v2.2). |
| Automated tests and CI | ✅ | 158 automated tests and lint on every push (`.github/workflows/android.yml`) |

## 4. Accessibility (WCAG 2.2 AA / Android accessibility guidelines)

| Criterion | Status | Evidence |
|---|---|---|
| Every control has an accessible name (WCAG 4.1.2) | ✅ | Checked by `AccessibilityTest` on the Claims, Claim, Bill, Settings and Lock screens. |
| Touch targets ≥ 48 × 48 dp (WCAG 2.5.8; Android's guideline is stricter) | ✅ | Same test. v2.3 fixed the accent swatches, the "More details" row and the date fields. |
| Text resizing (WCAG 1.4.4) | ✅ | Follows the phone's font size, plus an in-app text size setting (v2.1). |
| Reduced motion (WCAG 2.3.3) | ✅ | Reduce motion setting (v2.1). |
| Colour contrast (WCAG 1.4.3) | ✅ | `ContrastTest` checks 4.5:1 for the app's text and background pairs in every built-in accent, light and dark (v2.7). "My wallpaper" on Android 12+ uses the phone's own colours and isn't covered. |

## 5. Privacy law alignment: India, Digital Personal Data Protection Act 2023

| Principle | How the app supports it |
|---|---|
| Purpose limitation and data minimisation | The app processes only claim data the person enters or scans, on their own phone. |
| Storage limitation and erasure | "Delete all data on this phone"; claims can be deleted at any time. |
| Security safeguards | The controls in sections 1–2. |
| Transfer only by choice | Data leaves the phone only through Share, E-mail, Back up or a team project the person sets up. |

The firm running the team server is responsible for its own notices and records under the Act.
The app gives it the tools.

## How to verify

- Tests: `./gradlew :app:testDebugUnitTest` (includes `V23SecurityTest`, `AccessibilityTest`, `NavTransitionTest`, `TeamSyncTest.unrequestedSignInLinkIsRefused`).
- Release APK checks: `tools/check-release.sh <apk>`, `apksigner verify --print-certs`, `zipalign -c -P 16 -v 4 <apk>`.
- Still open: an independent penetration test (for example against OWASP MASTG test cases), and measured speed and memory on real phones.
