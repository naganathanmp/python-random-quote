# Kosh: standards compliance (v1.0.0)

This page maps Kosh to the same standards used to assess TA Reimburse: OWASP MASVS v2, OWASP Mobile Top 10 (2024), Android quality, WCAG 2.2 AA and India's DPDP Act 2023. Every line names the code that provides the control.
**Status:** ✅ met · 🟡 partly met (reason given) · ➖ not applicable.

The assessment is based on the source code and unit tests. Not yet done: an independent penetration test and measurement on real phones.

## 1. OWASP MASVS v2

| Control | Status | How Kosh meets it |
|---|---|---|
| MASVS-STORAGE-1: sensitive data stored securely | ✅ | All transactions, holdings and statement data are kept in a **SQLCipher database (AES-256)**. Its 256-bit random key is sealed by an Android Keystore AES-256-GCM key, held in StrongBox where the phone has it (`service/Security.kt` `KeystoreCipher`, `KoshApp.kt`). Statement PDF passwords and the mail app password are Keystore-encrypted (`SecretStore`). Gmail tokens are held by Google Play services, never by Kosh. Statement PDFs are parsed in memory and never written to disk; only their SHA-256 is kept (`DocEntity`). |
| MASVS-STORAGE-2: no leaks via logs, backups or screenshots | ✅ | `allowBackup=false`, and `data_extraction_rules.xml` excludes everything from cloud backup and device transfer. Release builds strip Log calls (`proguard-rules.pro`). The private error log records only exception class names (`AppLog`). Screenshots are blocked and recents previews hidden by default (`WindowSecurity`). A "Hide amounts" mode is available. Reminders are `VISIBILITY_PRIVATE` with a neutral public version (`Reminders`). |
| MASVS-CRYPTO-1: strong, current cryptography | ✅ | SQLCipher 4 defaults (AES-256, HMAC-SHA512 page authentication, PBKDF2-HMAC-SHA512 key derivation), Keystore AES-256-GCM with random IVs, SHA-256 for de-duplication. No home-made cryptography. |
| MASVS-CRYPTO-2: keys managed securely | ✅ | Keystore keys can't be exported. The backup key comes from the user's password (at least 10 characters) and is never stored. "Delete all" destroys the Keystore key too (`Backup.wipe`). |
| MASVS-AUTH-1: secure remote authentication | ✅ | Gmail: Google sign-in (Play services `AuthorizationClient`) with only the `gmail.readonly` scope, the least privilege that reads mail; no client secret or ID ships in the app (Google matches package + signing SHA-1). Other providers: IMAPS with an app password and server identity checking, inbox opened **read-only**. Kosh can't send, move or delete mail and has no server of its own (`service/Gmail.kt`, `service/Ingest.kt`). |
| MASVS-AUTH-2: local authentication | ✅ | App lock is **on by default**: BiometricPrompt (strong biometric or screen lock) after 60 s away. Content is hidden from screen readers while locked (`AppLock`, `MainActivity`). |
| MASVS-AUTH-3: step-up for sensitive actions | ✅ | Restore needs the backup password. Delete all needs "DELETE" typed. Saved passwords are never shown again. |
| MASVS-NETWORK-1: secure traffic | ✅ | HTTPS/IMAPS only. Cleartext is disabled and only system CAs are trusted (`network_security_config.xml`). |
| MASVS-NETWORK-2: pinning | 🟡 | No pinning: the user chooses the mail host, and the price sources rotate certificates. Price data is public and non-sensitive. |
| MASVS-PLATFORM-1: safe IPC | ✅ | The SMS receiver needs `BROADCAST_SMS`, so only the system can call it. The notification listener needs `BIND_NOTIFICATION_LISTENER_SERVICE` and reads only an allow-list of UPI apps. Shared files must be `content://` URIs from other apps (at most 20, 15 MB each). There are no exported providers, and PendingIntents are immutable. |
| MASVS-PLATFORM-2: safe WebViews | ➖ | Kosh has no WebView. HTML e-mails are reduced to plain text and never rendered. |
| MASVS-PLATFORM-3: safe UI | ✅ | Password fields are masked, with no autocorrect or keyboard learning (`SecretField`). Tapjacking filter on Android 10–11. Screenshots are blocked by default. |
| MASVS-CODE-1: current platform | ✅ | Target and compile SDK 35; minimum SDK 29. |
| MASVS-CODE-2: updates | 🟡 | Sideloaded, so updates are manual from the official link. Android refuses an update signed by anyone else. |
| MASVS-CODE-3: no vulnerable components | ✅ | Dependabot (`/android-finance`) and CodeQL security-extended (`.github/workflows/codeql.yml`). |
| MASVS-CODE-4: input validation | ✅ | Parsers treat every message and file as untrusted: dates outside a sane window are rejected, rows that don't add up are dropped, files are capped at 15 MB and alert bodies at 1,500 characters (`core/`, `service/Ingest.kt`). All SQL is parameterised through Room. CSV export guards against formula injection. |
| MASVS-RESILIENCE-1: platform integrity | ➖ | No root blocking, which would mostly stop legitimate users. Data stays encrypted under the Keystore key. |
| MASVS-RESILIENCE-2: tamper detection | ✅ | The app checks its own signing certificate and warns on unofficial copies (`Integrity`, Settings). |
| MASVS-RESILIENCE-3/4: obfuscation, anti-debugging | ➖ | Open source; R8 shrinking is on, and release builds are not debuggable. |
| MASVS-PRIVACY-1: minimal data | ✅ | Only finance senders are read: SMS from bank sender IDs, and e-mail from configured institutions or with a finance subject. No analytics, ads or crash SDKs. |
| MASVS-PRIVACY-2: no identifiers | ✅ | No advertising ID, device ID, location or contacts. |
| MASVS-PRIVACY-3: transparency | ✅ | Settings → "Where your data goes", and a plain note under every source toggle. |
| MASVS-PRIVACY-4: user control | ✅ | Each source can be turned on or off separately. Encrypted backup, CSV export, and "Delete all data on this phone". |

## 2. OWASP Mobile Top 10 (2024)

| Risk | Status | Notes |
|---|---|---|
| M1 Improper credential usage | ✅ | No keys in the app; the release signing key lives only in a CI secret. The mail app password is Keystore-encrypted and sent only to the user's IMAPS host. |
| M2 Supply chain | ✅ | Dependabot and CodeQL. Libraries come from Google and Maven Central only. |
| M3 Insecure authentication | ✅ | No backend. Local biometric lock on by default. |
| M4 Input/output validation | ✅ | See MASVS-CODE-4. |
| M5 Insecure communication | ✅ | TLS only; system CAs only. |
| M6 Privacy controls | ✅ | See MASVS-PRIVACY. |
| M7 Binary protections | 🟡 | Tamper warning and R8; no obfuscation. |
| M8 Misconfiguration | ✅ | `allowBackup=false`, no cleartext, permission-protected components. |
| M9 Insecure data storage | ✅ | SQLCipher + Keystore. |
| M10 Insufficient cryptography | ✅ | See MASVS-CRYPTO. |

## 3. Android quality

| Requirement | Status | Evidence |
|---|---|---|
| Target API 35 | ✅ | `app/build.gradle.kts` |
| 16 KB page size | ✅ | SQLCipher 4.6.1 native libraries are 16 KB-aligned (LOAD align 0x4000). No other native code. |
| Edge-to-edge and predictive back | ✅ | `enableEdgeToEdge()`, `enableOnBackInvokedCallback`, `BackHandler` |
| Permissions asked only when needed | ✅ | SMS, notification access and POST_NOTIFICATIONS are requested only when the user turns on that feature. |
| Background work | ✅ | WorkManager hourly sync, only when the network is available. No foreground service. |
| Tests and CI | ✅ | Parser, categoriser, recurring-payment, duplicate-charge, card-cycle, net-worth, gains and XIRR tests, plus lint, on every push (`.github/workflows/kosh.yml`). |
| Updates keep data | ✅ | Room schemas are committed (`app/schemas`) and each version step has a tested migration (`MigrationTest`). |
| Play Protect / Play SMS policy | ✅ | The Standard build declares no SMS or notification-listener access, so it installs from a link and fits Play policy. SMS and UPI capture live only in the Full flavour (`src/full/AndroidManifest.xml`), installed over ADB. |

## 4. Accessibility (WCAG 2.2 AA)

| Criterion | Status | Evidence |
|---|---|---|
| Accessible names (4.1.2) | ✅ | Icon buttons are labelled. Charts expose a spoken summary (`Donut`, `MonthBars` in `ui/Theme.kt`). Section titles are headings. |
| Touch targets ≥ 48 dp (2.5.8) | ✅ | Rows have a minimum height of 56 dp, and each switch row is toggleable as a whole. |
| Not by colour alone (1.4.1) | ✅ | Gains and losses carry a +/− sign as well as colour. Categories have icons. |
| Contrast (1.4.3) | ✅ | Slate/blue palette from UI UX Pro Max: #F1F5F9 on #0F172A gives about 15:1, muted #94A3B8 on #192134 about 6:1. |
| Text resizing (1.4.4) | ✅ | Material type scale in sp; follows the system font size. |
| Reduced motion (2.3.3) | ✅ | Reduce motion setting turns off chart animations. |

## 5. DPDP Act 2023 (India)

| Principle | How Kosh supports it |
|---|---|
| Purpose limitation and minimisation | Only finance messages are read, only for the user's own tracking, on the user's own phone. |
| Storage limitation and erasure | Delete any transaction, or delete everything (which also destroys the key). |
| Security safeguards | Sections 1–2. |
| No transfer | Nothing leaves the phone except reads from the user's own mailbox and public price lookups by symbol. |

## Self-score

Excluding the four ➖ rows leaves 20 applicable MASVS controls: 18 ✅ and 2 🟡. Scoring ✅ as 1 and 🟡 as 0.5 gives 19/20 = **95%**.

## How to verify

- `./gradlew :app:testDebugUnitTest :app:lintDebug`
- Release APK: `apksigner verify --print-certs`, `zipalign -c -P 16 -v 4 <apk>`
- Still open: an independent penetration test (OWASP MASTG) and parser accuracy on real statements from each bank.
