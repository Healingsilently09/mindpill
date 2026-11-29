import { initializeTestEnvironment, assertSucceeds, assertFails } from '@firebase/rules-unit-testing';
import fs from 'node:fs';
import firebase from 'firebase/compat/app';
import 'firebase/compat/firestore';

const env = await initializeTestEnvironment({
  projectId: 'mindpill-rules-test',
  firestore: { rules: fs.readFileSync(new URL("../firestore.rules", import.meta.url), 'utf8'), host: '127.0.0.1', port: 8089 },
});
const bytes = (n) => firebase.firestore.Blob.fromUint8Array(new Uint8Array(n).fill(7));
const now = Date.now();
const dana = env.authenticatedContext('dana').firestore();
const eve = env.authenticatedContext('eve').firestore();
const anon = env.unauthenticatedContext().firestore();
let pass = 0, fail = 0;
async function check(name, expectOk, p) {
  try { await (expectOk ? assertSucceeds(p) : assertFails(p)); pass++; console.log('ok   ', name); }
  catch (e) { fail++; console.log('FAIL ', name, e.message?.slice(0, 200)); }
}
const profile = { providers: ['GOOGLE'], createdAt: now, updatedAt: now };
const meta = { format: 1, kdf: 'PBKDF2-HMAC-SHA256', iterations: 600000, salt: bytes(16), check: bytes(60), gen: 0, chunks: 0, updatedAt: now, upload: '' };
const U = '0123456789abcdef';
const P = dana.doc('users/dana'), M = dana.doc('users/dana/backup/meta');

await check('profile: owner creates', true, P.set(profile));
await check('profile: email field refused', false, P.set({ ...profile, email: 'a@b.c' }));
await check('profile: unknown provider refused', false, P.set({ ...profile, providers: ['ADMIN'] }));
await check('profile: SMS sign-in no longer accepted', false, P.set({ ...profile, providers: ['GOOGLE', 'PHONE'] }));
await check('profile: createdAt can\'t be rewritten', false, P.set({ ...profile, createdAt: now - 1000 }));
await check('profile: update keeps createdAt', true, P.set({ ...profile, updatedAt: now + 1 }));
await check('profile: far-future time refused', false, P.set({ ...profile, updatedAt: now + 3 * 86400000 }));
await check('profile: other user can\'t read', false, eve.doc('users/dana').get());
await check('profile: signed out can\'t read', false, anon.doc('users/dana').get());
await check('profile: other user can\'t write', false, eve.doc('users/dana').set(profile));
await check('users: can\'t list everyone', false, dana.collection('users').get());

await check('meta: owner creates', true, M.set(meta));
await check('meta: owner reads', true, M.get());
await check('meta: other user can\'t read', false, eve.doc('users/dana/backup/meta').get());
await check('meta: same generation refused (no rollback)', false, M.set({ ...meta, chunks: 1 }));
await check('meta: older generation refused', false, M.set({ ...meta, gen: -1 }));
await check('meta: next generation accepted', true, M.set({ ...meta, gen: 1, chunks: 1, upload: U }));
await check('meta: short salt refused', false, M.set({ ...meta, gen: 2, salt: bytes(15) }));
await check('meta: weak iterations refused', false, M.set({ ...meta, gen: 2, iterations: 1000 }));
await check('meta: too many chunks refused', false, M.set({ ...meta, gen: 2, chunks: 65 }));
await check('meta: extra field refused', false, M.set({ ...meta, gen: 2, plain: 'x' }));
await check('meta: missing field refused', false, M.set({ format: 1, gen: 2 }));
await check('meta: salt as string refused', false, M.set({ ...meta, gen: 2, salt: 'abc' }));
await env.withSecurityRulesDisabled(async (c) => { await c.firestore().doc('users/eve/backup/meta').set({ schedules: [], settings: {} }); });
await check('meta: legacy plaintext header replaced once', true, eve.doc('users/eve/backup/meta').set(meta));

const C = (id) => dana.doc(`users/dana/backup_chunks/${id}`);
await check('chunk: owner creates', true, C(`1_${U}_0`).set({ gen: 1, upload: U, data: bytes(1000) }));
await check('chunk: 700 KiB accepted', true, C(`1_${U}_1`).set({ gen: 1, upload: U, data: bytes(716800) }));
await check('chunk: over 700 KiB refused', false, C(`1_${U}_2`).set({ gen: 1, upload: U, data: bytes(716801) }));
await check('chunk: never edited', false, C(`1_${U}_0`).set({ gen: 1, upload: U, data: bytes(10) }));
await check('chunk: id must match generation', false, C(`2_${U}_3`).set({ gen: 1, upload: U, data: bytes(10) }));
await check('chunk: id must match upload', false, C(`1_${U}_3`).set({ gen: 1, upload: 'ffffffffffffffff', data: bytes(10) }));
await check('chunk: bad id refused', false, C('evil').set({ gen: 1, upload: U, data: bytes(10) }));
await check('chunk: text data refused', false, C(`1_${U}_4`).set({ gen: 1, upload: U, data: 'plaintext' }));
await check('chunk: extra field refused', false, C(`1_${U}_5`).set({ gen: 1, upload: U, data: bytes(10), note: 'x' }));
await check('chunk: owner lists', true, dana.collection('users/dana/backup_chunks').get());
await check('chunk: other user can\'t list', false, eve.collection('users/dana/backup_chunks').get());
await check('chunk: other user can\'t read', false, eve.doc(`users/dana/backup_chunks/1_${U}_0`).get());
await check('chunk: owner deletes', true, C(`1_${U}_1`).delete());
await check('other paths denied', false, dana.doc('anything/else').set({ a: 1 }));
await check('old plaintext days layout denied', false, dana.doc('users/dana/days/1').set({ reels: ['1|INSTAGRAM'] }));

console.log(`\n${pass} passed, ${fail} failed`);
await env.cleanup();
process.exit(fail ? 1 : 0);
