# Security

System logs can hold private data: names, addresses, tokens other apps wrote by mistake.

- Logs, recordings and crash reports stay on the phone, in Sift's private storage. They leave it only when you share or export them, or ask AI.
- **Asking AI sends log lines to the provider you chose.** Sift first replaces things that look like email addresses, IP and MAC addresses, tokens and keys. That is pattern matching and can miss something, so think before you send logs from sensitive apps.
- API keys are encrypted with a key held in the Android Keystore, and are sent only to their own provider.
- A custom AI server may use plain `http://`, so a server on your own Wi-Fi works. Anyone on that network can read the traffic.
- Sift has no ads, no analytics and no server of its own.
- Root or Shizuku is used to read the logs, and only if you choose it.

## Reporting a vulnerability

Please report security problems privately through GitHub's "Report a vulnerability" (Security tab), not in public issues.
