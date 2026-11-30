const encoder = new TextEncoder();
export const utf8 = value => encoder.encode(value);
export const b64 = bytes => btoa(String.fromCharCode(...new Uint8Array(bytes))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
export function unb64(value) {
  if (typeof value !== 'string' || !/^[A-Za-z0-9_-]+={0,2}$/.test(value)) throw new Error('BAD_BASE64');
  return Uint8Array.from(atob(value.replace(/-/g, '+').replace(/_/g, '/')), c => c.charCodeAt(0));
}
export const hash = async text => b64(await crypto.subtle.digest('SHA-256', utf8(text)));
export const hex = bytes => [...bytes].map(x => x.toString(16).padStart(2, '0')).join('').toUpperCase();
export function pemBytes(pem) {
  return Uint8Array.from(atob(pem.replace(/-----[^-]+-----|\s/g, '')), c => c.charCodeAt(0));
}
export function derToRaw(der) {
  let i = 0;
  if (der[i++] !== 0x30 || der[i++] !== der.length - 2) throw new Error('BAD_DER');
  const out = new Uint8Array(64);
  for (let part = 0; part < 2; part++) {
    if (der[i++] !== 2) throw new Error('BAD_DER');
    const length = der[i++];
    if (length < 1 || length > 33 || i + length > der.length || (der[i] & 128)) throw new Error('BAD_DER');
    let value = der.slice(i, i + length); i += length;
    if (value.length > 1 && value[0] === 0) {
      if (!(value[1] & 128)) throw new Error('BAD_DER');
      value = value.slice(1);
    }
    if (value.length > 32) throw new Error('BAD_DER');
    out.set(value, (part + 1) * 32 - value.length);
  }
  if (i !== der.length) throw new Error('BAD_DER');
  return out;
}
export function parseSsv(url) {
  const raw = new URL(url).search.slice(1);
  if (raw.length > 8192) throw new Error('BAD_QUERY');
  const at = raw.indexOf('&signature=');
  if (at < 1) throw new Error('BAD_QUERY');
  const tail = raw.slice(at + 1);
  if (!/^signature=[A-Za-z0-9_%=-]+&key_id=[0-9]+$/.test(tail)) throw new Error('BAD_QUERY');
  const params = new URLSearchParams(raw);
  const seen = new Set();
  for (const [key] of params) {
    if (seen.has(key)) throw new Error('DUPLICATE_PARAMETER');
    seen.add(key);
  }
  for (const key of ['ad_unit','custom_data','user_id','reward_amount','reward_item','timestamp','transaction_id']) {
    if (!params.get(key)) throw new Error('MISSING_PARAMETER');
  }
  return { data: utf8(raw.slice(0, at)), signature: derToRaw(unb64(params.get('signature'))), keyId: params.get('key_id'), params };
}
export async function verifySsv(parsed, spki) {
  const key = await crypto.subtle.importKey('spki', pemBytes(spki), {name:'ECDSA',namedCurve:'P-256'}, false, ['verify']);
  return crypto.subtle.verify({name:'ECDSA',hash:'SHA-256'}, key, parsed.signature, parsed.data);
}
async function macKey(secret) {
  if (!secret || secret.length < 43) throw new Error('SERVER_CONFIGURATION');
  return crypto.subtle.importKey('raw', utf8(secret), {name:'HMAC',hash:'SHA-256'}, false, ['sign','verify']);
}
export async function challenge(secret, sub, now) {
  const payload = b64(utf8(JSON.stringify({sub,id:crypto.randomUUID(),iat:now,exp:now+120000})));
  return `${payload}.${b64(await crypto.subtle.sign('HMAC', await macKey(secret), utf8(payload)))}`;
}
export async function checkChallenge(token, secret, sub, now) {
  const parts = typeof token === 'string' ? token.split('.') : [];
  if (parts.length !== 2 || !(await crypto.subtle.verify('HMAC', await macKey(secret), unb64(parts[1]), utf8(parts[0])))) throw new Error('BAD_CHALLENGE');
  const value = JSON.parse(new TextDecoder().decode(unb64(parts[0])));
  if (value.sub !== sub || !Number.isSafeInteger(value.iat) || value.iat > now+5000 || value.exp < now || value.exp !== value.iat+120000 || !/^[0-9a-f-]{36}$/.test(value.id)) throw new Error('BAD_CHALLENGE');
  return value;
}
export function checkVerdict(payload, env, requestHash, now) {
  const r = payload?.requestDetails;
  const a = payload?.appIntegrity;
  const ts = Number(r?.timestampMillis);
  const certs = String(env.CERTIFICATE_SHA256).split(',').map(x => x.replace(/:/g,'').trim().toUpperCase());
  const matching = (a?.certificateSha256Digest || []).some(x => certs.includes(hex(unb64(x))));
  if (r?.requestPackageName !== env.PACKAGE_NAME || r?.requestHash !== requestHash || !Number.isSafeInteger(ts) || ts < now-120000 || ts > now+30000) throw new Error('INTEGRITY_REQUEST');
  if (a?.appRecognitionVerdict !== 'PLAY_RECOGNIZED' || a.packageName !== env.PACKAGE_NAME || !matching || !/^\d+$/.test(String(a.versionCode)) || BigInt(a.versionCode) < BigInt(env.MIN_VERSION_CODE)) throw new Error('APP_NOT_RECOGNIZED');
  if (payload.accountDetails?.appLicensingVerdict !== 'LICENSED') throw new Error('PLAY_LICENSE_REQUIRED');
  const deviceOk = (payload.deviceIntegrity?.deviceRecognitionVerdict || []).includes('MEETS_DEVICE_INTEGRITY');
  if (env.DEVICE_POLICY === 'DEVICE_REQUIRED' && !deviceOk) throw new Error('DEVICE_INTEGRITY_REQUIRED');
  if (!['APP_ONLY','DEVICE_REQUIRED'].includes(env.DEVICE_POLICY)) throw new Error('SERVER_CONFIGURATION');
  return deviceOk;
}
const rsaCache = new Map();
export async function rsaSign(pem, data) {
  let key = rsaCache.get(pem);
  if (!key) {
    key = await crypto.subtle.importKey('pkcs8', pemBytes(pem), {name:'RSASSA-PKCS1-v1_5',hash:'SHA-256'}, false, ['sign']);
    if (rsaCache.size > 3) rsaCache.clear();
    rsaCache.set(pem,key);
  }
  return b64(await crypto.subtle.sign('RSASSA-PKCS1-v1_5',key,utf8(data)));
}
export async function signReceipt(env, payload) {
  const data = b64(utf8(JSON.stringify(payload)));
  return {payload:data,signature:await rsaSign(env.RECEIPT_PRIVATE_KEY,data)};
}
