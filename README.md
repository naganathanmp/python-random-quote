# TA Reimburse

**Snap your travel bills. Get a signed, ready-to-submit TA claim.**

TA Reimburse is an Android app that turns a pile of travel bills into a travel allowance (TA)
claim in minutes. It reads each bill on the phone, fills the annexure, checks the bill, and
produces a signed Excel statement and one combined PDF.

I'm an auditor, not a developer. I built this app by "vibe coding": I described the problem in
plain English, and an AI coding assistant wrote the code with me, one round of feedback at a time.

## Download

**[Download TA Reimburse 2, v2.7.1 (APK)](https://github.com/naganathanmp/python-random-quote/raw/claude/travel-reimbursement-android-8t39tm/android-ta-reimbursement/release/TA-Reimburse-2-v2.7.1.apk)**

It needs Android 10 or newer. Open the file on your phone and allow "Install unknown apps" when
Android asks. If you used v2.4.0 or older, keep it installed until you have
[moved your claims](android-ta-reimbursement/README.md) by backup and restore.

## User guide

A visual, step-by-step guide: installing, scanning bills, team claims and common questions.

- **[Read the user guide online](https://naganathanmp.github.io/python-random-quote/android-ta-reimbursement/docs/TA-Reimburse-User-Guide.html)**
- [Download the guide (ZIP, open the HTML file in any browser)](https://github.com/naganathanmp/python-random-quote/raw/master/android-ta-reimbursement/release/TA-Reimburse-User-Guide.zip)

## What it does

| | |
| --- | --- |
| **Capture** | Camera, batch scanning, or upload many photos, PDFs or a ZIP at once |
| **Read** | An AI model and text recognition on the phone read the date, amount, vendor and bill number. Nothing is sent to the cloud. |
| **Fill** | Accounting head picked automatically; remarks written in the house style of past claims |
| **Check** | Flags duplicate, edited or AI-generated bills across all claims |
| **Export** | Excel annexure, one combined PDF and renamed receipts, all digitally signed |
| **Team** | Optional shared claims with invites, sync and chat (Supabase server); optionally keep all your claims there and open them on another phone |
| **Make it yours** | Light or dark mode, accent colours, text size, Indian or international number format, reminders, weekly backup |

## Your data

- Bills are read on the phone. The AI model is downloaded once and then works offline.
- Team sync is off unless you turn it on. When it is on, each member sees only the claims they
  were invited to.
- Backups go only to a folder you choose, and can be encrypted with a password.
- Optional app lock (fingerprint, face or screen lock). Claims are hidden in the recent-apps screen.

Security and accessibility are checked against OWASP MASVS v2, the OWASP Mobile Top 10 and
WCAG 2.2. See the [standards compliance table](android-ta-reimbursement/docs/STANDARDS.md).

## In this repository

| Folder | What's in it |
| --- | --- |
| [`android-ta-reimbursement/`](android-ta-reimbursement/) | The app: source code, tests and [full release notes](android-ta-reimbursement/README.md) |
| [`android-ta-reimbursement/release/`](android-ta-reimbursement/release/) | The installable APK, the user guide ZIP and sample outputs |
| [`android-ta-reimbursement/docs/`](android-ta-reimbursement/docs/) | The user guide as a web page |
| [`android-ta-reimbursement/server/`](android-ta-reimbursement/server/) | Setup script and guide for the team-sync server |
| [`android-ta-reimbursement/powerapps/`](android-ta-reimbursement/powerapps/) | A step-by-step prompt for rebuilding the app in Microsoft Power Apps |

**Built with:** Kotlin, Jetpack Compose, Room, MediaPipe (on-device AI), ML Kit text recognition,
BouncyCastle (signing) and Supabase.

`get-quote.py` and `quotes.txt` are left over from the Python tutorial this repository started as.
