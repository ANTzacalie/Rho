# Rho

An Android card holder for payment-card details, NFC tags and text QR codes. This remains a local wallet experiment; it does not charge cards or replace a bank-issued mobile wallet.

## Using the wallet

Tap **Add** at the bottom right and choose **Payment**, **NFC tag** or **QR code**. The card color changes immediately as you choose a swatch. On payment cards, Rho suggests a network from the number. Tap a different network to override it.

Tap a wallet row to open the full card and its alarms. The three-dot menu contains alarm settings and card removal. You can also long-press a wallet row to remove it. Both routes ask for confirmation.

## What works

- **Payment cards:** manual entry, NFC autofill and camera autofill. Add a name, choose Payment card, scan, review the results, complete missing fields, and save. Card numbers support 12–19 digits with Luhn validation; expiry dates are checked. Bank, cardholder, IBAN and manually entered CVV/CVC are optional. The printed security code cannot be filled by NFC and is hidden until revealed on the detail screen.
- **NFC autofill:** uses Android reader mode and ISO-DEP EMV discovery (PPSE/application selection, GPO and AFL-directed record reads). It fills a readable PAN, expiry and cardholder when provided. It never sends PIN verification or payment-authorisation commands. Issuers can omit or restrict details, so manual entry and camera scanning remain available. The printed CVV/CVC is not exposed through this interface.
- **Camera autofill:** take a photo through the installed camera app; the bundled ML Kit Latin text model extracts the card number and expiry on-device. Review OCR results before saving. Temporary captures are deleted after processing or cancellation. The camera app receives the capture URI; Rho does not upload the photo.
- **NFC tags:** choose NFC tag and scan a physical tag. Save its UID, Android technologies, and readable NDEF records (text, links and text MIME records). NFC-A/B/F/V and ISO-DEP metadata are supported, including common NTAG/Ultralight tags; MIFARE Classic availability depends on the phone. Non-NDEF or protected tags are saved as metadata, not as memory dumps. A changing/random UID is not a permanent identity.
- **Write NDEF:** a saved NDEF tag has a Write action. After confirming replacement, scan an already formatted, writable destination tag with enough capacity. Rho copies the NDEF message, not the original UID or protected keys. It does not format, unlock or emulate tags.
- **Text QR cards:** choose QR code from text, enter text or a link (up to 1,200 UTF-8 bytes), name it, and save. Opening the card displays a real QR code, including Unicode and whitespace. Links are displayed rather than opened automatically.
- **Alarms:** open any card and add an alarm with a name, date and time. The list shows the name, date/time and status. Notifications require Android notification permission. Without precise-alarm access Android can delay delivery; the card screen links to the relevant settings. Alarms are restored after reboot, app updates and clock changes; overdue alarms are marked as time reached rather than replayed. Deleting a card cancels and removes its alarms.

## Storage and upgrades

Version 2 migrates the original version-1 database in place, preserving card IDs, names and details. Card payloads and alarm names use AES-256-GCM with an Android Keystore key and authenticated record identity. Existing card details, including manually saved CVVs, are preserved inside encrypted payloads; unused transaction counters are discarded. The old plaintext table is removed with SQLite secure deletion enabled; this cannot erase copies made outside Rho before the upgrade.

Database/preferences are excluded from cloud backup and device transfer because the encryption keys belong to the device. Card screens prevent screenshots and recent-app previews. Internal activities are private and require an authenticated in-process session. The original password setup/login is retained; process recreation requires login again. Rho is an experimental local holder, not a payment-provider security certification.

## Card registration and payments (reviewed November 2026)

Reading a physical card can prefill a local form. Registering a card for real purchases requires a payment provider and server-side tokenisation/authentication; phone tap-to-pay provisioning also requires issuer/network support. Reading a PAN does not recreate the cryptographic credentials needed for payments. There is no fabricated payment history: the area below the card is the alarm list.

Google's Payment Card Recognition API is available, but real production results require merchant registration; test mode can return fake results. Rho uses bundled on-device OCR instead, so it does not need a merchant account simply to fill a local card form.

Relevant primary documentation:

- [Android NFC technologies](https://developer.android.com/develop/connectivity/nfc/advanced-nfc)
- [Google card recognition requirements](https://developers.google.com/android/reference/com/google/android/gms/wallet/PaymentsClient#getPaymentCardRecognitionIntent(com.google.android.gms.wallet.PaymentCardRecognitionIntentRequest))
- [ML Kit text recognition](https://developers.google.com/ml-kit/vision/text-recognition/v2/android)
- [Visa contactless security and CVV limitations](https://www.visa.co.uk/how-you-pay-matters/payment-technologies/contactless.html)
- [EMV payment tokenisation](https://www.emvco.com/emv-technologies/payment-tokenisation/)
- [Android alarm scheduling](https://developer.android.com/develop/background-work/services/alarms)

## Build and verification

Android 10+ (minSdk 29); compile/target SDK 37. Install the Android SDK 37 platform and build tools, and use the Gradle wrapper with a compatible JDK (tested with Android Studio's bundled JDK 25). Set `sdk.dir` in your untracked `local.properties`.

```sh
bash ./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
# Use a fresh emulator with no personal data. Tests skip installations with an existing wallet.
bash ./gradlew :app:connectedDebugAndroidTest
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

Unit tests exercise PAN/expiry/OCR parsing, bounded BER-TLV/PDOL/AFL handling and a simulated EMV exchange. Device tests cover legacy migration, encrypted round trips, alarm persistence/deletion, Unicode QR decoding, NDEF text/URI decoding, form recreation, and real on-device ML Kit OCR against a synthetic test-card image.

The Android integration suite also checks card type and color selection, form restoration, and hiding the CVV when leaving the details screen.

Physical-device checks are still required: scan your own contactless card (including unsupported/removed cards), toggle NFC off, try NTAG/NDEF and UID-only tags, write to a disposable writable tag and a read-only/too-small tag, test the installed camera, deny/grant notifications and precise-alarm access, then verify delivery and reboot restoration. Emulators do not validate NFC radio behaviour or issuer compatibility.

## Still planned

- Provider-backed payment-card registration and transaction history, once a provider/backend is selected.
- Sharing Rho cards and links.
- QR/barcode camera import.
- Creating new NDEF text/URI messages and optional formatting of blank tags.
