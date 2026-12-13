# Receiptory

Med Receiptory kan du fotografera kvitton, söka efter enskilda varor och följa dina utgifter per kategori. Som standard läser appen kvittot direkt på telefonen. Det fungerar från första skanningen, även i flygplansläge och utan API-nyckel.

**[Hämta Receiptory 0.4.0 för Android (APK)](https://github.com/LEC1224/Receiptory/releases/download/v0.4.0/receiptory-0.4.0.apk)** · [Alla versioner](https://github.com/LEC1224/Receiptory/releases)

Appen kräver Android 7.0 (API 24) eller senare och stöder både 32- och 64-bitars ARM. Den inbyggda textigenkänningen läser latinsk skrift. Kvittotolkningen är främst anpassad för svenska och engelska kvitton.

## Skanna och spara

1. Fotografera kvittot och välj **Scan receipt**. Appen läser butik, datum, totalbelopp och varurader och föreslår en kategori. Pant och rabatter visas under **Adjustments**.
2. Om appen behöver läsa om bilden kan du välja **Use current reading** för att spara det första resultatet direkt.
3. Välj **Review & edit** om något saknas eller om summan av varuraderna avviker från totalbeloppet. Du kan jämföra uppgifterna med fotot och den avlästa texten. Med **Scan again** kan du låta telefonen läsa om fotot senare.

Vill du skanna senare? Välj **Save manually** när du har tagit fotot. Använd sedan **Scan missing details** på ett enskilt kvitto eller **Storage → Scan all unscanned** för att fylla i saknade uppgifter på flera kvitton. Både omskanning och gruppskanning sker på telefonen.

## Nytt i 0.4.0 – valfri AI-kontroll

Öppna **Settings → Scan provider**. Välj en tjänst, fyll i uppgifterna och tryck på **Save connection**. Tjänstens priser och användningsgränser gäller.

| Val i appen | Det här behöver du |
| --- | --- |
| **OpenAI** | En API-nyckel från OpenAI. Appen använder GPT-6 Luna. |
| **Claude** | En API-nyckel från Anthropic. Appen använder Claude Haiku 5.5. |
| **Codex on my computer** | Logga in i Codex på en dator som telefonen kan nå. Starta [Receiptorys hjälpprogram](companion/README.md) på datorn. Ange HTTPS-adressen som slutar på `/scan` och parkopplingskoden i appen. |
| **OpenAI-compatible API** | Hela HTTPS-adressen till tjänstens Chat Completions-API, modellens ID och en API-nyckel om tjänsten kräver det. |

### När skickas kvittotexten?

- **Nya kvitton.** Appen sparar och visar det första användbara resultatet direkt. Om du har anslutit en tjänst, telefonen är uppkopplad och kvittot behöver granskas skickar appen automatiskt numrerade textrader till tjänsten i bakgrunden.
- **Sparade kvitton.** Öppna ett kvitto med avläst text och tryck på knappen med tjänstens namn, till exempel **Check with OpenAI**, för att starta en kontroll.

**Fotot stannar på telefonen.** Texten kan innehålla inköpsuppgifter och personuppgifter. Tjänsten pekar ut vilka rader som hör till butiken, datumet, totalbeloppet och varorna. Appen kontrollerar beloppen mot varuraderna. Om textigenkänningen har missat en rad kan du prova **Scan again** för att läsa om bilden.

### Granska förslagen

Öppna **Review AI suggestions** och välj **Apply** för att spara förslagen eller **Keep receipt** för att behålla det sparade kvittot. Uppgifter som du själv har rättat är skyddade mot ändringar från AI-kontrollen. Du kan avbryta kontrollen med **Cancel AI check**. Kvittot finns kvar även om tjänsten inte svarar.

Appen lagrar anslutningsuppgifterna krypterat med hjälp av Android Keystore. Välj **Settings → Scan provider → On device** för att koppla från tjänsten och radera de sparade anslutningsuppgifterna.

## Hitta kvitton och följ dina utgifter

- Under **Storage → Search receipts** kan du söka på butik, vara, datum, kategori eller totalbelopp.
- Öppna **Monthly summary** för att jämföra månaden med föregående månad och se dina största köp. Belopp i olika valutor visas separat. Med filtret i **Storage** kan du se kategorisummor för en månad, ett år eller ett eget datumintervall.
- Skapa egna kategorier med **+** i **Storage**. När du väljer **Move category** på ett kvitto kommer appen ihåg ditt val för nästa köp i samma butik.
- Välj **Archive receipt** i kvittots meny för att lägga undan ett kvitto. Du hittar det igen under **Storage → Archived receipts**.

## Säkerhetskopiera och återställ

Välj **Settings → Local backup → Back up receipts** för att spara kvitton och foton i en ZIP-fil. API-nycklar och parkopplingskoder ingår inte. Med **Restore backup** kan du antingen lägga till kvitton från kopian (**Merge with current data**) eller ersätta befintliga kvitton och kategorier (**Replace current data**).

## Bygg och testa

Kör följande i projektmappen med JDK 17 och Android SDK 36 installerade.

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

APK-filen finns i `app/build/outputs/apk/debug/app-debug.apk`. Kör `.\gradlew.bat :app:connectedDebugAndroidTest` med en ansluten telefon eller emulator för att testa textigenkänning, lagring och AI-inställningar. Testet av AI-granskningen använder simulerade svar och kräver en aktiv nätverksanslutning. För att testa den första skanningen offline kan du slå på flygplansläge före installationen.

Kör `node --test companion/server.test.mjs` med Node.js 20 eller senare för att testa hjälpprogrammet för Codex med simulerade svar.

Bygg en signerad APK med `.\gradlew.bat :app:assembleRelease -PreceiptorySigningProperties=<sökväg>`. Egenskapsfilen ska innehålla `storeFile` (relativ till egenskapsfilen eller absolut), `storePassword`, `keyAlias` och `keyPassword`. Förvara filen och nyckeln lokalt. Använd samma signeringsnyckel för framtida uppdateringar av GitHub-versionen.

## Integritet

- [Privacy Policy](PRIVACY_POLICY.md)
- [Terms](TERMS.md)
- [Google Play Data Safety worksheet](docs/google-play-data-safety.md)

Backenden i [backend/](backend/) hör till äldre appversioner. Version 0.2.0 och senare behöver den inte.
