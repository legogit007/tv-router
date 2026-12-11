# Send from phone: design and threat model

Send from phone moves a WireGuard config from a phone to the TV over the home
network, without a companion app and without typing a key on a remote. The
config is encrypted on the phone before it leaves, and nothing is stored until
someone confirms on the TV.

## How it works

1. On the TV, **Countries › Send from phone** starts a short-lived http server
   on the TV's own Wi-Fi or Ethernet address and shows a QR code, the address,
   two steps and a countdown. The TV shows when a phone has opened the page.
2. On the phone, scanning the QR code opens a page in the browser. You pick or
   paste a WireGuard `.conf` file. The page checks that it looks like a
   WireGuard config, suggests a country from a two-letter code in the file
   name (`IN` in `tv-IN-12.conf`), and lists the countries already on the TV.
   **Send to TV** encrypts the country and config on the phone and sends only
   the encrypted blob.
3. The TV shows the country, the server endpoint and the interface address from
   the file, with focus on **Don't import**. Only **Import** stores it. For a
   country the TV already has, the choices are **Replace it** and **Add as a
   spare**. The phone shows the outcome as soon as you answer.
4. The server stops when you leave the screen or the app, after 10 minutes,
   after 10 bad requests, or 2 minutes after the 10th config.

Any current phone browser with JavaScript works.

## Why plain http with encryption in the page

Browsers only trust certificates for public names, so an https page served
from a TV's LAN address always shows a certificate warning, and some phones
won't get past it. A plain http page on a private address opens without a
warning in current browsers. The config's confidentiality comes from
encryption in the page instead of from TLS.

`http://192.168.x.x` is not a secure context, so WebCrypto (`crypto.subtle`)
isn't available. The page uses [TweetNaCl-js](https://github.com/dchest/tweetnacl-js)
1.0.3, which needs only `crypto.getRandomValues()`. It's embedded byte for byte
as published on npm and allowed by a CSP hash.

## Encryption

- For each session the TV makes an X25519 key pair. The QR code is
  `http://<ip>:<port>/<code>#k=<public key, base64url>`. A URL fragment is never
  sent to a server (RFC 3986 §3.5), so the key in `#k=` never crosses the
  network in a request. The page also carries the key in `data-key`, for an
  address typed by hand.
- If `#k=` and `data-key` differ, the page refuses to send. (This guards
  against a changed key only, not a changed page: see the threat model.) If TweetNaCl or
  `getRandomValues` is missing, it says the browser can't encrypt.
- For each upload the page makes a new key pair and a 24-byte random nonce and
  seals the JSON `{"country","config"}` with `nacl.box` (X25519,
  XSalsa20-Poly1305). It posts one multipart field, `sealed` = base64(ephemeral
  public key ‖ nonce ‖ box).
- The TV opens it with Go's `golang.org/x/crypto/nacl/box`. A blob for another
  session, or a damaged one, is refused. Plain `country`, `file` or `text`
  fields are refused, and the page's inputs have no `name`, so the page without
  its script posts nothing readable.

## Threat model

Assets: the WireGuard **private key** in the config, and the **integrity of
routing** (a planted config would send apps through someone else's server).

| Attacker                                                                                       | Outcome                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                |
| ---------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Anyone outside the home network                                                                | Can't reach the server: it binds only to the TV's private (RFC 1918) LAN address and refuses to start on a public one.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                 |
| Another device on the network, listening                                                       | Sees the page and the code in the address, but the config travels only sealed to the TV's session key. The key in `#k=` never travels in a request.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                    |
| Another device on the network, guessing                                                        | Needs the 128-bit code. Ten bad requests end the session.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                              |
| A listener who copies the code and sends its own config                                        | Possible, because the code and the page's public key cross the network. The TV shows the sender's address, the country, the server and the tunnel address, and stores nothing without **Import**. Only import a file you just sent.                                                                                                                                                                                                                                                                                                                                                                                                                                    |
| A website open on the phone (CSRF, DNS rebinding)                                              | Needs the code. `Host` must equal the TV's `ip:port`, and a foreign `Origin` or `Sec-Fetch-Site` is refused.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                           |
| An active man-in-the-middle on the network (ARP spoofing, a compromised router) while you send | **Not prevented.** It can serve a changed page that sends the file elsewhere, and a changed page can also leave out the check that compares its key with the `#k=` key, because that check is part of the page it serves over plain HTTP. So the key check only catches an attacker that swaps the key and leaves the script alone. What limits this attack: the window is 10 minutes while you watch, and the TV's confirmation shows the endpoint, address and sender, so a config swapped for another can be spotted before **Import**. Nothing on the TV can tell if the file was also copied. If you suspect this, revoke the WireGuard key where it was created. |
| Someone who can see the TV screen                                                              | Gets the code and the key, but still needs **Import** on the TV.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       |
| Another app on the TV                                                                          | Can connect like a LAN device, with the same code requirement. Can't read the config store, which is app-private and encrypted with a Keystore key.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                    |

Residual risks:

- Between upload and **Import**, the config is in plain text in the app's
  memory, as with an adb import.
- The phone keeps the `.conf` file it downloaded; the page reminds you to
  delete it.

## Implementation

The receiver is the Go package `golib/phonesend`, built into `golib.aar`. Go's
`net/http` is mature and fuzzed, where a hand-written HTTP parser in the app
would be new attack surface.

| Control           | Value                                                                                                                                                                                                                                                                                                         |
| ----------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Transport         | http only; a TLS attempt fails at once                                                                                                                                                                                                                                                                        |
| Code              | 16 random bytes (`crypto/rand`), base64url, in the URL path; compared in constant time                                                                                                                                                                                                                        |
| Bind              | One private IPv4 LAN address and a random port, taken from the active non-VPN Wi-Fi or Ethernet network                                                                                                                                                                                                       |
| Lifetime          | 10 minutes, or until the screen or app is left, 10 bad requests, or 2 minutes after the 10th config                                                                                                                                                                                                           |
| Limits            | Body 64 KiB, headers 8 KiB, 4 concurrent connections, header timeout 10 s, read and write 30 s, idle 30 s                                                                                                                                                                                                     |
| Parsing           | Multipart read in memory, never to temporary files; country `^[A-Z]{2}$`; config checked by the same parser as the adb import; errors never contain key text                                                                                                                                                  |
| Headers           | `Content-Security-Policy: default-src 'none'; style-src 'sha256-…'; script-src 'sha256-…' 'sha256-…'; connect-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'`, `Referrer-Policy: same-origin`, `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY` |
| Same-origin check | `Origin` must be absent, `http://<ip:port>`, or `null` together with `Sec-Fetch-Site: same-origin`. `Sec-Fetch-Site`, when present, must be `same-origin` (`none` only for opening the page). `Referrer-Policy: same-origin` keeps browsers from sending `Origin: null` on uploads                            |
| Endpoints         | `/<code>`: the page (GET) and upload (POST). `/<code>/status?id=N`: GET, JSON `waiting`, `imported`, `declined` or `failed`                                                                                                                                                                                   |
| One at a time     | While a confirmation is open on the TV, further uploads get HTTP 409                                                                                                                                                                                                                                          |
| Storage           | Only after **Import**, in the same encrypted store as the adb import (AES-256-GCM, Android Keystore)                                                                                                                                                                                                          |
| Logs              | Country and phone IP only, never config text                                                                                                                                                                                                                                                                  |
| Page              | `page.css`, `page.js` and `tweetnacl-1.0.3.min.js`, embedded with `go:embed`. The script never uses `innerHTML`                                                                                                                                                                                               |

On Android 17 and later, apps targeting API 37 need the runtime permission
`ACCESS_LOCAL_NETWORK` to accept incoming connections. TV Router asks for it
just before the server starts, and only on those versions.

The QR code is drawn with [ZXing](https://github.com/zxing/zxing) core.

## Backup and restore

_Countries › Back up with phone_ opens the same kind of session in backup
mode: the same server, code, session key, limits and checks, with a page that
makes a backup or restores one. The backup holds every country's configs (the
WireGuard private keys), the apps and their countries, the per-app blocking
levels, the allowed sites and the settings. It's JSON with a format name and
version; the TV encrypts it, so the plain backup never leaves the TV.

**Encryption.** The file is an [age](https://age-encryption.org/v1) file
(C2SP age v1) with one scrypt recipient, made with `filippo.io/age` 1.4.0:
scrypt (N = 2^18, r = 8, p = 1) derives the file key wrap from the passphrase,
and the payload is ChaCha20-Poly1305 in 64 KiB chunks. N = 2^18 is age's
default and above OWASP's scrypt minimum (N = 2^17); it took 3.5 s on a Google
TV Streamer. No crypto is written here: the page only seals the passphrase to
the TV, as it seals a config. Any age tool (`age -d`) opens the file on a
computer, and a file re-encrypted with `age -p` (binary or `-a` armoured)
restores, as long as its work factor is at most 18; a higher one is refused,
which caps the memory a file can make the TV use at 256 MiB.

**Passphrase.** Typed on the phone, never with the remote. At least 15
characters, counted as Unicode code points, at most 1024, no composition rules
(NIST SP 800-63B-4). It isn't normalised, so the same bytes open it in any age
tool. _Suggest one_ makes 20 characters from 32 (100 random bits) with
`crypto.getRandomValues`. Nobody can recover a lost passphrase.

**Making a backup.**

1. The page seals `{"action":"backup","passphrase"}` to the session key and
   shows a 6-digit code: the first 4 bytes of SHA-512 of that request's
   one-time public key, modulo 10^6. The TV computes the same code from the
   sealed request.
2. The TV shows the code and the phone's address, with focus on
   **Don't allow**. Matching codes show that this request came from your phone,
   not another device that copied the session code.
3. On **Allow** the TV builds the backup, checks it, encrypts it and forgets
   the passphrase. The page offers it at `/<code>/backup?id=N`
   (`Content-Disposition: attachment`, `tv-router-backup-YYYY-MM-DD.age`), at
   most 5 downloads, only while the session is open.

**Restoring.** The page seals `{"action":"restore","passphrase","file"}` (the
file base64, at most 1.5 MiB). The TV decrypts it (one at a time), checks it
strictly (format and version, unknown fields refused, every config through the
config parser, country codes, at most 1 + 4 configs per country, app and site
names, blocking levels 0 to 2, known setting names only, 1 MiB at most), then
shows what it holds: when and with which version it was made, countries and
config counts, apps and routes. No key material is shown. Nothing changes
before **Restore** (focus on **Don't restore**). Restore replaces everything:
countries not in the backup are removed, and routing restarts if it's on.
If writing fails part way, the TV writes its previous setup back.
Five wrong passphrases end the session.

Threat model, beyond the table above:

| Attacker                                             | Outcome                                                                                                                                                                                                                                   |
| ---------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Someone who gets the backup file                     | Needs the passphrase; each guess costs a scrypt run (256 MiB, seconds). Use a long or suggested passphrase.                                                                                                                               |
| A listener who copies the code and asks for a backup | The TV shows a code its phone page doesn't show, and the backup is made only after **Allow**. The download needs that request's id and the session code.                                                                                  |
| A listener who sends a backup to restore             | Gets the restore summary in front of you, and nothing changes without **Restore**.                                                                                                                                                        |
| An active man-in-the-middle while you back up        | **Not prevented**, as for a config: a changed page can send your passphrase elsewhere and download the file too. Same limits: 10 minutes while you watch. If you suspect it, make a new backup with a new passphrase and revoke the keys. |

The decrypted backup is in the app's memory only between the check and your
answer.

## Tests

`golib/phonesend/phonesend_test.go` (run with `-race`) seals uploads exactly as
`page.js` does. It covers the CSP hashes, refused plain fields, refused TLS,
the origins real browsers and curl send, status reporting, wrong codes, busy
sessions, bad countries and configs, oversize bodies, expiry and the upload
limit. `FuzzReadForm` and `FuzzUnseal` fuzz the multipart reader and the
unsealing.
