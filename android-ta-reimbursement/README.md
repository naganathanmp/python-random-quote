# TA Reimburse – Android app for travel reimbursement (TA) claims

Snap or upload your bills, review what the app reads from them, and get a submission-ready
**TA statement in Excel (PKF format)**, **one combined PDF of all invoices & supporting
documents**, and a **ZIP of receipts renamed `DDth Mon YYYY_Amount` and sorted by accounting head**.
Bills are read on the phone (text recognition + an optional open-source AI model running on the
phone). Internet is used only to download that AI model once and, if you turn it on, to share a
project with your team through your firm's own server.

**Install:** [download TA Reimburse 2, v2.8.0](release/TA-Reimburse-2-v2.8.0.apk), open it on your phone and allow
"Install unknown apps" when Android asks. Android 10 or newer.

**Already on TA Reimburse 2 (v2.6.1 or later)?** Install v2.8.0 over it; your claims stay.

**Used v2.4.0 or older?** TA Reimburse 2 installs beside it as a separate app, because the old signing key was lost and Android
refuses an update signed with another key. Don't uninstall the old app yet: back up there (Settings → Back up all data),
restore in TA Reimburse 2 (Settings → Restore from backup), compare, then remove the old app.

**New here?** Start with the 14-page [quick guide (PDF)](docs/TA-Reimburse-Quick-Guide.pdf): install steps and your first claim, made for reading on a phone.

## What's new in 2.8.0 - clearer Personal splits

Claims are unchanged. Personal splits stay apart from claims and are still off until you switch them on.

- **Balances first:** the overview shows what you owe or get from each person across all groups. A group opens with your balance, who owes whom, and the Pay button.
- **Expense page:** tap an expense for who paid, each person's share, note, photo, comments and edit history.
- **Every way to split in view, with a line explaining each:** equally, amounts, percent, shares, and the new **Adjust** (split equally, plus something extra for one person). The result for you shows before you save.
- **Foreign bills:** enter the currency, amount and rate you were charged. Balances stay in rupees.
- **Bill photo and comments** on an expense. Photos are made smaller, lose hidden details such as location, and are part of the full backup.
- **Record payment:** write down money already paid between any two people. It says plainly that it doesn't send money; paying by UPI stays a separate button.
- **Trends:** spending by month, category and person.
- **Group settings:** rename, people and invitations, Fewer payments, delete.
- **Sharing status in plain words:** "Only on this phone" says why and what to do; shared groups show when they were last up to date or what is waiting to be sent.
- **Server:** to share groups, run [`server/splits-setup.sql`](server/splits-setup.sql) once. It now also covers comments and photos, and can be run again over the 2.6 version. Everyone in a shared group should have 2.8.

## What's new in 2.7.1 - see who added what

- **Excel:** the Annexure's last column, "Bill uploaded by", names the person who added each bill. It stays last on claims split by client.
- **Claim screen:** a "Team member" button lists one person's bills with their number and sub-total, and works together with "to review". It appears once two people have added bills.
- **Insights:** "Spend by team member" shows amount, share and number of bills per person, across claims and for the chosen period.
- **Fix:** own-vehicle and no-bill entries now record who made them. Before, a team member could not edit their own.
- Installs over 2.6.1. No server change. Includes the new look of 2.7.0, below.

## What's new in 2.7.0 - a new look

_Released as part of 2.7.1._

Built on Google's current Material 3 Expressive design, with the open-source
[UI UX Pro Max](https://github.com/nextlevelbuilder/ui-ux-pro-max-skill) design guide (MIT) as the reference.

- **One clear amount per screen:** a summary card on top, then grouped cards. Every button keeps its name, so nothing has to be relearned.
- **Scan stays within reach:** beside "Generate TA statement" at the bottom of a claim. It no longer floats over the bill amounts.
- **Forms in sections:** Assignment, Travel dates, Money, Travellers. Bills waiting for your check are amber.
- **Submitted claims show their progress:** Sent, Approval, Money back, with one main next step.
- **New default colours, navy and gold,** and IBM Plex Sans, whose digits line up in lists. Yellow and the other accents are still in Settings → Appearance; if you had yellow, pick it once more.
- **Readable everywhere:** a test checks 4.5:1 text contrast for every accent in light and dark. Reduce motion makes every change instant.

Font: IBM Plex Sans, SIL Open Font License 1.1 ([licence](docs/licenses/IBM-Plex-Sans-OFL.txt)).

## What's new in 2.6.1 - a separate app, with a new signing key

- Installs as **TA Reimburse 2** beside the older app, and takes over its claims from a backup file.
- After a move, the app asks for the weekly backup folder again. It used to show weekly backup as on although it couldn't write to the old folder.
- Everything from 2.5.0 and 2.6.0 below.

## What's new in 2.6.0 - Personal splits, with one-tap UPI

**Share personal expenses with your team, apart from client claims.** Off by default: Settings →
Optional features → **Personal splits**. It adds a Splits tab, a short tour and a notice that it is on.
Nothing in it ever goes into a claim, the Excel or the PDF.

- **Groups and expenses:** one or several payers; split equally, by amount, by percentage or by shares; categories, notes, history, and "Bring back" for deleted expenses.
- **Who owes whom:** with "Fewer payments", which combines debts so fewer people have to pay.
- **Pay in one tap:** "Pay ₹450.50 with PhonePe" opens your UPI app (PhonePe, Google Pay, Paytm, BHIM…) with the person and amount filled in. You enter the PIN there; TA Reimburse never sees it.
- **If the UPI app refuses:** nothing is recorded, and you can copy the UPI ID, pay from inside the UPI app, or record cash. Some UPI apps don't allow payments to a personal UPI ID that start in another app.
- **Ask for money:** a request appears in the other person's app with a Pay button, or goes out by WhatsApp/SMS with a QR code.
- **Received / Not received:** when the receiver uses the app too, the balance changes only after they confirm. The server enforces this, and nobody else can change a joined member's UPI ID.
- **Same balances on every phone:** needs Team sharing and one extra server script, [`server/splits-setup.sql`](server/splits-setup.sql). Without it, groups stay on your phone.

## What's new in 2.5.0 - scan once, review what's left

- **Fixed: the camera stayed open after a photo.** Batch scanning, which reopens the camera for the next bill,
  was on for everyone. It is now off unless you switch it on in Settings → Numbers & defaults.
- **"3 to review" button at the top of a claim:** shows how many bills still need your check. Tap it to
  list only those bills; tap "Show all" to go back.

## What's new in 2.4.0 - the whole team's bills, on every phone

**Fixed: teammates' bill files could stay behind.** If a bill was deleted before another phone had
seen it, that phone stopped at the deleted bill's file and never fetched any later file, so the
owner's statement contained only their own supporting documents. Now:
- One deleted, missing or failed file never holds up the others; it is retried on its own.
- A bill or file the server refuses is kept on the phone, retried, and the reason is shown. Before, it was silently given up.
- Each phone regularly compares its list of bills and files with the server and repairs differences, so files that got stuck in earlier versions arrive after the update. **Every team member should install 2.4.**
- Before a statement is made, the app fetches the team's latest bills, and says if any file is still missing.
- Merged bills keep their files on every phone, and sending an invitation again no longer disconnects someone who already joined.
- Uploads finish in the background if the app is closed right after a change.

**New: save all my claims on the server** (Settings > Team sharing, off by default). Sign in with the
same e-mail or mobile on another phone and all your claims and bills appear there. Claims you don't
share are visible only to you and the server's admin.

## What's new in 2.3.0 - built to international security standards

Checked against OWASP MASVS v2, the OWASP Mobile Top 10 (2024), Android's quality requirements and
WCAG 2.2. The full control-by-control mapping is in [docs/STANDARDS.md](docs/STANDARDS.md).

**Privacy & security (new section in Settings)**
- **App lock:** fingerprint, face or the phone's screen lock when the app opens and after 1 minute away. Android does the check; the app never sees it.
- **Hide claims in recent apps** (on by default, Android 13+), plus an option to **block screenshots** and screen recording.
- **Backup password:** manual and weekly backups can be encrypted (AES-256-GCM; key from your password with PBKDF2, 600,000 rounds). A changed, re-ordered or cut-off backup file is detected and refused.
- **Delete all data on this phone:** signs out on the team server, then removes every claim, bill, setting and key.
- **Official-copy check:** the app checks its own signature and warns if the copy wasn't signed by the publisher (useful because the app is installed from a link, not the Play Store).

**Security fixes**
- **Sign-in links:** a link is now accepted only for the sign-in this phone asked for in the last hour, and only for the same person. Before, another app or web page could open the app's link with someone else's sign-in and quietly switch the team account.
- **System log:** release builds no longer write anything to it (logcat).
- **Tapjacking:** taps passing through another app's overlay are ignored on Android 10 and 11 (newer versions block this themselves).

**Accessibility**
- Every control on the main screens now has a name a screen reader can say, and a touch area of at least 48 dp. Fixed: date fields, accent colours, the "More details" row, the bill thumbnail and the Scan / New claim buttons. An automated test keeps it that way.

**Android platform**
- Predictive back gesture enabled. Native libraries confirmed 16 KB-page compatible for Android 15 phones.

**Checks on every push**
- CodeQL security scanning (weekly too) and Dependabot library updates, in addition to the tests and lint.
- 123 automated tests (11 new: encrypted backups, app lock, official-copy check, sign-in link guard, accessibility).

## What's new in 2.2.0 - faster, safer, steadier (from the technical assessment)

**Smoother screens**
- A double tap on a claim or button opens the screen once, not twice.
- Pressing Back twice quickly goes back one screen, never two, and never leaves a blank page.
- Swiping to the next bill, or merging two bills, replaces the bill screen instead of piling screens up, so one Back returns to the claim.
- Back from Insights, Archive or Settings returns to Claims instead of closing the app, and each tab keeps its scroll position.
- Editing your profile no longer resets the open screens.
- A screen that is closing can no longer react to a data change and close the screen that replaced it.

**Faster with years of bills**
- The duplicate check compares a bill only with likely matches (same amount, same file or same bill number) through database indexes, instead of every bill ever saved.
- Insights and reminders read small summaries instead of whole bills.

**Nothing lost if the app is closed**
- Imports and claim generation are queued on the phone and pick up where they stopped the next time the app starts.
- Each bill, its details and its file are saved together in one step.

**Backups**
- A slim strip under your claims reminds you to choose a backup folder, or says when the last backup is more than 8 days old. "Back up now" runs it at once; the cross hides it for 3 days.

**Team claims**
- If two people change the same bill at the same moment, the first change is kept, and the second phone shows a note listing what differed, instead of one change silently overwriting the other.
- Large claims sync completely, even when many bills share the same timestamp.
- The server now checks amounts, dates, heads and text lengths itself, so a bill sent around the app is still checked. **Re-run `server/supabase-setup.sql` once in Supabase** to turn these checks on. The app still works with the old server until you do.

**Error reports**
- Problems that the app recovers from quietly are now written to a small log on the phone (no claim data), included in Settings → Send error report.

**Under the hood**
- Database version 5 (four new indexes, two new columns), upgraded automatically.
- 114 automated tests (9 new: screen transitions, database upgrade, resumed imports, backup reminder, sync conflicts) and lint run on every push via GitHub Actions.

## What's new in 2.1.0 - make the app yours

- **Appearance (Settings):** Light / Dark / System theme; accent colour (signal yellow, saffron,
  teal, blue, violet, or your wallpaper's colours on Android 12+); text size inside the app;
  Reduce motion (instant screens). New wayfinding look: paper-white / graphite with signal yellow.
- **Numbers & defaults:** Indian (₹1,23,456) or international (₹123,456) grouping and paise on/off,
  applied on screens, in the PDF and in the Excel statement; default currency for new claims; home
  city (shown as the route code; a claim in your home city gets a policy reminder).
- **Claims as a departure board:** route codes like BLR→HOS, search by client, place or claim no.,
  and filters (Open, To review, Awaiting payment, Team).
- **Scan button** on every open claim. The camera closes after each photo; with **batch scanning** on
  (Settings, off by default since 2.5) it reopens until you press Back, and adds all the photos at once.
- **Swipe between bills** while reviewing ("Bill 4 of 12"); a "Found on the bill" box shows the
  exact lines where the amount and date were read.
- **Reminders:** a daily notification for claims not submitted 7 days after the trip and bills
  still to review.
- **Automatic weekly backup** to a folder you choose (phone or Google Drive), keeping the last 4.

## What's new in 2.0.4

- Fixed: deleting a bill on a team (shared) claim froze the screen. The screen now goes back as
  soon as you confirm, and the delete finishes in the background.
- Faster feel: screen changes are a 90 ms fade instead of Android's default 700 ms animation; the
  team-sync check on a claim runs only when you are signed in to Team sharing.

## What's new in 2.0.3

- **Remarks written the way your past annexures are** (learned from 710 remarks in earlier TA
  statements): "Rapido Bike from 148 Halasuru to Bommasandra", "Uber Go from A to B (toll incl.)",
  "Dinner - Hotel Mangalam ( Hosur )", "Lunch at Shrinidhi Upchar, Bommasandra",
  "NHAI Electronic City Toll (two-wheeler) - Bangalore", and exceptions explained, e.g. "Lunch - food
  bill not provided, hence attached payment receipt (PhonePe UPI)". The meal comes from the time on
  the bill; the place from the claim. Changing the head rewrites the remark in that head's style
  (unless you wrote your own). Mode of travel is short: Cab / Auto / Bike / Metro / Food / NA.
- **Accounting head filled in automatically** from the suggestion (you still confirm each bill).
- **Upload many files at once**: "Upload files" → *Photos & screenshots* opens the photo picker with
  tick boxes; *Files, PDFs or ZIP* opens the file picker (long-press to select several). One file
  that can't be read no longer stops the rest. Picking several files on a bill asks whether they are
  separate bills or documents for that bill.

## What's new in 2.0.2

- **Fixed: "The AI model could not be loaded"** in the 2.0.0/2.0.1 release builds. The release
  shrinker (R8) had removed MediaPipe settings fields that are looked up by name at run time; it had
  also removed the signature algorithms, so 2.0.x release outputs were silently left unsigned. Both
  are now kept, and `tools/check-release.sh` checks every release APK for them.
- Bills where the AI couldn't start are retried automatically after updating; the bill shows a plain
  message instead of technical text (details go to Settings → Error report).
- Sign in to Team sharing from the e-mail link (tap it, or paste it in Settings → Team sharing).

## What's new in 2.0.0

- **On-device AI bill reader** – an open-source model (Qwen 2.5 by Alibaba, Apache-2.0; optional
  Gemma 3n for 8 GB phones) runs *on the phone* with Google MediaPipe and reads each bill a second
  time after the text scan: amount, date, vendor, nature, accounting head and a short remark. The
  app picks the model for the phone's memory (Settings → On-device AI; one-time 0.5–1.6 GB download,
  Wi-Fi only by default, checksum-verified). Code checks every AI answer against the bill text – an
  amount or date that is not printed on the bill is rejected – and you still confirm every bill.
  The AI never overwrites what you typed. Test set: dates & amounts 28/32 with rules alone → 32/32.
- **Date from the file** – when no date is printed, the photo's capture date / PDF creation date is
  used and marked "please check".
- **Trust check** on every uploaded file (bills and supporting documents): reads EXIF/XMP/IPTC,
  C2PA Content Credentials, PNG text chunks, PDF producer/creator/dates/revisions and Office
  properties. AI-generated files (AI tool names, `DigitalSourceType = trainedAlgorithmicMedia`,
  image-generator settings) are **blocked**; photo editors, online invoice generators, PDFs edited
  after creation, photos taken before the bill date and invalid GSTIN check digits must be
  **confirmed with a reason**.
- **Duplicate bills across all claims** – same file (SHA-256), same-looking photo (perceptual hash),
  same vendor + bill no., or same date + amount + vendor, in this or any earlier claim. Strong
  matches must be explained before generating.
- **One remarks field** – the extra "Remarks (shown in Annexure)" and "Paid by" fields are gone; the
  single mandatory remarks appears in the Annexure, the PDF index and on top of every bill page.
  Vendor and bill no. moved under "More details". Old extra remarks were merged automatically.
- **Declaration & authenticity** on the Excel annexure and as the last PDF page: who prepared the
  claim, that every bill was confirmed by a person, whether the on-device AI helped read bills, and
  flagged bills that were kept with their reasons.
- **Digital signatures** – the combined PDF carries an embedded signature (PAdES/PKCS#7; Adobe
  Reader shows it in the Signature panel) and the Excel gets a detached `.xlsx.p7s` signature. The key
  lives in the phone's Android Keystore; the certificate names the person. **Settings → Verify a
  document** checks any PDF or Excel + `.p7s`.
- **Team projects** – share a claim with co-travellers by e-mail or mobile number; everyone adds
  their own bills (photos included) from their phone and sees the team's spend; **team chat** per
  project with "Discuss this bill". Uses your firm's own Supabase project — set-up in
  [`server/README.md`](server/README.md). Only the owner edits claim details and generates/submits;
  members edit only their own bills (enforced by the server's row-level security).

## What's new in 1.3.0

- **E-mail fixed** – the app now finds the installed mail apps itself and opens one directly
  (Gmail, Outlook…) with To / CC / subject / summary and all files attached (proper read grants for
  Android 10+). If the phone has no mail app the E-mail button is hidden; Share and Download remain.
- **Security hardening** (see below) and **crash-proofing**: guarded system pickers, tolerant
  share-intent parsing, robust state restore on rotation, local error report in Settings.

## What's new in 1.2.0

- **Better reading of unclear bills (still 100% on-device)** – small images are upscaled, the
  right orientation is found, and each photo is read three ways (original, shadow-removed
  high-contrast, sharpened black & white). Text boxes are rebuilt into printed rows so
  "Grand Total … 830.00" stays together, common misreads are corrected (O→0, l→1, ₹ read as
  % or Z, split decimals) and the readings vote: a value is marked confident only when the
  readings agree, otherwise the field shows "Please verify".
- **Budget per TA claim** – optional approved budget asked when creating the claim; budget vs
  actual bar (used %, remaining / over), forecast at the current pace, budget chip on the claims
  list, warning before submission when over budget, and a *Budget vs actual* section in Insights.
- **Daily spend limit** (optional) – for the whole team or per traveller (using each person's
  share); days over the limit are listed on the claim and before submission.
- **PDF header shows the mandatory Remarks** (plus mode of travel) above every invoice, and the
  index lists remarks instead of vendor.

## What's new in 1.1.0

- **Excel in the firm's TRAVEL CLAIM template format** – sheets `TA CON-SHEET ` and
  `Annexure-Breakup daywise`: client name, client location, nature of audit, team members,
  audit start/end dates, total mandays, tickets booked by (onward/return), accounting numbers
  (6535 Air Fare … 6595 Car Parking) with the template's exact head names and
  `SUMIF('Annexure-Breakup daywise'!B:B, …)` totals, restricted heads greyed, advance,
  balance to repay / receive, submission date, signature; annexure columns Date · Nature of
  Expenditure · Amount · Sup Bills Y/N · Remarks (mandatory) · Mode of travel (mandatory) ·
  Team members name · File Name, total, comments, mandatory-field notes and head guidance.
- **All travellers on one claim** – add co-travellers; each bill records every person's share
  (equal by default, editable) → "Team members name" column + a *Team member-wise* sheet.
- **Billing split across client entities** (optional) – auto (balanced or by %, invoices never
  split, bills can be fixed to an entity) or manual; consolidated statement with a split table
  plus a separate statement & PDF per entity (advance pro-rated); ZIP has a folder per entity.
- **Foreign currency** – INR default; per-bill currency, amount and exchange rate (remembered per
  claim, auto-detected on receipts) → INR, shown as `ROUND(amount*rate,2)` with the conversion in
  the remarks.
- **Own vehicle (mileage)** entries – km × rate + toll, written as `=(134*7.5)+100` like the
  template, Sup Bills = N; default rate per km in Settings.
- **Mode of travel** suggested per bill (Car - Taxi, Auto, Metro, Bus, Food, Laundry…), mandatory
  remarks pre-filled (e.g. "Meal - Hotel Mangalam").

## Workflow

1. **First launch** – enter your name, employee code, designation, department, base location,
   organisation (statement heading) and the approver/accounts e-mail (pre-filled when e-mailing).
2. **New TA claim** – one claim per project assignment: project name, client, project/engagement
   code, place(s) of visit, purpose, travel period, advance received.
3. **Add bills**
   - **Scan bill** with the camera; after each capture you can add a *supporting* photo
     (payment screenshot, boarding pass…) or scan the next bill.
   - **Upload files** – pick many at once: photos (JPG/PNG/HEIC/WebP), PDFs, screenshots,
     text/HTML/e-mail files, Word/Excel/PowerPoint documents, videos (a frame is used) or
     **ZIP archives** (nested ZIPs are expanded; OS junk files are skipped).
   - You can also *Share* files to the app from Gallery, Files or Gmail.
4. **Review** each bill – the app pre-fills date, amount, vendor and bill number using on-device
   text recognition, detects the *nature of expense* and **suggests an accounting head**, but
   **always asks you to choose/confirm the head** (e.g. food bills: *Boarding (Stay & Food)* vs
   *Expenses during travel*). Possible duplicates (same date & amount) are flagged with a one-tap
   *Merge* to keep the extra copy as a supporting document. Documents can be moved between
   expenses, marked as main invoice, or removed. Expenses without a bill are marked self-declared.
5. **Generate TA statement** – blocking issues (missing amount/date/head, unreviewed bills) must be
   fixed; warnings (date outside travel period, duplicates, policy limits, fractional amounts,
   no bill) are shown for a final check. Outputs:
   - `TA Statement_<claim>.xlsx` – in the firm's TRAVEL CLAIM template format (see above); for
     split claims also `TA Statement_<claim>_<entity code>.xlsx` per client entity.
   - `Invoices & Supporting_<claim>.pdf` – cover page with claim summary and an index of bills with
     page numbers, then every invoice/supporting page with a header strip (S.No · date · head · amount).
   - `Receipts_<claim>.zip` – category sub-folders with files renamed `15th Mar 2026_500.jpg`
     (`(1)`, `(2)` added when date & amount clash), plus the Excel and PDF.
   - **Download** (to `Downloads/TA Reimbursement/<claim no>`), **E-mail** (approver pre-filled,
     summary in the body, all three files attached) or **Share**.
6. **Mark completed & archive** – the claim becomes read-only in the **Archive** with its outputs.
   Track **Approved**, **Reimbursed** (amount & date) or **Rejected**; **Reopen** to correct and
   resubmit. Every step is recorded in the claim's history timeline.
7. **Insights** dashboard (All time / This year / Last 12 months / This FY): claimed, reimbursed,
   pending, average per claim and per travel day, settlement time, monthly trend, spend by head,
   high/unusual expenses, repeated & top vendors, per-project totals, claim timeline and
   auto-generated highlights (e.g. category trends, overdue claims).
8. **Settings** – profile, optional per-bill policy limits per head, full **backup/restore** to a
   single ZIP, privacy note.

## Security

- Network: HTTPS only (cleartext disabled, system CAs only). Used for the AI model download from
  huggingface.co (redirects must stay HTTPS; a Hugging Face token is only ever sent to
  huggingface.co) and for the team server you configure. ML Kit's usage-statistics upload has no
  backend (removed from the manifest). Android cloud backup and device-to-device transfer disabled;
  release build not debuggable, R8-shrunk, v2-signed.
- Team server: only the public anon key is on the phone (the `service_role` key is refused);
  row-level security limits every row and file to project members (tested on PostgreSQL with
  owner/member/stranger/anon roles); sign-in by one-time code; session and Hugging Face tokens are
  encrypted with an Android Keystore AES-256-GCM key.
- Signing key: EC P-256 in the Android Keystore, never exported.
- Only one exported activity (launcher + Share-to). Incoming shares accept `content://` URIs from
  other apps only — never `file://` or this app's own FileProvider (blocks "confused deputy" attempts
  to import the app's private database or other claims).
- FileProvider is not exported and exposes only `files/trips/` (claim bills & outputs),
  `files/crash/` and `cache/camera/`; access is per-intent and read-only.
- Untrusted file names are sanitised (extensions alphanumeric, ≤ 5 chars); per-file 200 MB and
  per-ZIP 500 MB / 500-entry limits; ZIP-slip and nested-ZIP depth protection.
- Backup restore accepts only the expected entries, checks size, SQLite integrity and schema version
  before touching anything, and rolls back automatically if the restore fails.
- Excel cells written from receipt text are always plain strings (no formula injection); PDF and XML
  text is escaped.
- Error report (Settings) contains only the stack trace and app/OS version — no claim data.

## Privacy

- Bill reading is on the phone: ML Kit text recognition (bundled model) and the open-source AI model
  (MediaPipe LLM inference, text only, offline). No AI service or cloud reads your bills.
- Claims you don't share never leave the phone except when you Download, E-mail, Share or Back up.
  Shared (team) projects are stored in **your firm's** Supabase project only.

## Build & test

```bash
cd android-ta-reimbursement
./gradlew :app:testDebugUnitTest   # 101 JVM + Robolectric tests (parser, AI prompt/validation eval, trust check, duplicates, signatures verified with pdfsig/openssl, two-phone team sync, Excel template, PDF, split, currency, travellers, OCR, budget, migrations 1→4, security, rotation/crash resilience, workflows, UI)
./gradlew :app:lintRelease
./gradlew :app:assembleRelease     # needs keystore.properties (not committed) or falls back to debug signing
tools/check-release.sh app/build/outputs/apk/release/app-release.apk   # must print RELEASE CHECK PASSED
```

Project layout: `core/` (pure Kotlin: receipt parser, `ai/` prompt + validation, `trust/` metadata &
duplicates, `sign/` PDF/CMS signatures, XLSX writer + PKF workbook, PDF writer, insights), `data/`
(Room), `service/` (import, OCR, `ai/` model manager + MediaPipe engine, `sync/` Supabase client +
sync engine, export, signing, sharing, backup), `ui/` (Jetpack Compose screens), `server/` (Supabase
SQL + set-up guide).
