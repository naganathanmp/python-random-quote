# Personal splits: design

**Why.** The team shares costs that are never claimed from a client (dinners, cabs, films). They want to
track who owes whom inside the app and pay each other by UPI in one tap, as in PhonePe. Approved from the
clickable demo on 28 Dec 2026.

**Rules**
- Off by default. A switch in Settings adds a Splits tab, a short tour and a notice. Off hides it and stops its sync; data stays.
- Never part of a claim, an Excel, a PDF or Insights. Separate tables on the phone and on the server.
- Money is whole paise. Every expense satisfies: sum(paid) = sum(shares) = amount.
- Only payments confirmed by the receiver change a balance. If the receiver has no account in the group, the payer's word is final.
- The app never sees a UPI PIN, a bank account or a balance.

**Approaches considered for paying**
1. *Open the person's own UPI app with everything filled in (`upi://pay`)*: chosen. No licence, no fees, no money through us.
2. *Payment gateway*: confirms payments itself, but needs a registered business, charges and KYC, and pays a merchant, not a colleague.
3. *Become a UPI app like PhonePe*: needs a bank and NPCI approval. Not possible for this app.

**Limits of 1.** The PIN is always typed in the UPI app. The app's reply can be missing or faked, so it is a
hint and the receiver confirms. Some UPI apps refuse payments to personal UPI IDs started by another app, so
there are always fallbacks: copy the UPI ID and open the app, a QR code, or recording the payment by hand.

**Server.** `server/splits-setup.sql`: split_groups, split_members, split_entries. Row-level security limits each
group to its members. Triggers re-check sums, stop anyone but the receiver confirming a payment, and stop
anyone but the member changing their own UPI ID (otherwise money could be diverted).

**Conflicts.** Last save wins for an expense; each entry carries its history. A refused save takes the server's copy.
