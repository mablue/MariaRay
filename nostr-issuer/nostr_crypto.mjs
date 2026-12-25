import crypto from 'node:crypto';

// secp256k1 parameters (identical to Secp256k1Schnorr.kt)
const P = 0xFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2Fn;
const N = 0xFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141n;
const GX = 0x79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798n;
const GY = 0x483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8n;
const SQRT_EXP = (P + 1n) >> 2n;
const KDF_DOMAIN = Buffer.from('mariaray-nostr-ecdh-v1', 'utf8');
const AAD_BYTES = Buffer.from('mariaray-mre1', 'utf8');
const ENVELOPE_PREFIX = 'MRE1:';

function mod(a, m) {
  const r = a % m;
  return r >= 0n ? r : r + m;
}

function modPow(base, exp, modulus) {
  let result = 1n;
  let b = mod(base, modulus);
  let e = exp;
  while (e > 0n) {
    if (e & 1n) result = (result * b) % modulus;
    e >>= 1n;
    b = (b * b) % modulus;
  }
  return result;
}

function modInverse(a, modulus) {
  let t = 0n, newT = 1n;
  let r = modulus, newR = mod(a, modulus);
  while (newR !== 0n) {
    const q = r / newR;
    [t, newT] = [newT, t - q * newT];
    [r, newR] = [newR, r - q * newR];
  }
  if (r > 1n) return null;
  return t < 0n ? t + modulus : t;
}

function bytesToBigInt(buf) {
  return BigInt('0x' + (buf.length ? buf.toString('hex') : '0'));
}

function bigIntToBytes32(n) {
  return Buffer.from(n.toString(16).padStart(64, '0'), 'hex');
}

function sha256(buf) {
  return crypto.createHash('sha256').update(buf).digest();
}

function taggedHash(tag, msg) {
  const tagHash = sha256(Buffer.from(tag, 'utf8'));
  return sha256(Buffer.concat([tagHash, tagHash, msg]));
}

function liftX(x) {
  if (x < 0n || x >= P) return null;
  const ySq = mod(modPow(x, 3n, P) + 7n, P);
  const y = modPow(ySq, SQRT_EXP, P);
  if (modPow(y, 2n, P) !== ySq) return null;
  const evenY = (y & 1n) === 0n ? y : P - y;
  return { x, y: evenY };
}

function pointAdd(p1, p2) {
  if (!p1) return p2;
  if (!p2) return p1;
  let lambda;
  if (p1.x === p2.x) {
    if (p1.y !== p2.y || p1.y === 0n) return null;
    const num = mod(3n * p1.x * p1.x, P);
    const den = modInverse(2n * p1.y, P);
    if (den === null) return null;
    lambda = mod(num * den, P);
  } else {
    const num = mod(p2.y - p1.y, P);
    const den = modInverse(p2.x - p1.x, P);
    if (den === null) return null;
    lambda = mod(num * den, P);
  }
  const x3 = mod(lambda * lambda - p1.x - p2.x, P);
  const y3 = mod(lambda * (p1.x - x3) - p1.y, P);
  return { x: x3, y: y3 };
}

function pointMul(scalar, base) {
  let k = mod(scalar, N);
  if (k === 0n) return null;
  let res = null;
  let cur = base;
  while (k > 0n) {
    if (k & 1n) res = pointAdd(res, cur);
    cur = pointAdd(cur, cur);
    k >>= 1n;
  }
  return res;
}

const G = { x: GX, y: GY };

export function generatePrivateKeyHex() {
  while (true) {
    const buf = crypto.randomBytes(32);
    const d = bytesToBigInt(buf);
    if (d > 0n && d < N) return buf.toString('hex');
  }
}

export function xOnlyPubkeyHex(privHex) {
  const priv = Buffer.from(privHex.trim(), 'hex');
  const d = bytesToBigInt(priv);
  if (priv.length !== 32 || d <= 0n || d >= N) throw new Error('Invalid private key');
  const p = pointMul(d, G);
  if (!p) throw new Error('Invalid public key point');
  return bigIntToBytes32(p.x).toString('hex');
}

export function schnorrSign(msg32, privHex) {
  const priv = Buffer.from(privHex.trim(), 'hex');
  const dPrime = bytesToBigInt(priv);
  if (priv.length !== 32 || dPrime <= 0n || dPrime >= N) throw new Error('Invalid private key');
  const p = pointMul(dPrime, G);
  const d = (p.y & 1n) === 0n ? dPrime : N - dPrime;
  const pxBytes = bigIntToBytes32(p.x);
  for (let i = 0; i < 4; i++) {
    const auxHash = taggedHash('BIP0340/aux', crypto.randomBytes(32));
    const dBytes = bigIntToBytes32(d);
    const t = Buffer.alloc(32);
    for (let j = 0; j < 32; j++) t[j] = dBytes[j] ^ auxHash[j];
    const rand = taggedHash('BIP0340/nonce', Buffer.concat([t, pxBytes, msg32]));
    const kPrime = mod(bytesToBigInt(rand), N);
    if (kPrime === 0n) continue;
    const rPoint = pointMul(kPrime, G);
    const k = (rPoint.y & 1n) === 0n ? kPrime : N - kPrime;
    const rxBytes = bigIntToBytes32(rPoint.x);
    const e = mod(bytesToBigInt(taggedHash('BIP0340/challenge', Buffer.concat([rxBytes, pxBytes, msg32]))), N);
    const s = mod(k + e * d, N);
    return Buffer.concat([rxBytes, bigIntToBytes32(s)]).toString('hex');
  }
  throw new Error('Schnorr signing failed');
}

export function schnorrVerify(pubHex, msg32, sigHex) {
  try {
    const pub = Buffer.from(pubHex.trim(), 'hex');
    const sig = Buffer.from(sigHex.trim(), 'hex');
    if (pub.length !== 32 || msg32.length !== 32 || sig.length !== 64) return false;
    const p = liftX(bytesToBigInt(pub));
    if (!p) return false;
    const rBytes = sig.subarray(0, 32);
    const r = bytesToBigInt(rBytes);
    const s = bytesToBigInt(sig.subarray(32, 64));
    if (r >= P || s >= N) return false;
    const e = mod(bytesToBigInt(taggedHash('BIP0340/challenge', Buffer.concat([rBytes, pub, msg32]))), N);
    const sG = pointMul(s, G);
    const negEP = pointMul(mod(N - e, N), p);
    const rPoint = pointAdd(sG, negEP);
    if (!rPoint || (rPoint.y & 1n) !== 0n) return false;
    return rPoint.x === r;
  } catch {
    return false;
  }
}

export function ecdhSharedX(privHex, peerPubHex) {
  const priv = Buffer.from(privHex.trim(), 'hex');
  const peerPub = Buffer.from(peerPubHex.trim(), 'hex');
  if (priv.length !== 32 || peerPub.length !== 32) throw new Error('Invalid ECDH key length');
  const d = bytesToBigInt(priv);
  if (d <= 0n || d >= N) throw new Error('Invalid private key');
  const pt = liftX(bytesToBigInt(peerPub));
  if (!pt) throw new Error('Invalid peer public key');
  const shared = pointMul(d, pt);
  if (!shared) throw new Error('ECDH point multiplication failed');
  return bigIntToBytes32(shared.x);
}

function deriveAesKey(sharedX32, nonce12) {
  return sha256(Buffer.concat([KDF_DOMAIN, sharedX32, nonce12]));
}

export function encryptMre1(plaintext, myPrivHex, peerPubHex) {
  const sharedX = ecdhSharedX(myPrivHex, peerPubHex);
  const nonce = crypto.randomBytes(12);
  const key = deriveAesKey(sharedX, nonce);
  const cipher = crypto.createCipheriv('aes-256-gcm', key, nonce);
  cipher.setAAD(AAD_BYTES);
  const ct = Buffer.concat([cipher.update(plaintext, 'utf8'), cipher.final(), cipher.getAuthTag()]);
  return `${ENVELOPE_PREFIX}${nonce.toString('base64url')}:${ct.toString('base64url')}`;
}

export function decryptMre1(envelope, myPrivHex, peerPubHex) {
  const trimmed = String(envelope || '').trim();
  if (!trimmed.startsWith(ENVELOPE_PREFIX)) return null;
  const parts = trimmed.slice(ENVELOPE_PREFIX.length).split(':');
  if (parts.length !== 2) return null;
  try {
    const sharedX = ecdhSharedX(myPrivHex, peerPubHex);
    const nonce = Buffer.from(parts[0], 'base64url');
    const ctAndTag = Buffer.from(parts[1], 'base64url');
    if (nonce.length !== 12 || ctAndTag.length <= 16) return null;
    const key = deriveAesKey(sharedX, nonce);
    const decipher = crypto.createDecipheriv('aes-256-gcm', key, nonce);
    decipher.setAAD(AAD_BYTES);
    decipher.setAuthTag(ctAndTag.subarray(ctAndTag.length - 16));
    const plain = Buffer.concat([decipher.update(ctAndTag.subarray(0, ctAndTag.length - 16)), decipher.final()]);
    return plain.toString('utf8');
  } catch {
    return null;
  }
}

export function computeLicenseDTag(deviceCode, issuerPubHex) {
  const input = `mr-lic-d:${deviceCode.trim().toUpperCase()}:${issuerPubHex.trim().toLowerCase()}`;
  return sha256(Buffer.from(input, 'utf8')).toString('hex').slice(0, 32);
}

export function verifyNip01Event(evt) {
  if (!evt || typeof evt !== 'object') return false;
  const id = String(evt.id || '').toLowerCase();
  const pubkey = String(evt.pubkey || '').toLowerCase();
  const sig = String(evt.sig || '').toLowerCase();
  if (id.length !== 64 || pubkey.length !== 64 || sig.length !== 128) return false;
  const canonical = JSON.stringify([0, pubkey, evt.created_at, evt.kind, evt.tags || [], evt.content || '']);
  const idBytes = sha256(Buffer.from(canonical, 'utf8'));
  if (idBytes.toString('hex') !== id) return false;
  return schnorrVerify(pubkey, idBytes, sig);
}

export function signNip01Event({ privHex, pubHex, kind, tags, content, createdAt = Math.floor(Date.now() / 1000) }) {
  const cleanPub = pubHex.trim().toLowerCase();
  const canonical = JSON.stringify([0, cleanPub, createdAt, kind, tags, content]);
  const idBytes = sha256(Buffer.from(canonical, 'utf8'));
  const id = idBytes.toString('hex');
  const sig = schnorrSign(idBytes, privHex);
  return { id, pubkey: cleanPub, created_at: createdAt, kind, tags, content, sig };
}
