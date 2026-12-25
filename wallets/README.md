# MariaRay Wallets & Payment Paths

Put **only public receiving addresses** and **public verification keys** in `wallets.txt`.
Never commit private keys, seed phrases, mnemonic words, or Nostr `nsec` keys.

## Files
- `wallets.txt` — Master template for trial days, referral bonus, plan prices, Nostr issuer **public** key, and public crypto receiving addresses. Sync to `app/src/main/assets/wallets.txt` before building the APK.
- `UNIFIED_WALLET_GUIDE.md` — Step-by-step Persian guide for a unified 2-wallet setup (multi-chain + Lightning/Zaps + Nostr issuer keys).
- `WALLET_SETUP_GUIDE.md` — Beginner-friendly Persian guide listing recommended self-custody wallets per network and optional payment processors.
- `../nostr-issuer/` — Zero-dependency Node.js scripts for generating the issuer Nostr keypair, reading ECDH-encrypted user claims (`kind: 30078`), and publishing Schnorr-signed encrypted licenses.

## Supported Keys in `wallets.txt`
- `LIGHTNING_ADDRESS` — Public Lightning Address (`name@domain.com`, e.g. Coinos / Blink) for instant low-fee Satoshis / NIP-57 Zaps
- `USDT_TON`, `TON` — TON network (Tonkeeper)
- `USDT_TRC20` — TRON network (TronLink / Trust Wallet)
- `USDT_BEP20` — BNB Smart Chain (Trust Wallet / MetaMask)
- `USDT_SOL`, `SOL` — Solana network (Phantom)
- `LTC` — Litecoin
- `BTC` — Bitcoin
- `NOSTR_ISSUER_PUBKEY_HEX` — 64-char hex **public** key of the license issuer (never private!)
- `NOSTR_LICENSE_RELAYS` — Comma-separated `wss://` relays used for encrypted license checks
