import {generateKeyPairSync,randomBytes} from 'node:crypto';
import {mkdirSync,writeFileSync,existsSync} from 'node:fs';
if(existsSync('secrets/receipt-private.pem')) throw new Error('Ya existen claves. No se sobrescribirán.');
mkdirSync('secrets',{recursive:true,mode:0o700});
const {privateKey,publicKey}=generateKeyPairSync('rsa',{modulusLength:2048,publicKeyEncoding:{type:'spki',format:'pem'},privateKeyEncoding:{type:'pkcs8',format:'pem'}});
writeFileSync('secrets/receipt-private.pem',privateKey,{mode:0o600,flag:'wx'});
writeFileSync('secrets/challenge-secret.txt',randomBytes(32).toString('base64url'),{mode:0o600,flag:'wx'});
writeFileSync('secrets/receipt-public-base64.txt',publicKey.replace(/-----[^-]+-----|\s/g,''),{mode:0o600,flag:'wx'});
console.log('Claves creadas en secrets/. La clave pública va en REWARDS_RECEIPT_PUBLIC_KEY. Conserva las privadas únicamente como secretos de Workers.');
