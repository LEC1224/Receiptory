# Receiptory

Receiptory är en Android-app för att fotografera, skanna och ordna kvitton. [Hämta APK-filen från GitHub Releases](https://github.com/LEC1224/Receiptory/releases/latest).

## Skanna och spara

- Fotografera ett kvitto och välj **Scan receipt**. Appen läser butik, datum, totalbelopp och varurader och föreslår en kategori.
- **On device** är förvalt och fungerar även i flygplansläge från första skanningen. När appen läser om ett svårt kvitto kan du välja **Use current reading** för att spara det resultat som redan finns. **Scan again** på ett sparat kvitto gör den noggrannare lokala läsningen.
- Öppna **Review & edit** om något saknas eller om beloppen inte stämmer. Okända datum och belopp lämnas tomma. Bilden och den lästa texten finns kvar för kontroll.
- Du kan spara kvitton manuellt och skanna dem senare, ett i taget eller i grupp. Appen kommer ihåg när du flyttar ett kvitto till en annan kategori för samma butik.
- Använd **Settings → Local backup** för att exportera eller återställa dina kvitton och foton som en ZIP-fil.

Appen har stöd för Android 7.0 (API 24) och senare, inklusive 32- och 64-bitars ARM. OCR-modellen är inbyggd och läser latinsk skrift. Tolkningen är främst anpassad för svenska och engelska kvitton. Svårlästa foton, ovanliga layouter och andra språk kan behöva rättas manuellt.

## Anslut egen AI

Välj **Settings → Scan provider**. OpenAI använder din egen API-nyckel och GPT-6 Luna. Claude använder en Anthropic API-nyckel och Claude Haiku 5.5. För **OpenAI-compatible API** anger du hela HTTPS-adressen till din chat completions-endpoint, modell-ID och eventuell nyckel. För **Codex on my computer** använder du inloggningen på din egen dator. [Anvisningar för Codex](companion/README.md)

Med en ansluten leverantör visas kvittot så snart den första användbara lokala läsningen är klar. Om något behöver kontrolleras skickar appen numrerade textrader till leverantören i bakgrunden. Foton stannar på telefonen. Öppna **Review AI suggestions** för att granska ändringarna och välj **Apply** för att spara dem. På ett redan sparat kvitto kan du starta kontrollen själv. Gruppskanningar sker på telefonen. Välj **On device** för att koppla från och ta bort den sparade nyckeln.

## Bygg och testa

Bygg med JDK 17 och Android SDK 36:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

APK-filen finns i `app/build/outputs/apk/debug/app-debug.apk`. Med en emulator eller telefon ansluten testar `.\gradlew.bat :app:connectedDebugAndroidTest` även OCR och lagring. För att verifiera första skanningen offline, slå på flygplansläge innan appen installeras och startas.

Bygg en signerad APK med `.\gradlew.bat :app:assembleRelease -PreceiptorySigningProperties=<sökväg>`. Egenskapsfilen ska innehålla `storeFile` (relativ till egenskapsfilen eller absolut), `storePassword`, `keyAlias` och `keyPassword`. Förvara filen och nyckeln lokalt. Använd samma signeringsnyckel för framtida uppdateringar av GitHub-versionen.

## Integritet

- [Privacy Policy](PRIVACY_POLICY.md)
- [Terms](TERMS.md)
- [Google Play Data Safety worksheet](docs/google-play-data-safety.md)

Backenden i [backend/](backend/) hör till äldre appversioner. Version 0.2.0 och senare behöver den inte.
