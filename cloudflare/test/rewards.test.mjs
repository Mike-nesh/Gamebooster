import test from 'node:test';
import assert from 'node:assert/strict';
import {DatabaseSync} from 'node:sqlite';
import {readFileSync,readdirSync} from 'node:fs';
import {generateKeyPairSync,sign,verify,randomBytes} from 'node:crypto';
import worker from '../src/index.mjs';
import {parseSsv,verifySsv,b64,hash,challenge,checkChallenge,checkVerdict,signReceipt,derToRaw} from '../src/security.mjs';
const rsa=generateKeyPairSync('rsa',{modulusLength:2048,privateKeyEncoding:{type:'pkcs8',format:'pem'},publicKeyEncoding:{type:'spki',format:'pem'}});
const ec=generateKeyPairSync('ec',{namedCurve:'prime256v1',privateKeyEncoding:{type:'pkcs8',format:'pem'},publicKeyEncoding:{type:'spki',format:'pem'}});
const cert=randomBytes(32);
const baseEnv={PACKAGE_NAME:'com.thapp.gamebooster',ADMOB_AD_UNIT:'ca-app-pub-1111111111111111/2222222222',ADMOB_REWARD_ITEM:'vip_hour',CERTIFICATE_SHA256:cert.toString('hex'),MIN_VERSION_CODE:'1',DEVICE_POLICY:'APP_ONLY',CHALLENGE_SECRET:randomBytes(32).toString('base64url'),RECEIPT_PRIVATE_KEY:rsa.privateKey,GOOGLE_PRIVATE_KEY:rsa.privateKey,GOOGLE_SERVICE_ACCOUNT_EMAIL:'test@example.invalid',API_LIMITER:{async limit(){return {success:true};}}};
function database(migrate=true) {
  const db=new DatabaseSync(':memory:');db.exec('PRAGMA foreign_keys=ON');
  for(const file of readdirSync(new URL('../migrations/',import.meta.url)).filter(f=>f.endsWith('.sql') && (migrate || f==='0001_rewards.sql')).sort()) db.exec(readFileSync(new URL('../migrations/'+file,import.meta.url),'utf8'));
  const prepare=(sql,args=[])=>({sql,args,bind(...args){return prepare(sql,args);},async first(){return db.prepare(sql).get(...args)||null;},async run(){return db.prepare(sql).run(...args);}});
  return {raw:db,prepare,async batch(statements){db.exec('BEGIN');try{const out=statements.map(s=>db.prepare(s.sql).run(...s.args));db.exec('COMMIT');return out;}catch(e){db.exec('ROLLBACK');throw e;}}};
}
function verdict(requestHash,now=Date.now()) {
  return {requestDetails:{requestPackageName:baseEnv.PACKAGE_NAME,requestHash,timestampMillis:String(now)},appIntegrity:{appRecognitionVerdict:'PLAY_RECOGNIZED',packageName:baseEnv.PACKAGE_NAME,certificateSha256Digest:[cert.toString('base64url')],versionCode:'1'},accountDetails:{appLicensingVerdict:'LICENSED'},deviceIntegrity:{deviceRecognitionVerdict:[]}};
}
const bearer=randomBytes(32).toString('base64url');const sub=await hash(bearer);let googlePayload;
const originalFetch=globalThis.fetch;
globalThis.fetch=async url=>{
  if(String(url).includes('verifier-keys'))return Response.json({keys:[{keyId:1,pem:ec.publicKey}]});
  if(String(url).includes('oauth2.googleapis'))return Response.json({access_token:'test-oauth',expires_in:3600});
  if(String(url).includes('decodeIntegrityToken'))return Response.json({tokenPayloadExternal:googlePayload});
  throw new Error(`Unexpected network request: ${url}`);
};
process.on('exit',()=>{globalThis.fetch=originalFetch;});
const nonce=()=>randomBytes(32).toString('base64url');
async function call(env,path,payload,auth=bearer) {
  const headers={Authorization:`Bearer ${auth}`,'CF-Connecting-IP':'192.0.2.1'};
  if(payload!==undefined)headers['Content-Type']='application/json';
  return worker.fetch(new Request(`https://rewards.example${path}`,{method:payload===undefined?'GET':'POST',headers,body:payload===undefined?undefined:JSON.stringify(payload)}),env);
}
async function prepare(env) {
  const c=await(await call(env,'/v1/challenge',{})).json();googlePayload=verdict(await hash(c.challenge));
  const r=await call(env,'/v1/prepare',{challenge:c.challenge,integrityToken:'test-integrity-token',nonce:nonce()});
  return {status:r.status,value:await r.json()};
}
function ssv(id,{tx=randomBytes(16).toString('hex'),user=sub,amount='1',unit=baseEnv.ADMOB_AD_UNIT,event=Date.now(),item='vip_hour'}={}) {
  const query=new URLSearchParams({ad_network:'5450213213286189855',ad_unit:unit,custom_data:id,reward_amount:amount,reward_item:item,timestamp:String(event),transaction_id:tx,user_id:user}).toString();
  return `https://rewards.example/admob/ssv?${query}&signature=${sign('sha256',Buffer.from(query),ec.privateKey).toString('base64url')}&key_id=1`;
}
const callback=(env,url)=>worker.fetch(new Request(url),env);
function receipt(e){assert.equal(verify('sha256',Buffer.from(e.payload),rsa.publicKey,Buffer.from(e.signature,'base64url')),true);return JSON.parse(Buffer.from(e.payload,'base64url'));}
const setup=()=>({...baseEnv,DB:database()});

test('SSV validates original bytes and rejects tampering',async()=>{
 const url=ssv(crypto.randomUUID());assert.equal(await verifySsv(parseSsv(url),ec.publicKey),true);
 assert.equal(await verifySsv(parseSsv(url.replace('reward_amount=1','reward_amount=9')),ec.publicKey),false);
});
test('SSV rejects duplicate parameters and suffix injection',()=>{
 const url=ssv(crypto.randomUUID());assert.throws(()=>parseSsv(url.replace('&signature=','&reward_amount=9&signature=')),/DUPLICATE/);assert.throws(()=>parseSsv(url+'&extra=1'),/BAD_QUERY/);
});
test('DER parser rejects malformed or trailing bytes',()=>{
 assert.throws(()=>derToRaw(Uint8Array.of(0x30,0,1)),/BAD_DER/);assert.throws(()=>derToRaw(Uint8Array.of(0x30,6,2,1,128,2,1,1)),/BAD_DER/);
});
test('challenge binds identity, expiry and MAC',async()=>{
 const now=Date.now(),token=await challenge(baseEnv.CHALLENGE_SECRET,sub,now);
 assert.equal((await checkChallenge(token,baseEnv.CHALLENGE_SECRET,sub,now)).sub,sub);
 await assert.rejects(checkChallenge(token,baseEnv.CHALLENGE_SECRET,'other',now));await assert.rejects(checkChallenge(token,baseEnv.CHALLENGE_SECRET,sub,now+120001));await assert.rejects(checkChallenge('x'+token,baseEnv.CHALLENGE_SECRET,sub,now));
});
test('APP_ONLY does not assert device integrity; DEVICE_REQUIRED enforces it',()=>{
 assert.equal(checkVerdict(verdict('hash'),baseEnv,'hash',Date.now()),false);
 assert.throws(()=>checkVerdict(verdict('hash'),{...baseEnv,DEVICE_POLICY:'DEVICE_REQUIRED'},'hash',Date.now()),/DEVICE_INTEGRITY/);
});
test('Integrity rejects substituted request, stale token, certificate, license and version',()=>{
 assert.throws(()=>checkVerdict(verdict('hash'),baseEnv,'different',Date.now()),/INTEGRITY_REQUEST/);
 assert.throws(()=>checkVerdict(verdict('hash',Date.now()-180000),baseEnv,'hash',Date.now()),/INTEGRITY_REQUEST/);
 for(const mutate of [p=>p.appIntegrity.certificateSha256Digest=[b64(randomBytes(32))],p=>p.appIntegrity.appRecognitionVerdict='UNEVALUATED',p=>p.appIntegrity.versionCode='NaN',p=>p.appIntegrity.versionCode='0',p=>p.accountDetails.appLicensingVerdict='UNLICENSED']){
  const p=verdict('hash');mutate(p);assert.throws(()=>checkVerdict(p,baseEnv,'hash',Date.now()));
 }
});
test('receipt signature covers subject, nonce and full balance',async()=>{
 const e=await signReceipt(baseEnv,{sub,nonce:nonce(),expiresAtMs:123});assert.equal(receipt(e).expiresAtMs,123);
 assert.equal(verify('sha256',Buffer.from(e.payload+'A'),rsa.publicKey,Buffer.from(e.signature,'base64url')),false);
});
test('full challenge / prepare / SSV / status grants two hours, duplicate is idempotent',async()=>{
 const env=setup(),p=await prepare(env);assert.equal(p.status,200);assert.equal(receipt(p.value.receipt).totalAds,0);
 const url=ssv(p.value.intentId);assert.equal((await callback(env,url)).status,200);
 const n=nonce(),s=receipt(await(await call(env,`/v1/status?nonce=${n}&intentId=${p.value.intentId}`)).json());
 assert.equal(s.nonce,n);assert.equal(s.totalAds,1);assert.equal(s.intentState,'granted');assert.equal(s.expiresAtMs-s.lastGrantMs,7200000);assert.equal(s.pendingIntentId,'');assert.equal(s.appVerified,true);
 assert.equal((await callback(env,url)).status,200);assert.equal((await env.DB.prepare('SELECT total_ads FROM users WHERE id=?').bind(sub).first()).total_ads,1);
});
test('two transactions for same intent do not double credit',async()=>{
 const env=setup(),p=await prepare(env),responses=await Promise.all([callback(env,ssv(p.value.intentId)),callback(env,ssv(p.value.intentId))]);assert.ok(responses.every(r=>r.status===200));assert.equal((await env.DB.prepare('SELECT total_ads FROM users WHERE id=?').bind(sub).first()).total_ads,1);
});
test('callback rejects wrong user, amount, ad unit, item, timestamp and intent',async()=>{
 const env=setup(),p=await prepare(env);
 for(const options of [{user:nonce()},{amount:'2'},{unit:'ca-app-pub-1111111111111111/9999999999'},{item:'other'},{event:Date.now()+120000}])assert.equal((await callback(env,ssv(p.value.intentId,options))).status,400);
 assert.equal((await callback(env,ssv(crypto.randomUUID()))).status,400);assert.equal((await env.DB.prepare('SELECT total_ads FROM users WHERE id=?').bind(sub).first()).total_ads,0);
});
test('SQL blocks simultaneous pending reservations',async()=>{
 const env=setup();assert.equal((await prepare(env)).status,200);const p=await prepare(env);assert.equal(p.status,409);assert.equal(p.value.error,'PENDING_REWARD');
});
test('dismiss releases UI reservation but valid delayed SSV still grants once',async()=>{
 const env=setup(),p=await prepare(env);assert.equal((await call(env,'/v1/cancel',{intentId:p.value.intentId,nonce:nonce()})).status,200);assert.equal((await prepare(env)).status,200);const url=ssv(p.value.intentId);assert.equal((await callback(env,url)).status,200);assert.equal((await callback(env,url)).status,200);assert.equal((await env.DB.prepare('SELECT total_ads FROM users WHERE id=?').bind(sub).first()).total_ads,1);
});
test('cancel racing after SSV preserves earned reward',async()=>{
 const env=setup(),p=await prepare(env);await callback(env,ssv(p.value.intentId));const s=receipt(await(await call(env,'/v1/cancel',{intentId:p.value.intentId,nonce:nonce()})).json());assert.equal(s.totalAds,1);assert.equal(s.intentState,'granted');
});
test('status recovers balance without receiving local SDK callback',async()=>{
 const env=setup(),p=await prepare(env);await callback(env,ssv(p.value.intentId));const s=receipt(await(await call(env,`/v1/status?nonce=${nonce()}`)).json());assert.equal(s.totalAds,1);assert.ok(s.expiresAtMs>Date.now());
});
test('server enforces 24h cap and never offers partial rewards',async()=>{
 const env=setup(),now=Date.now();await env.DB.prepare('INSERT INTO users(id,expires_ms,created_ms) VALUES(?,?,?)').bind(sub,now+24*3600000,now).run();assert.equal((await prepare(env)).value.error,'VIP_CAP');
});
test('daily quota cannot be reset with local counters',async()=>{
 const env=setup(),now=Date.now(),day=Math.floor(now/86400000);await env.DB.prepare('INSERT INTO users(id,created_ms) VALUES(?,?)').bind(sub,now).run();
 for(let i=0;i<12;i++)await env.DB.prepare('INSERT INTO intents(id,user_id,ad_unit,created_ms,show_until_ms,accept_until_ms,day,device_ok,state) VALUES(?,?,?,?,?,?,?,?,?)').bind(crypto.randomUUID(),sub,baseEnv.ADMOB_AD_UNIT,now,now+3600000,now+86400000,day,0,'granted').run();
 assert.equal((await prepare(env)).value.error,'DAILY_LIMIT');
});
test('server enforces post-reward cooldown',async()=>{
 const env=setup(),p=await prepare(env);await callback(env,ssv(p.value.intentId));assert.equal((await prepare(env)).value.error,'COOLDOWN');
});
test('other installation cannot read reward balance',async()=>{
 const env=setup(),p=await prepare(env);await callback(env,ssv(p.value.intentId));const s=receipt(await(await call(env,`/v1/status?nonce=${nonce()}&intentId=${p.value.intentId}`,undefined,nonce())).json());assert.equal(s.totalAds,0);assert.equal(s.intentState,'none');
});
test('missing configuration, invalid authentication and HTTP fail closed',async()=>{
 assert.equal((await call({...setup(),RECEIPT_PRIVATE_KEY:''},'/v1/challenge',{})).status,503);assert.equal((await call(setup(),'/v1/challenge',{},'bad')).status,401);assert.equal((await worker.fetch(new Request('http://rewards.example/v1/status'),setup())).status,400);
});
test('API rate limit never blocks authentic callback on same IP',async()=>{
 const env=setup(),p=await prepare(env);env.API_LIMITER={async limit(){return {success:false};}};assert.equal((await call(env,'/v1/challenge',{})).status,429);assert.equal((await callback(env,ssv(p.value.intentId))).status,200);
});
test('delayed callback within reservation grants two hours from confirmation',async()=>{
 const env=setup(),p=await prepare(env),t=Date.now()-7200000;env.DB.raw.prepare('UPDATE intents SET created_ms=?,show_until_ms=?,accept_until_ms=? WHERE id=?').run(t,t+3600000,Date.now()+3600000,p.value.intentId);assert.equal((await callback(env,ssv(p.value.intentId,{event:t+10000}))).status,200);const u=await env.DB.prepare('SELECT * FROM users WHERE id=?').bind(sub).first();assert.equal(u.expires_ms-u.last_grant_ms,7200000);
});
test('expired reservation rejects callback and releases capacity',async()=>{
 const env=setup(),p=await prepare(env);env.DB.raw.prepare('UPDATE intents SET accept_until_ms=? WHERE id=?').run(Date.now()-1,p.value.intentId);
 assert.equal((await callback(env,ssv(p.value.intentId))).status,400);assert.equal((await prepare(env)).status,200);
});
test('storage failure returns retryable error without acknowledging grant',async()=>{
 const env=setup(),p=await prepare(env),original=env.DB.prepare;env.DB.prepare=sql=>{if(sql.startsWith('INSERT INTO transactions'))throw new Error('storage unavailable');return original(sql);};assert.equal((await callback(env,ssv(p.value.intentId))).status,503);
});
test('cleanup preserves recent transactions and balance',async()=>{
 const env=setup(),p=await prepare(env);await callback(env,ssv(p.value.intentId));await worker.scheduled(null,env);assert.equal((await env.DB.prepare('SELECT * FROM users WHERE id=?').bind(sub).first()).total_ads,1);assert.equal((await env.DB.prepare('SELECT COUNT(*) AS n FROM transactions').first()).n,1);
});
test('abandoned reservation releases UI lock after two minutes, delayed SSV is preserved',async()=>{
 const env=setup(),p=await prepare(env),before=Date.now;
 const created=env.DB.raw.prepare('SELECT created_ms,block_until_ms,accept_until_ms FROM intents WHERE id=?').get(p.value.intentId);
 assert.equal(created.block_until_ms-created.created_ms,120000);
 assert.equal(created.accept_until_ms-created.created_ms,86400000);
 try {
  Date.now=()=>created.created_ms+120001;
  const s=receipt(await(await call(env,`/v1/status?nonce=${nonce()}`)).json());assert.equal(s.pendingIntentId,'');
  assert.equal((await prepare(env)).status,200);
  assert.equal((await callback(env,ssv(p.value.intentId,{event:created.created_ms+10000}))).status,200);
 } finally {Date.now=before;}
});
test('presentation extends lock once and cannot be revived after expiration',async()=>{
 const env=setup(),p=await prepare(env),before=Date.now;
 const initial=env.DB.raw.prepare('SELECT created_ms FROM intents WHERE id=?').get(p.value.intentId).created_ms;
 try {
  Date.now=()=>initial+1000;
  let response=await call(env,'/v1/present',{intentId:p.value.intentId,nonce:nonce()});assert.equal(response.status,200);
  const until=receipt(await response.json()).pendingUntilMs;assert.equal(until,initial+601000);
  Date.now=()=>initial+2000;
  response=await call(env,'/v1/present',{intentId:p.value.intentId,nonce:nonce()});assert.equal(receipt(await response.json()).pendingUntilMs,until);
  assert.equal((await prepare(env)).status,409);
  Date.now=()=>until+1;
  assert.equal((await call(env,'/v1/present',{intentId:p.value.intentId,nonce:nonce()})).status,400);
  assert.equal((await prepare(env)).status,200);
 } finally {Date.now=before;}
});
test('other installation cannot mark or close another reservation',async()=>{
 const env=setup(),p=await prepare(env);
 assert.equal((await call(env,'/v1/present',{intentId:p.value.intentId,nonce:nonce()},nonce())).status,400);
 await call(env,'/v1/cancel',{intentId:p.value.intentId,nonce:nonce()},nonce());
 assert.equal((await prepare(env)).status,409);
});
test('late outstanding rewards reserve VIP capacity and cannot exceed 24 hours',async()=>{
 const env=setup(),now=Date.now();env.DB.raw.prepare('INSERT INTO users(id,expires_ms,created_ms) VALUES(?,?,?)').run(sub,now+20*3600000,now);
 const a=await prepare(env);await call(env,'/v1/cancel',{intentId:a.value.intentId,nonce:nonce()});
 const b=await prepare(env);assert.equal(b.status,200);await call(env,'/v1/cancel',{intentId:b.value.intentId,nonce:nonce()});
 assert.equal((await prepare(env)).value.error,'VIP_CAP');
 assert.equal((await callback(env,ssv(a.value.intentId))).status,200);assert.equal((await callback(env,ssv(b.value.intentId))).status,200);
 const user=env.DB.raw.prepare('SELECT * FROM users WHERE id=?').get(sub);assert.ok(user.expires_ms-Date.now()<=24*3600000);assert.equal(user.total_ads,2);
});
test('repeated dismiss does not bypass daily reservation quota',async()=>{
 const env=setup();for(let i=0;i<12;i++) {
  const p=await prepare(env);assert.equal(p.status,200);
  await call(env,'/v1/cancel',{intentId:p.value.intentId,nonce:nonce()});
 }
 assert.equal((await prepare(env)).value.error,'DAILY_LIMIT');
});
test('upgrade preserves legacy pending and cancelled rewards',async()=>{
 const db=new DatabaseSync(':memory:');db.exec(readFileSync(new URL('../migrations/0001_rewards.sql',import.meta.url),'utf8'));
 const now=Date.now();db.prepare('INSERT INTO users(id,created_ms) VALUES(?,?)').run(sub,now);
 const id=crypto.randomUUID();db.prepare('INSERT INTO intents(id,user_id,ad_unit,created_ms,show_until_ms,accept_until_ms,day,device_ok) VALUES(?,?,?,?,?,?,?,?)').run(id,sub,baseEnv.ADMOB_AD_UNIT,now-3600000,now+1000,now+86400000,Math.floor(now/86400000),0);
 db.exec(readFileSync(new URL('../migrations/0002_reward_lifecycle.sql',import.meta.url),'utf8'));
 assert.ok(db.prepare('SELECT block_until_ms FROM intents WHERE id=?').get(id).block_until_ms<now);
 db.prepare("UPDATE intents SET state='cancelled' WHERE id=?").run(id);
 db.prepare('INSERT INTO transactions VALUES(?,?,?,?,?)').run('tx',id,sub,now,now);
 assert.equal(db.prepare('SELECT total_ads FROM users WHERE id=?').get(sub).total_ads,1);
});

test('legacy cancelled attempts above new daily quota still return a valid receipt',async()=>{
 const env={...baseEnv,DB:database(false)},now=Date.now();
 env.DB.raw.prepare('INSERT INTO users(id,created_ms) VALUES(?,?)').run(sub,now);
 for(let i=0;i<30;i++)env.DB.raw.prepare("INSERT INTO intents(id,user_id,ad_unit,created_ms,show_until_ms,accept_until_ms,day,device_ok,state) VALUES(?,?,?,?,?,?,?,?,'cancelled')").run(crypto.randomUUID(),sub,baseEnv.ADMOB_AD_UNIT,now,now+3600000,now+86400000,Math.floor(now/86400000),0);
 env.DB.raw.exec(readFileSync(new URL('../migrations/0002_reward_lifecycle.sql',import.meta.url),'utf8'));
 const response=await call(env,`/v1/status?nonce=${nonce()}`);assert.equal(response.status,200);assert.equal(receipt(await response.json()).adsToday,12);
 assert.equal((await prepare(env)).value.error,'DAILY_LIMIT');
});


test('rotating a client bearer does not reset the origin abuse quota',async()=>{
 const env=setup(),counts=new Map();
 env.API_LIMITER={async limit({key}) { const n=(counts.get(key)||0)+1;counts.set(key,n);return {success:n<=1}; }};
 const first=await call(env,'/v1/challenge',{},randomBytes(32).toString('base64url'));
 const rotated=await call(env,'/v1/challenge',{},randomBytes(32).toString('base64url'));
 assert.equal(first.status,200);assert.equal(rotated.status,429);
 assert.equal([...counts.keys()].filter(k=>k.startsWith('origin:')).length,1);
});

// New public plan assertions (2h per confirmed ad, 12 ads/day, max 24h).
test('2h plan accepts exactly 22h balance and rejects above 22h',async()=>{
  const now=Date.now();
  const env=setup();
  await env.DB.prepare('INSERT INTO users(id,expires_ms,created_ms) VALUES(?,?,?)').bind(sub,now+22*3600000,now).run();
  const first=await prepare(env); assert.equal(first.status,200);
  // Two pending commitments may not be reserved while the first is live.
  const blocked=await prepare(env); assert.equal(blocked.value.error,'PENDING_REWARD');
  await callback(env,ssv(first.value.intentId));
  const balance=receipt(await(await call(env,`/v1/status?nonce=${nonce()}`)).json());
  assert.ok(balance.expiresAtMs-balance.lastGrantMs>=24*3600000-1000);
  assert.ok(balance.expiresAtMs-balance.lastGrantMs<=24*3600000);
  const second=await prepare(env); assert.equal(second.value.error,'VIP_CAP');
});