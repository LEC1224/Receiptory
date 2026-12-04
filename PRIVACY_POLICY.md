# Privacy Policy

Last updated: 2026-12-04

This policy describes Receiptory 0.4.0. Versions 0.2.0 through 0.3.1 used on-device scanning exclusively. [Earlier versions](https://github.com/LEC1224/Receiptory/blob/30d7a21112273813e194dd89858513c0793fdba0/PRIVACY_POLICY.md) used a different scanning and purchase system.

## On-device scanning and storage

Receiptory uses a bundled Google ML Kit text recognition model to read photos on the device. On-device scanning is the default and works offline from first use. With this setting, receipt images and text stay on the phone during scanning.

Receiptory stores saved photos, merchant names, dates, totals, item lists, extracted text, categories, and app preferences in private app storage. When you change a receipt's category, the app can remember that category for the same merchant on this device.

Google describes the SDK's technical diagnostic events in its [ML Kit Android data disclosure](https://developers.google.com/ml-kit/android-data-disclosure). See [ML Kit Terms & Privacy](https://developers.google.com/ml-kit/terms) for how the SDK handles recognition input and output.

## Optional AI connection

When you select a provider in Settings, Receiptory can send recognized text from an uncertain new scan, or a saved receipt you choose to check, to that provider over HTTPS. Text can include purchase details and personal information printed on the receipt. Photos stay on the phone. For OpenAI and Claude, the app contacts the provider directly. For a compatible endpoint or Codex companion, it contacts the address you enter. The Codex companion uses your computer’s Codex account to process those text rows.

The provider handles the text under the terms and data settings of your account. Receiptory keeps the API key or pairing token encrypted using Android Keystore and excludes it from receipt exports. Choosing **On device** removes the saved connection. Receiptory saves suggested changes to a receipt when you accept them.

## Export, restore, and deletion

Use **Local backup** in Settings to export or restore a ZIP file with receipt data and photos. You choose where to save the file. If you choose a cloud storage provider, that provider handles the file according to its own policies. Receiptory disables automatic app backup. Export a backup before uninstalling or moving to another phone.

Deleting a receipt removes the app's local record and saved photo. Deleting a category also deletes its receipts. Deleting app data clears its local records and preferences. Exported backups must be managed separately.

## Permissions

Camera access is used to photograph receipts. Internet and network-state permissions support the optional AI connection. Policy links open in your browser.

## Contact

[Receiptory issue tracker](https://github.com/LEC1224/Receiptory/issues)
