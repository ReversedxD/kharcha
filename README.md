# Kharcha

A private expense tracker for Android (10 or newer). It logs payments by reading the alerts that banks and UPI apps already send, and shows what was really spent.

Everything stays on the phone. There is no server, account or analytics. The only connection the app makes is from the phone to Gmail, and only if you connect it.

![Patterns: repeating payments, regulars and one-offs](drafts/patterns-light.png)

![Your cards: bills and spending per card](drafts/by-card-light.png)

*Everything in these pictures is made up.*

## Feedback

This is a personal project, still being built. Ideas for features, gaps and bugs are welcome: open an [issue](https://github.com/ReversedxD/kharcha/issues). [LATER.md](LATER.md) lists what is already planned.

Please don't paste real bank messages into an issue, because issues are public. Change the names, numbers and amounts first.

## What it does

- Reads bank texts, app notifications and bank emails, and merges alerts about the same payment into one. Cash is added by hand.
- Leaves out card bill payments, transfers between your own accounts, refunds and money paid for others, so totals show actual spending.
- Shows spending by category and card, repeating and one-off payments, and each card's bill.
- Optionally opens the locked card statements in Gmail to get the exact bill, fees and EMI interest. You type each statement password on the phone.
- Links every figure to the text or email behind it.

Reads HDFC, ICICI, SBI, Axis, Kotak, slice and Scapia/Federal alerts, among others. Fees are read from HDFC, ICICI, SBI and slice statements.

## Set up on the phone

Open **Settings** in the app.

1. **Bank texts.** Allow SMS. The last year is imported.
2. **App notifications.** If Android calls the setting restricted, tap **Open app info**, then the three dots at the top right, then **Allow restricted settings**, and try again.
3. **Gmail.** Turn on 2-Step Verification for the Google account, tap **Create an app password**, and enter the 16 letters in the app. It can be cancelled at any time from the Google account.
4. **Card statements** (optional). Turn it on, tap a bank and enter its statement password.

Backups are saved from the same screen. They are not encrypted, so keep them somewhere private.

## Build

- `core/` reads the alerts and statements, matches duplicates and does the sums. It is plain Kotlin with tests.
- `app/` is the Android app, in Jetpack Compose.

It needs a JDK, the Android SDK and Gradle:

```bash
gradle :core:test :app:assembleRelease
```

A release build is signed with `kharcha.jks`, using the password in `keystore.properties`. Neither is in this repository. Keep both safe: without them an update can't be installed over the app. Without them the release build comes out unsigned.

There are three build types. `release` is the one to use. `debug` can be pointed at a test mail server. `check` is for checking against real alerts: it can be read from a connected computer, and it also keeps skipped messages and statement text on the phone.

Names, numbers and amounts in the tests are made up.

## Credits

Bricolage Grotesque and Figtree fonts, Lucide icons, JavaMail for Android and PdfBox-Android. The card pictures and names belong to the banks and card companies. This is a non-commercial project and isn't connected to any of them.
