import {b64,utf8,rsaSign} from './security.mjs';
let oauth;
let verifierKeys;
export async function googleJson(url, options = {}) {
  const response = await fetch(url,{...options,signal:AbortSignal.timeout(10000),redirect:'error'});
  if (!response.ok) throw new Error('GOOGLE_UNAVAILABLE');
  return response.json();
}
async function accessToken(env) {
  const now = Math.floor(Date.now()/1000);
  if (oauth?.email === env.GOOGLE_SERVICE_ACCOUNT_EMAIL && oauth.until > now+60) return oauth.token;
  const header = b64(utf8(JSON.stringify({alg:'RS256',typ:'JWT'})));
  const payload = b64(utf8(JSON.stringify({iss:env.GOOGLE_SERVICE_ACCOUNT_EMAIL,scope:'https://www.googleapis.com/auth/playintegrity',aud:'https://oauth2.googleapis.com/token',iat:now,exp:now+3600})));
  const data = `${header}.${payload}`;
  const assertion = `${data}.${await rsaSign(env.GOOGLE_PRIVATE_KEY,data)}`;
  const value = await googleJson('https://oauth2.googleapis.com/token',{
    method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},
    body:new URLSearchParams({grant_type:'urn:ietf:params:oauth:grant-type:jwt-bearer',assertion})
  });
  if (!value.access_token) throw new Error('GOOGLE_UNAVAILABLE');
  oauth = {email:env.GOOGLE_SERVICE_ACCOUNT_EMAIL,token:value.access_token,until:now+Math.min(Number(value.expires_in)||300,3600)};
  return oauth.token;
}
export async function decodeIntegrity(env, token) {
  const value = await googleJson(`https://playintegrity.googleapis.com/v1/${encodeURIComponent(env.PACKAGE_NAME)}:decodeIntegrityToken`,{
    method:'POST',headers:{Authorization:`Bearer ${await accessToken(env)}`,'Content-Type':'application/json'},
    body:JSON.stringify({integrity_token:token})
  });
  if (!value.tokenPayloadExternal) throw new Error('INTEGRITY_REQUEST');
  return value.tokenPayloadExternal;
}
export async function getAdMobKey(keyId) {
  const now = Date.now();
  if (!verifierKeys || verifierKeys.until < now || (!verifierKeys.keys.has(keyId) && now-verifierKeys.fetched > 60000)) {
    const value = await googleJson('https://www.gstatic.com/admob/reward/verifier-keys.json');
    if (!Array.isArray(value.keys) || !value.keys.length) throw new Error('GOOGLE_UNAVAILABLE');
    verifierKeys = {keys:new Map(value.keys.map(k=>[String(k.keyId),k.pem])),until:now+3600000,fetched:now};
  }
  const key = verifierKeys.keys.get(keyId);
  if (!key) throw new Error('UNKNOWN_ADMOB_KEY');
  return key;
}
