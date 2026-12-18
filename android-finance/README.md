# Kosh: private personal finance for Android

Kosh tracks spending, subscriptions, card bills, UPI payments and investments. It reads your bank alerts and statements by itself, and everything stays encrypted on your phone. There is no server and no analytics.

## What it does

| Area | Features |
|---|---|
| Capture | Gmail/Outlook/Yahoo/Zoho/iCloud via IMAP and an app password (read-only), bank SMS, UPI app notifications (GPay, PhonePe, Paytm, BHIM, CRED), and PDF/CSV statements shared or picked from Files. The same payment seen in SMS and e-mail is stored once. |
| Statements | Password-protected PDFs open by themselves. Save each bank, card or broker's password once in Settings → Banks, cards & brokers. |
| Spending | Auto categories with "apply to all from this merchant" rules, search (merchant, category, tag, note) with totals, tags, "don't count" for one-offs, cash entries, notes, and monthly budgets. Tap a category or merchant in Insights to see its payments. |
| Refund center | Paid for friends or got a partial refund? Link the money you got back to the spend, and only your share counts (as in Fold). |
| Analysis | Spending by category, top merchants, 6-month trend, month vs last month, and "Ways to save" (delivery apps, overlapping OTT, price rises, annual fees, ATM use, small-spend leaks, category spikes). |
| Recurring | Subscriptions, EMIs and auto-debits are detected from payment history, with yearly cost, price-rise alerts and reminders before an auto-debit. |
| Hidden charges | Flags late fees, GST on fees, forex markup, SMS/ATM/annual/processing charges, cash-advance interest and similar. |
| Cards tab | Every card side by side: due or overdue, minimum, unbilled spends this cycle, limit used (warns above 30%), and this cycle's spending by category. Reminders 3 days before the due date. |
| Double charges | Flags the same merchant charging the same amount twice within a day, with how to dispute it (as in CRED). |
| Alerts | Low-balance alert per bank account; renewal and maturity reminders for insurance, FDs and loans. |
| Investments | Mutual funds and demat holdings from CAS (CAMS/KFintech, NSDL/CDSL), broker tradebook CSVs and contract notes. Shows holdings, exited positions, FIFO capital gains (short and long term) by financial year, an indicative tax figure, dividends and XIRR. |
| Prices | Optional daily NAVs from AMFI and NSE prices from Yahoo Finance. Only scheme ISINs and symbols are used; no amounts or holdings are sent. |
| Net worth | Bank balances + portfolio + hand-added FD, RD, PPF, EPF, NPS, gold, property and cash, minus loans and card dues. RD/PPF/EPF/NPS grow by the monthly amount and loans shrink by it; a loan can be left out. Insurance policies are tracked with cover, premium and renewal date. |
| Dashboard | Net worth, this month's spent/earned/saved, upcoming payments, and alerts for hidden or double charges. |

### Ideas taken from other apps (Play Store review)

- From Axio, Walnut, ET Money and mMoney: SMS auto-tracking, bill reminders and budgets.
- From Fold: credit-card e-mail alerts.
- From Kedil and Monavio: statement import.
- From INDmoney and ET Money: spend and investments in one app.
- From Fold: Cards tab, refund center, tags, exclude from totals, manual net-worth entries (FD/RD/PPF/EPF/NPS/loans with "leave out of net worth"), insurance tracker, balance alerts, search totals.
- From CRED: hidden-charge and duplicate-spend detection, per-card "smart statement" breakdown, due reminders, credit limit use.
- Kosh keeps all processing on the phone (like mMoney). It avoids the cloud sync and Account Aggregator data sharing the others use.

## Two builds

Google Play Protect in India blocks any app installed from a browser or file manager if it can read SMS or notifications. So Kosh comes in two builds from the same code:

| Build | Captures | How to install |
|---|---|---|
| **Standard** (`Kosh-test.apk`) | E-mail alerts and statements, imported files, investments, everything else | Open the download link on the phone and install. |
| **Full** (`Kosh-full-adb.apk`) | Standard plus bank SMS and UPI-app notifications | From a computer: turn on USB debugging (Settings → About phone → tap Build number 7 times, then Developer options → USB debugging), connect the phone, and run `adb install -r Kosh-full-adb.apk`. Play Protect doesn't block ADB installs. |

Both use the same app id. Full can be installed over Standard (from the same release) without losing data.

## Set-up (5 minutes, once)

1. **E-mail.** In your Google Account, turn on 2-Step Verification, then go to Security → App passwords and create one. In Kosh, open Settings → Set up e-mail and enter your address and the 16-character password. The first sync reads the last 6 months.
2. **SMS and UPI notifications (Full build).** Settings → turn both on and allow them in Android.
3. **Statement passwords.** Settings → Banks, cards & brokers → Add → pick a preset (HDFC, ICICI, SBI, Axis, Kotak, SBI Card, Amex, Zerodha, Groww, Upstox, CAMS, KFintech, NSDL, CDSL) and enter the PDF password. Under "Other passwords to try", add your PAN in capitals; it opens most CAS files and contract notes.
4. **CAS.** Request a detailed CAS from CAMS or KFintech by e-mail every month. Kosh picks it up from your inbox.

After that, sync runs every hour in the background whenever the phone is online.

## Build

```
./gradlew :app:testStandardDebugUnitTest :app:lintStandardDebug   # tests + lint (CI does the same)
./gradlew :app:assembleStandardRelease :app:assembleFullRelease  # needs keystore.properties, as in TA Reimburse
```

Requirements: JDK 17 and Android SDK 35. Supported devices: Android 10 and later, arm64 or armv7.

## Security

See [docs/STANDARDS.md](docs/STANDARDS.md) for how Kosh meets OWASP MASVS v2, the OWASP Mobile Top 10 (2024), Android core quality guidelines, WCAG 2.2 AA and India's DPDP Act 2023.
