# MariaRay Nostr Encrypted License Issuer (`nostr-issuer/`)

Zero-dependency Node.js (Node 22+) companion tools for storing and verifying MariaRay **purchases, bonus days, and encrypted user check-ins** directly over **Nostr (`kind: 30078`)** — with **zero private keys inside the APK**.

## Security Model (چطور کار می‌کند؟)
- **Authentication (ضدجعل):** فقط صاحب کلید خصوصی صادرکننده (`NOSTR_ISSUER_PRIVKEY_HEX`) می‌تواند ایونت `kind: 30078` معتبر با امضای **BIP-340 Schnorr** بسازد. حتی اگر کسی سرور رله Nostr را هک کند یا ایونت جعلی بفرستد، اپ بدون امضای معتبر آن را رد می‌کند.
- **Encryption (رمزنگاری سرتاسری):** محتوای خرید و اطلاعات دستگاه با **secp256k1 x-only ECDH + SHA-256 + AES-256-GCM (`MRE1:`)** رمزنگاری می‌شود. فقط صاحب کلید خصوصی و خودِ آن دستگاه قادر به رمزگشایی هستند.
- **Privacy:** تگ `d` ایونت‌های لایسنس به صورت `SHA-256("mr-lic-d:" + deviceCode + ":" + issuerPub)` هش می‌شود تا شناسه خام دستگاه روی رله‌های عمومی لو نرود.
- **Zero Secrets in APK:** فقط `NOSTR_ISSUER_PUBKEY_HEX` (کلید عمومی ۶۴ کاراکتری) داخل `wallets.txt` قرار می‌گیرد.

## Quick Start
1. Generate issuer keypair:
   ```bash
   node nostr-issuer/keygen.mjs
   ```
2. Put **only** `NOSTR_ISSUER_PUBKEY_HEX` in:
   - `/wallets.txt`
   - `/wallets/wallets.txt`
   - `/app/src/main/assets/wallets.txt`
3. Keep `NOSTR_ISSUER_PRIVKEY_HEX` strictly in your private environment:
   ```bash
   export NOSTR_ISSUER_PRIVKEY_HEX="<your-64-hex-private-key>"
   ```
4. Listen for encrypted user claims / payment proofs:
   ```bash
   node nostr-issuer/listen_claims.mjs
   ```
5. After verifying a real crypto payment, issue & publish an encrypted license:
   ```bash
   node nostr-issuer/issue_license.mjs \
     --dev MR-ABCD-1234 \
     --dev-pub <user-device-64-hex-pubkey> \
     --plan YEARLY \
     --days 365 \
     --publish
   ```
   Or grant verified invite bonus days:
   ```bash
   node nostr-issuer/issue_license.mjs \
     --dev MR-ABCD-1234 \
     --dev-pub <user-device-64-hex-pubkey> \
     --bonus-days 5 \
     --publish
   ```

> **Note on honesty & threat model:** This stops relay tampering, unauthorized reading, and license forgery over Nostr. As with any client-side app, a rooted device with binary patching can bypass local UI gates; for high-value server resources, validate the same issuer-signed license on your backend/service as well.
