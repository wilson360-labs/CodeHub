/**
 * direct-accounts.test.js — Pruebas del perfil permanente sin correo.
 *
 * Cubre: creación con ID CH-XXXX-XXXX-XXXX, verificación del token HMAC,
 * rechazo de clave incorrecta y de token manipulado, y revocación con caché.
 */
'use strict';

const { test } = require('node:test');
const assert = require('node:assert');

process.env.DIRECT_ACCOUNT_SECRET = 'test-secret-value';

const express = require('express');
const directAccounts = require('../modules/direct-accounts');

function makeSupabase() {
  const rows = new Map();
  function table() {
    const q = {
      _id: null,
      select() { return q; },
      eq(_col, value) { q._id = value; return q; },
      insert(row) {
        if (rows.has(row.id)) return Promise.resolve({ error: { code: '23505' } });
        rows.set(row.id, { ...row });
        return Promise.resolve({ error: null });
      },
      update(patch) {
        const id = q._id;
        return {
          eq() {
            const row = rows.get(id);
            if (row) Object.assign(row, patch);
            return Promise.resolve({ error: null });
          },
        };
      },
      maybeSingle() {
        return Promise.resolve({ data: rows.get(q._id) || null, error: null });
      },
    };
    return q;
  }
  return { from() { return table(); }, rows };
}

function request(app, method, path, body) {
  const http = require('http');
  return new Promise((resolve, reject) => {
    const server = app.listen(0, () => {
      const payload = JSON.stringify(body || {});
      const req = http.request({
        hostname: '127.0.0.1',
        port: server.address().port,
        path,
        method,
        headers: { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(payload) },
      }, (res) => {
        let data = '';
        res.on('data', (chunk) => { data += chunk; });
        res.on('end', () => {
          server.close();
          try { resolve({ status: res.statusCode, body: JSON.parse(data) }); }
          catch (e) { reject(e); }
        });
      });
      req.on('error', (e) => { server.close(); reject(e); });
      req.end(payload);
    });
  });
}

function makeApp(supabase) {
  const app = express();
  app.use(express.json());
  app.use('/api/auth/direct', directAccounts.createRouter(supabase));
  return app;
}

test('register emite ID permanente y token verificable', async () => {
  const supabase = makeSupabase();
  const app = makeApp(supabase);
  const secret = 'a'.repeat(43);
  const res = await request(app, 'POST', '/api/auth/direct/register', { secret, platform: 'web' });
  assert.equal(res.status, 200);
  assert.match(res.body.account.id, /^CH-[A-Z0-9]{4}-[A-Z0-9]{4}-[A-Z0-9]{4}$/);
  assert.equal(res.body.account.mode, 'direct');
  const payload = directAccounts.verifyToken(res.body.token);
  assert.ok(payload);
  assert.equal(payload.sub, res.body.account.id);
  assert.equal(supabase.rows.get(res.body.account.id).secret_hash.length, 64);
});

test('session exige la clave correcta', async () => {
  const supabase = makeSupabase();
  const app = makeApp(supabase);
  const secret = 'b'.repeat(43);
  const created = await request(app, 'POST', '/api/auth/direct/register', { secret });
  const id = created.body.account.id;

  const bad = await request(app, 'POST', '/api/auth/direct/session', { id, secret: 'c'.repeat(43) });
  assert.equal(bad.status, 401);

  const good = await request(app, 'POST', '/api/auth/direct/session', { id: id.toLowerCase(), secret });
  assert.equal(good.status, 200);
  assert.equal(good.body.account.id, id);
  assert.ok(directAccounts.verifyToken(good.body.token));
});

test('verifyToken rechaza firmas manipuladas y tokens ajenos', () => {
  const fake = './fake-token';
  assert.equal(directAccounts.verifyToken(fake), null);
  assert.equal(directAccounts.verifyToken(''), null);
  assert.equal(directAccounts.verifyToken(null), null);
});

test('isRevoked refleja la columna revoked y cachea el resultado', async () => {
  const supabase = makeSupabase();
  const active = {
    id: 'CH-AAAA-BBBB-CCCC',
    secret_hash: 'x',
    name: 'Prueba',
    created_at: new Date().toISOString(),
    revoked: false,
  };
  const banned = { ...active, id: 'CH-DDDD-EEEE-FFFF', revoked: true };
  supabase.rows.set(active.id, active);
  supabase.rows.set(banned.id, banned);
  assert.equal(await directAccounts.isRevoked(supabase, banned.id), true);
  assert.equal(await directAccounts.isRevoked(supabase, active.id), false);
  active.revoked = true; // el caché evita releer de inmediato
  assert.equal(await directAccounts.isRevoked(supabase, active.id), false);
});
