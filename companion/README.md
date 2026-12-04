# Connect your own Codex

Receiptory can ask the Codex CLI on your computer to check a receipt using your existing Codex login. The computer must be running and reachable from your phone. The companion listens for a small list of receipt text rows, runs one ephemeral Codex request, and returns row numbers for the app to verify. Your Codex credentials stay on your computer.

1. Install Node.js 20 or later and the current [Codex CLI](https://developers.openai.com/codex/cli). This integration was tested with CLI 0.163.0. Run `codex login` on your own computer, then `codex login status` to check the account.
2. From the Receiptory repository, run `node companion/server.mjs`. Copy the pairing token printed on startup. A new random token is generated on each start unless you set `RECEIPTORY_PAIRING_TOKEN` to your own random secret of at least 24 characters.
3. Give your phone an HTTPS address for the companion. For example, with the computer and phone on the same Tailscale network, use `tailscale serve 8788` on the computer and append `/scan` to the HTTPS address it prints. You can also use an existing authenticated private network and an HTTPS reverse proxy. The default HTTP listener accepts connections only on your computer’s loopback interface. [Tailscale Serve](https://tailscale.com/kb/1312/serve)
4. On your phone, open **Settings → Scan provider → Codex on my computer**. Enter the full HTTPS URL ending in `/scan` and the pairing token, then select **Save connection**.

For direct HTTPS, set `RECEIPTORY_TLS_CERT` and `RECEIPTORY_TLS_KEY` to the PEM certificate chain and its private key, and `RECEIPTORY_HOST` to the interface your phone can reach. The certificate must be trusted by Android and match the hostname. `RECEIPTORY_PORT` defaults to 8788. If the launcher cannot find Codex, set `RECEIPTORY_CODEX_BIN` to the absolute path of the native executable.

The default model is `gpt-6-luna` at low reasoning effort. Set `RECEIPTORY_CODEX_MODEL` if your account uses a different available model. The service uses a fresh empty working directory for each scan and disables shell commands, web search, hooks, plugins and subagents. A single authenticated request can run at a time. Leaving the receipt screen or canceling the check aborts the request. The companion does not log receipt text.

Run `node --test companion/server.test.mjs` to check the server with synthetic inputs. For Claude, choose **Claude** directly in the app and enter an Anthropic API key. [Codex authentication](https://developers.openai.com/codex/auth) · [Anthropic authentication guidance](https://code.claude.com/docs/en/legal-and-compliance)
