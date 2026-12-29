# Yamik Market AI with Ollama

## Run Ollama on Windows

Install Ollama for Windows and start it. Open PowerShell:

```powershell
ollama pull qwen2.5:1.5b
ollama list
```

`qwen2.5:1.5b` is a lightweight starting option. Choose a larger installed model if the computer has enough memory and you need stronger Gujarati or Hindi output. Response quality depends on the model. Yamik Market AI lets you choose English, Gujarati or Hindi.

In Yamik MarketDesk for Windows, open **Yamik Market AI**. Enter `http://127.0.0.1:11434`, test the connection, select an installed model and enter a question. The app asks for approval before sending the report.

## Connect Android to the Windows computer

Android requires a reachable HTTPS endpoint and verifies the server certificate. Keep Ollama listening on Windows loopback and use a private HTTPS reverse proxy that forwards `/api/tags` and `/api/chat` to `127.0.0.1:11434`. Restrict the proxy to approved devices or to a trusted private network. Use a certificate Android already trusts for the hostname. Keep the Ollama port private.

One setup is Tailscale Serve. Join the Windows computer and Android device to the same private tailnet, enable MagicDNS and HTTPS in the tailnet, and restrict access to the approved Android device or account through tailnet rules. On Windows, run:

```powershell
tailscale serve --bg http://127.0.0.1:11434
```

Use the private HTTPS URL printed by Serve. In Android, open **More → Yamik Market AI**, enter that URL, tap **Test connection**, select a model and choose the response language. The Windows desktop app can keep using its local HTTP URL.

## What is sent

Each request sends your question with a read-only summary built from completed sales, recorded unit costs, tax, stock thresholds, expiry dates and customer counts. Android also includes CRM counts. Customer names, mobile numbers, addresses, and email fields are excluded from the report. Model output can still contain arithmetic or interpretation errors. Check exact figures against the app's reports. Use the on-device reports when Ollama is unavailable.
