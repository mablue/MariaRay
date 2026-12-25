import crypto from 'node:crypto';
import { computeLicenseDTag, encryptMre1, signNip01Event, xOnlyPubkeyHex } from './nostr_crypto.mjs';

function arg(name, fallback = '') {
  const idx = process.argv.indexOf(`--${name}`);
  return idx >= 0 && idx + 1 < process.argv.length ? process.argv[idx + 1] : fallback;
}

const privHex = (process.env.NOSTR_ISSUER_PRIVKEY_HEX || '').trim().toLowerCase();
if (!/^[0-9a-f]{64}$/.test(privHex)) {
  console.error('Missing or invalid NOSTR_ISSUER_PRIVKEY_HEX environment variable.');
  process.exit(1);
}

const dev = arg('dev').trim().toUpperCase();
const devPub = arg('dev-pub').trim().toLowerCase();
const plan = arg('plan', 'PRO').trim().toUpperCase();
const days = Number(arg('days', '30'));
const bonusDays = Number(arg('bonus-days', '0'));
const revoked = process.argv.includes('--revoked');
const publish = process.argv.includes('--publish');
const relays = (process.env.NOSTR_LICENSE_RELAYS || 'wss://nos.lol,wss://relay.primal.net,wss://relay.damus.io')
  .split(',')
  .map((s) => s.trim())
  .filter((s) => s.startsWith('wss://') || s.startsWith('ws://'));

if (!/^MR-[A-F0-9]{4}-[A-F0-9]{4}$/.test(dev)) {
  console.error('Usage: node issue_license.mjs --dev MR-XXXX-XXXX --dev-pub <64-hex> [--plan MONTHLY|QUARTERLY|YEARLY] [--days 30] [--bonus-days 0] [--revoked] [--publish]');
  process.exit(1);
}
if (!/^[0-9a-f]{64}$/.test(devPub)) {
  console.error('Missing or invalid --dev-pub <64-hex device Nostr pubkey>');
  process.exit(1);
}

const issuerPubHex = xOnlyPubkeyHex(privHex);
const dTag = computeLicenseDTag(dev, issuerPubHex);
const nowSec = Math.floor(Date.now() / 1000);
const payload = {
  dev,
  plan,
  exp: bonusDays > 0 ? 0 : nowSec + Math.max(1, Math.floor(days)) * 86400,
  bonusDays: Math.max(0, Math.floor(bonusDays)),
  id: crypto.randomBytes(8).toString('hex'),
  revoked
};

const encryptedContent = encryptMre1(JSON.stringify(payload), privHex, devPub);
const event = signNip01Event({
  privHex,
  pubHex: issuerPubHex,
  kind: 30078,
  tags: [
    ['d', dTag],
    ['p', devPub],
    ['t', 'mariaray-lic-v1']
  ],
  content: encryptedContent,
  createdAt: nowSec
});

console.log(JSON.stringify(event, null, 2));

if (publish) {
  if (typeof WebSocket === 'undefined') {
    console.error('Node 22+ built-in WebSocket is required for --publish. Copy the event JSON above to publish manually.');
    process.exit(1);
  }
  await Promise.all(
    relays.map(
      (url) =>
        new Promise((resolve) => {
          const timer = setTimeout(() => {
            console.error(`[TIMEOUT] ${url}`);
            resolve();
          }, 8000);
          try {
            const ws = new WebSocket(url);
            ws.addEventListener('open', () => {
              ws.send(JSON.stringify(['EVENT', event]));
            });
            ws.addEventListener('message', (ev) => {
              try {
                const msg = JSON.parse(String(ev.data));
                if (msg[0] === 'OK' && msg[1] === event.id) {
                  console.error(`[${msg[2] ? 'OK' : 'REJECT'}] ${url} ${msg[3] || ''}`);
                  clearTimeout(timer);
                  ws.close();
                  resolve();
                }
              } catch {}
            });
            ws.addEventListener('error', () => {
              clearTimeout(timer);
              console.error(`[ERR] ${url}`);
              resolve();
            });
          } catch (e) {
            clearTimeout(timer);
            console.error(`[ERR] ${url}: ${e.message}`);
            resolve();
          }
        })
    )
  );
}
