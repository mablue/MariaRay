import { generatePrivateKeyHex, xOnlyPubkeyHex } from './nostr_crypto.mjs';

const privHex = generatePrivateKeyHex();
const pubHex = xOnlyPubkeyHex(privHex);

console.log('=== MariaRay Nostr Issuer Keypair ===');
console.log('');
console.log('PUBLIC key (safe to put in wallets.txt & app/src/main/assets/wallets.txt):');
console.log(`NOSTR_ISSUER_PUBKEY_HEX=${pubHex}`);
console.log('');
console.log('PRIVATE key (KEEP SECRET! Put ONLY in nostr-issuer/.env on your private machine/server):');
console.log(`NOSTR_ISSUER_PRIVKEY_HEX=${privHex}`);
console.log('');
console.log('WARNING: Never commit NOSTR_ISSUER_PRIVKEY_HEX to Git or put it in the APK.');
