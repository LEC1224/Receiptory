# Google Play Data Safety Worksheet

Last updated: 2026-12-04

This worksheet describes the 0.4.0 Android build. Check the exact Play build and current Play requirements before submitting the form.

- **Receipts and photos:** The app stores photos, receipt details, raw text, and categories in private app storage. The bundled OCR model and parser run on the phone. The default scanning mode keeps photos and receipt text on the device.
- **Optional AI check:** Selecting a provider enables HTTPS transmission of receipt text for uncertain new scans or when the user requests a check of a saved receipt. Text can contain purchase history and identifiers printed on a receipt. The destination is OpenAI, Anthropic, or a user-selected endpoint. A personal Codex companion forwards text through the owner’s signed-in Codex client. Photos and local backups are excluded from AI requests. Review the optional transfer, recipients, and applicable provider policies when completing the Play form.
- **Backup and restore:** The user selects the file destination or source. The backup includes receipt records and photos. A third-party document provider handles any file the user chooses to place there. Android automatic app backup is disabled.
- **Preferences:** Theme, display currency, and remembered merchant categories are stored on the device. The app removes the obsolete API key and scan installation ID preferences when upgraded.
- **Purchases:** The app does not use Play Billing or send purchase tokens. Any charge for downloading the app is handled by the storefront.
- **Credentials:** The app stores a single provider configuration encrypted with an Android Keystore key. Credentials are excluded from backups. Choosing On device removes the saved configuration.
- **Bundled SDK:** Review [Google's ML Kit data disclosure](https://developers.google.com/ml-kit/android-data-disclosure) for diagnostic data types. The build includes Internet permission and bundles the Latin-script OCR model.
- **Permissions:** Camera access is used to photograph receipts. Internet and network-state access support optional provider requests.

[Privacy Policy](../PRIVACY_POLICY.md) · [Terms](../TERMS.md)
