import {hash,challenge,checkChallenge,checkVerdict,parseSsv,verifySsv,signReceipt} from './security.mjs';
import {decodeIntegrity,getAdMobKey} from './google.mjs';
const DAY=86400000;
const HOUR=3600000;
// Google's SSV ad_unit uses the numeric unit component. Keep the full ID in stored intents.
function unitPart(value) {
  const raw=String(value || '');
  const full=/^ca-app-pub-\d{16}\/(\d{10})$/.exec(raw);
  return full ? full[1] : /^\d{10}$/.test(raw) ? raw : null;
}
function sameUnit(received,configured) {
  const left=unitPart(received),right=unitPart(configured);
  if(!left || !right || left!==right) return false;
  // If a full identifier is supplied, compare the publisher as well.
  return !String(received).startsWith('ca-app-pub-') || received===configured;
}
const json = (value,status=200) => new Response(JSON.stringify(value),{status,headers:{'Content-Type':'application/json','Cache-Control':'no-store','X-Content-Type-Options':'nosniff'}});
function configured(env) {
  if (!/^[a-zA-Z][\w]*(\.[\w]+)+$/.test(env.PACKAGE_NAME || '') ||
      !/^ca-app-pub-\d{16}\/\d{10}$/.test(env.ADMOB_AD_UNIT || '') || env.ADMOB_AD_UNIT.startsWith('ca-app-pub-3940256099942544/') ||
      !/^[A-Fa-f0-9:, ]+$/.test(env.CERTIFICATE_SHA256 || '') ||
      !String(env.CERTIFICATE_SHA256).split(',').every(x=>/^[A-Fa-f0-9]{64}$/.test(x.replace(/:/g,'').trim())) ||
      !/^\d+$/.test(env.MIN_VERSION_CODE || '') || !env.ADMOB_REWARD_ITEM ||
      !['APP_ONLY','DEVICE_REQUIRED'].includes(env.DEVICE_POLICY) ||
      !env.RECEIPT_PRIVATE_KEY || !env.GOOGLE_PRIVATE_KEY || !env.GOOGLE_SERVICE_ACCOUNT_EMAIL ||
      !env.CHALLENGE_SECRET || env.CHALLENGE_SECRET.length<43 || !env.DB || !env.API_LIMITER) throw new Error('SERVER_CONFIGURATION');
}
async function identity(request) {
  const match = /^Bearer ([A-Za-z0-9_-]{43})$/.exec(request.headers.get('Authorization') || '');
  if (!match) throw new Error('UNAUTHORIZED');
  return hash(match[1]);
}
async function body(request) {
  if (!(request.headers.get('Content-Type') || '').startsWith('application/json')) throw new Error('BAD_REQUEST');
  if (Number(request.headers.get('Content-Length'))>20000) throw new Error('BAD_REQUEST');
  const reader=request.body?.getReader();
  if (!reader) throw new Error('BAD_REQUEST');
  let size=0; const chunks=[];
  for (;;) {
    const {done,value}=await reader.read(); if(done) break;
    size+=value.length;
    if(size>20000) {await reader.cancel();throw new Error('BAD_REQUEST');}
    chunks.push(value);
  }
  const bytes=new Uint8Array(size);let offset=0;
  for(const chunk of chunks){bytes.set(chunk,offset);offset+=chunk.length;}
  try {
    const parsed=JSON.parse(new TextDecoder().decode(bytes));
    if(!parsed || typeof parsed!=='object' || Array.isArray(parsed)) throw new Error('BAD_REQUEST');
    return parsed;
  } catch {throw new Error('BAD_REQUEST');}
}
async function state(env,sub,nonce,intentId=null) {
  if (!/^[A-Za-z0-9_-]{32,64}$/.test(nonce || '')) throw new Error('BAD_REQUEST');
  const now=Date.now();
  // One SQLite statement reads every receipt field from the same snapshot.
  const row=await env.DB.prepare(`
    WITH daily AS (
      SELECT COUNT(*) AS n FROM intents WHERE user_id=? AND day=?
      AND (state='granted' OR (state IN ('pending','cancelled') AND accept_until_ms>=?))
    ), pending AS (
      SELECT id, MIN(block_until_ms,accept_until_ms) AS until_ms FROM intents
      WHERE user_id=? AND state='pending' AND MIN(block_until_ms,accept_until_ms)>=?
      ORDER BY created_ms DESC LIMIT 1
    )
    SELECT u.expires_ms,u.total_ads,u.last_grant_ms,u.integrity_ms,u.device_ok,
           daily.n,p.id AS pending_id,p.until_ms,i.state,i.accept_until_ms
    FROM daily LEFT JOIN users u ON u.id=?
    LEFT JOIN pending p ON 1=1 LEFT JOIN intents i ON i.id=? AND i.user_id=?
  `).bind(sub,Math.floor(now/DAY),now,sub,now,sub,intentId,sub).first();
  return signReceipt(env,{
    v:1,sub,nonce,issuedAtMs:now,expiresAtMs:row.expires_ms || 0,totalAds:row.total_ads || 0,
    adsToday:Math.min(12,row.n || 0),day:Math.floor(now/DAY),lastGrantMs:row.last_grant_ms || 0,
    pendingIntentId:row.pending_id || '',pendingUntilMs:row.until_ms || 0,
    intentId:intentId || '',intentState:row.state ? (row.state==='pending' && row.accept_until_ms<now ? 'expired':row.state):'none',
    appVerified:(row.integrity_ms || 0)>now-DAY,deviceOk:row.device_ok===1
  });
}
export async function handleSsv(request,env) {
  const parsed=parseSsv(request.url);
  if (!(await verifySsv(parsed,await getAdMobKey(parsed.keyId)))) throw new Error('INVALID_SSV_SIGNATURE');
  const p=parsed.params;
  if (!sameUnit(p.get('ad_unit'),env.ADMOB_AD_UNIT) || p.get('reward_item')!==env.ADMOB_REWARD_ITEM || p.get('reward_amount')!=='1') throw new Error('WRONG_REWARD');
  const intentId=p.get('custom_data'),sub=p.get('user_id'),transactionId=p.get('transaction_id');
  if (!/^[0-9a-f-]{36}$/.test(intentId) || !/^[A-Za-z0-9_-]{43}$/.test(sub) || !/^[A-Za-z0-9_-]{1,256}$/.test(transactionId)) throw new Error('BAD_REQUEST');
  const existing=await env.DB.prepare('SELECT intent_id,user_id FROM transactions WHERE transaction_id=?').bind(transactionId).first();
  if(existing) {
    if(existing.intent_id!==intentId || existing.user_id!==sub) throw new Error('REPLAY_CONFLICT');
    return json({ok:true});
  }
  const now=Date.now(),eventMs=Number(p.get('timestamp'));
  if(!/^\d+$/.test(p.get('timestamp')) || !Number.isSafeInteger(eventMs) || eventMs>now+60000 || eventMs<now-DAY) throw new Error('STALE_SSV');
  const intent=await env.DB.prepare('SELECT * FROM intents WHERE id=? AND user_id=?').bind(intentId,sub).first();
  if(!intent || intent.ad_unit!==env.ADMOB_AD_UNIT || !sameUnit(p.get('ad_unit'),intent.ad_unit)) throw new Error('INVALID_INTENT');
  try {
    await env.DB.prepare('INSERT INTO transactions(transaction_id,intent_id,user_id,event_ms,received_ms) VALUES(?,?,?,?,?)').bind(transactionId,intentId,sub,eventMs,now).run();
  } catch(error) {
    const duplicate=await env.DB.prepare('SELECT transaction_id FROM transactions WHERE intent_id=? AND user_id=?').bind(intentId,sub).first();
    if(!duplicate) throw error;
  }
  return json({ok:true});
}
export default {
  async fetch(request,env) {
    try {
      configured(env);
      const url=new URL(request.url);
      if(url.protocol!=='https:') return json({error:'HTTPS_REQUIRED'},400);
      if(url.pathname==='/admob/ssv' && request.method==='GET') return await handleSsv(request,env);
      if(!['/v1/challenge','/v1/prepare','/v1/status','/v1/cancel','/v1/present'].includes(url.pathname)) return json({error:'NOT_FOUND'},404);
      // CF-Connecting-IP is supplied/overwritten by Cloudflare, never trust X-Forwarded-For.
      const origin=request.headers.get('CF-Connecting-IP');
      if(!origin || origin.length>64) return json({error:'UNAUTHORIZED'},401);
      const originLimiter=env.ORIGIN_LIMITER || env.API_LIMITER;
      if(!(await originLimiter.limit({key:'origin:'+await hash(origin)})).success) return json({error:'RATE_LIMIT'},429);
      const sub=await identity(request);
      if(!(await env.API_LIMITER.limit({key:'installation:'+sub})).success) return json({error:'RATE_LIMIT'},429);
      if(url.pathname==='/v1/status' && request.method==='GET') return json(await state(env,sub,url.searchParams.get('nonce'),url.searchParams.get('intentId')));
      if(request.method!=='POST') return json({error:'METHOD_NOT_ALLOWED'},405);
      const b=await body(request);
      if(url.pathname==='/v1/challenge') return json({challenge:await challenge(env.CHALLENGE_SECRET,sub,Date.now())});
      if(url.pathname==='/v1/present') {
        if(!/^[0-9a-f-]{36}$/.test(b.intentId || '') || !/^[A-Za-z0-9_-]{32,64}$/.test(b.nonce || '')) throw new Error('BAD_REQUEST');
        const now=Date.now();
        await env.DB.prepare("UPDATE intents SET phase='presenting',block_until_ms=MIN(accept_until_ms,?) WHERE id=? AND user_id=? AND state='pending' AND phase='reserved' AND block_until_ms>=?").bind(now+600000,b.intentId,sub,now).run();
        const intent=await env.DB.prepare('SELECT phase,block_until_ms FROM intents WHERE id=? AND user_id=?').bind(b.intentId,sub).first();
        if(!intent || intent.phase!=='presenting' || intent.block_until_ms<now) throw new Error('INVALID_INTENT');
        return json(await state(env,sub,b.nonce,b.intentId));
      }
      if(url.pathname==='/v1/cancel') {
        if(!/^[0-9a-f-]{36}$/.test(b.intentId || '') || !/^[A-Za-z0-9_-]{32,64}$/.test(b.nonce || '')) throw new Error('BAD_REQUEST');
        await env.DB.prepare("UPDATE intents SET phase='closed',block_until_ms=0 WHERE id=? AND user_id=? AND state='pending'").bind(b.intentId,sub).run();
        return json(await state(env,sub,b.nonce,b.intentId));
      }
      if(url.pathname==='/v1/prepare') {
        if(typeof b.integrityToken!=='string' || b.integrityToken.length<10 || b.integrityToken.length>16000 || !/^[A-Za-z0-9_-]{32,64}$/.test(b.nonce || '')) throw new Error('BAD_REQUEST');
        const c=await checkChallenge(b.challenge,env.CHALLENGE_SECRET,sub,Date.now());
        const deviceOk=checkVerdict(await decodeIntegrity(env,b.integrityToken),env,await hash(b.challenge),Date.now());
        const now=Date.now();
        await env.DB.batch([
          env.DB.prepare('INSERT OR IGNORE INTO users(id,created_ms) VALUES(?,?)').bind(sub,now),
          env.DB.prepare('UPDATE users SET integrity_ms=?,device_ok=? WHERE id=?').bind(now,deviceOk?1:0,sub),
          env.DB.prepare('INSERT INTO intents(id,user_id,ad_unit,created_ms,show_until_ms,accept_until_ms,day,device_ok,phase,block_until_ms) VALUES(?,?,?,?,?,?,?,?,?,?)').bind(c.id,sub,env.ADMOB_AD_UNIT,now,now+HOUR,now+DAY,Math.floor(now/DAY),deviceOk?1:0,'reserved',now+120000)
        ]);
        return json({intentId:c.id,userId:sub,receipt:await state(env,sub,b.nonce,c.id)});
      }
      return json({error:'METHOD_NOT_ALLOWED'},405);
    } catch(error) {
      const message=String(error.message || '');
      const known=['PENDING_REWARD','DAILY_LIMIT','VIP_CAP','COOLDOWN','INVALID_INTENT','BAD_REQUEST','BAD_CHALLENGE','UNAUTHORIZED','INTEGRITY_REQUEST','APP_NOT_RECOGNIZED','PLAY_LICENSE_REQUIRED','DEVICE_INTEGRITY_REQUIRED','INVALID_SSV_SIGNATURE','WRONG_REWARD','STALE_SSV','REPLAY_CONFLICT','BAD_QUERY','BAD_DER','BAD_BASE64','DUPLICATE_PARAMETER','MISSING_PARAMETER'];
      const code=known.find(x=>message.includes(x));
      if(code) return json({error:code},code==='UNAUTHORIZED'?401:code==='PENDING_REWARD'?409:400);
      return json({error:message==='SERVER_CONFIGURATION'?'SERVER_CONFIGURATION':'SERVICE_UNAVAILABLE'},503);
    }
  },
  async scheduled(_event,env) {
    const cutoff=Date.now()-30*DAY;
    await env.DB.batch([
      env.DB.prepare('DELETE FROM transactions WHERE received_ms<?').bind(cutoff),
      env.DB.prepare('DELETE FROM intents WHERE accept_until_ms<? AND NOT EXISTS(SELECT 1 FROM transactions WHERE intent_id=intents.id)').bind(cutoff)
    ]);
  }
};