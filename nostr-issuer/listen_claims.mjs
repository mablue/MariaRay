import { decryptMre1, verifyNip01Event, xOnlyPubkeyHex } from './nostr_crypto.mjs';

const privHex = (process.env.NOSTR_ISSUER_PRIVKEY_HEX || '').trim().toLowerCase();
if (!/^[0-9a-f]{64}$/.test(privHex)) {
  console.error('Missing or invalid NOSTR_ISSUER_PRIVKEY_HEX environment variable.');
  process.exit(1);
}

if (typeof WebSocket === 'undefined') {
  console.error('Node 22+ built-in WebSocket is required to listen on Nostr relays.');
  process.exit(1);
}

const issuerPubHex = xOnlyPubkeyHex(privHex);
const relays = (process.env.NOSTR_LICENSE_RELAYS || 'wss://nos.lol,wss://relay.primal.net,wss://relay.damus.io')
  .split(',')
  .map((s) => s.trim())
  .filter((s) => s.startsWith('wss://') || s.startsWith('ws://'));

console.log(`Listening for encrypted MariaRay claims addressed to ${issuerPubHex} ...`);
const seen = new Set();

for (const url of relays) {
  const ws = new WebSocket(url);
  ws.addEventListener('open', () => {
    const subId = 'mr-claims-' + Math.random().toString(16).slice(2, 8);
    ws.send(
      JSON.stringify([
        'REQ',
        subId,
        { kinds: [30078], '#p': [issuerPubHex], '#t': ['mariaray-claim-v1'], limit: 50 }
      ])
    );
    console.log(`[CONNECTED] ${url}`);
  });
  ws.addEventListener('message', (ev) => {
    try {
      const msg = JSON.parse(String(ev.data));
      if (msg[0] !== 'EVENT') return;
      const evt = msg[2];
      if (!evt || seen.has(evt.id)) return;
      seen.add(evt.id);
      if (!verifyNip01Event(evt)) {
        console.warn(`[DROP] Invalid Schnorr signature for event ${evt.id}`);
        return;
      }
      const plain = decryptMre1(evt.content, privHex, evt.pubkey);
      if (!plain) {
        console.warn(`[DROP] Unable to decrypt event ${evt.id}`);
        return;
      }
      console.log(`[CLAIM @ ${url}] event=${evt.id} devPub=${evt.pubkey}`);
      console.log(plain);
    } catch {}
  });
  ws.addEventListener('error', () => console.error(`[ERR] ${url}`));
}
