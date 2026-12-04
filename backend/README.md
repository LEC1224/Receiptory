# Receiptory AI backend

> This service supports Receiptory 0.1.x photo scans and scan credits. For a current installation, choose a provider in the app’s Settings. The personal Codex connection uses the [Codex companion](../companion/README.md).

This backend runs on your Windows PC and keeps the OpenAI API key off the Android device. The Android app sends receipt photos and category names to this service, then this service calls OpenAI and returns the structured receipt JSON.

The default model is `gpt-6-luna` with reasoning disabled. Existing installations with `OPENAI_MODEL` set keep their selected model. Update that setting and restart the service to pick up the new default. The service uses one Responses API call per scan and allows up to 60 seconds for the photograph and full transcription. A provider failure, timeout or incomplete response costs zero scan credits.

## Requirements

- Node.js 18 or newer on the Windows PC
- An OpenAI API key stored only on the PC
- Google Play Android Publisher API credentials for validating AI scan pack purchases
- The phone and PC on the same network, or an emulator using `http://10.0.2.2:8787`

## Setup

1. Copy `backend/.env.example` to `backend/.env`.
2. Put your OpenAI key in `OPENAI_API_KEY`.
3. Set Google Play purchase verification:

```text
GOOGLE_PLAY_PACKAGE_NAME=se.lecani.Receiptory
GOOGLE_PLAY_SERVICE_ACCOUNT_FILE=C:\secure\play-service-account.json
```

The service account must have Android Publisher access to the app in Play Console. The backend validates the Play purchase token, grants credits once per token in `entitlements.json`, then consumes the product so scan packs can be bought again.

New installation IDs receive 20 included AI scans by default. Change `FREE_SCANS` in `.env` if you want another launch allowance.

Create these one-time in-app products in Play Console:

| Product ID | Title | Reward | Price |
| --- | --- | ---: | ---: |
| `ai_scans_100` | 100 AI scans | 100 scans | USD 2.00 |
| `ai_scans_500` | 500 AI scans | 500 scans | USD 5.00 |
| `ai_scans_2000` | 2000 AI scans | 2000 scans | USD 10.00 |

4. Start the backend:

```powershell
cd D:\Documents\Kvittordning\backend
.\start-receiptory-backend.ps1
```

5. Test from the PC:

```powershell
Invoke-RestMethod http://localhost:8787/health
```

6. If using a physical phone, set the app's Backend URL to your PC LAN address, for example:

```text
http://192.168.1.50:8787
```

Windows Firewall may ask for access the first time Node starts. Allow private network access so your phone can reach the service.

## Run on Windows startup

Run this once:

```powershell
cd D:\Documents\Kvittordning\backend
.\install-startup.ps1
Start-ScheduledTask -TaskName "Receiptory AI Backend"
```

The scheduled task starts the backend at Windows logon. It reads `backend/.env`, so you can change `OPENAI_MODEL` or `PORT` without editing the app.
