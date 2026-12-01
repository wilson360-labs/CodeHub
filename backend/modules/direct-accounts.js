// ═══════════════════════════════════════════════════════════════
//  DIRECT ACCOUNTS — perfil permanente sin correo (modo directo)
//  CodeHub by Wilson.E
//
//  Cada instalación crea un perfil con un ID público permanente
//  (CH-XXXX-XXXX-XXXX) y una clave de recuperación privada. El
//  backend guarda solo el hash de la clave y emite un token HMAC
//  firmado que el resto de rutas acepta como sesión (requireAuth).
//
//  · No usa Supabase Auth: no hay correo, contraseña ni OTP.
//  · Los datos (favoritos, settings, historial) viven en user_data
//    con user_id = ID directo, igual que una cuenta normal.
//  · La clave permite recuperar el perfil en otro dispositivo.
// ═══════════════════════════════════════════════════════════════
'use strict';

const crypto = require('crypto');
const express = require('express');

const DIRECT_SQL = `
create table if not exists public.direct_accounts (
  id text primary key,
  secret_hash text not null,
  name text not null default 'Usuario CodeHub',
  platform text,
  created_at timestamptz default now(),
  last_seen_at timestamptz default now(),
  revoked boolean not null default false
);
alter table public.direct_accounts add column if not exists platform text;
alter table public.direct_accounts add column if not exists revoked boolean not null default false;
create index if not exists direct_accounts_last_seen_idx on public.direct_accounts (last_seen_at desc);
`;

const ID_ALPHABET = 'ABCDEFGHJKMNPQRSTVWXYZ23456789';
const ID_RE = /^CH-[A-Z0-9]{4}-[A-Z0-9]{4}-[A-Z0-9]{4}$/;
const SECRET_RE = /^[A-Za-z0-9_-]{32,128}$/;
const TOKEN_VERSION = 'chd1';
const TOKEN_TTL_S = 10 * 365 * 24 * 60 * 60;

function tokenSecret() {
  // Dedicado si existe; si no, se deriva de una clave ya estable del
  // servidor para que los tokens sobrevivan reinicios y despliegues.
  const base = process.env.DIRECT_ACCOUNT_SECRET
    || process.env.SUPABASE_KEY
    || process.env.ADMIN_KEY
    || '';
  if (!base) return '';
  return crypto.createHash('sha256').update('codehub-direct-v1:' + base).digest();
}

function b64url(buf) {
  return Buffer.from(buf).toString('base64url');
}

function signToken(payload) {
  const key = tokenSecret();
  if (!key) throw new Error('DIRECT_ACCOUNT_SECRET no configurado');
  const body = b64url(JSON.stringify(payload));
  const sig = b64url(crypto.createHmac('sha256', key).update(body).digest());
  return TOKEN_VERSION + '.' + body + '.' + sig;
}

function verifyToken(token) {
  if (!token || typeof token !== 'string') return null;
  const parts = token.split('.');
  if (parts.length !== 3 || parts[0] !== TOKEN_VERSION) return null;
  const key = tokenSecret();
  if (!key) return null;
  try {
    const expected = crypto.createHmac('sha256', key).update(parts[1]).digest();
    const received = Buffer.from(parts[2], 'base64url');
    if (received.length !== expected.length) return null;
    if (!crypto.timingSafeEqual(received, expected)) return null;
    const payload = JSON.parse(Buffer.from(parts[1], 'base64url').toString('utf8'));
    if (!payload || payload.t !== 'direct' || !ID_RE.test(payload.sub || '')) return null;
    if (!Number.isFinite(payload.exp) || payload.exp < Math.floor(Date.now() / 1000)) return null;
    return payload;
  } catch (e) {
    return null;
  }
}

function randomId() {
  const bytes = crypto.randomBytes(12);
  let out = '';
  for (let i = 0; i < 12; i++) out += ID_ALPHABET[bytes[i] % ID_ALPHABET.length];
  return 'CH-' + out.slice(0, 4) + '-' + out.slice(4, 8) + '-' + out.slice(8, 12);
}

function hashSecret(secret) {
  return crypto.createHash('sha256').update('codehub-direct-secret:' + secret).digest('hex');
}

function safeEqualHex(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string' || a.length !== b.length) return false;
  const ba = Buffer.from(a, 'hex');
  const bb = Buffer.from(b, 'hex');
  return ba.length === bb.length && crypto.timingSafeEqual(ba, bb);
}

function cleanName(value, fallback) {
  const name = String(value || '').replace(/[\u0000-\u001f\u007f]/g, '').trim().slice(0, 40);
  return name || fallback || 'Usuario CodeHub';
}

function cleanPlatform(value) {
  const p = String(value || '').toLowerCase().trim().slice(0, 16);
  return /^[a-z0-9_-]+$/.test(p) ? p : 'web';
}

function accountPayload(row) {
  return {
    id: row.id,
    handle: row.id,
    name: row.name || 'Usuario CodeHub',
    mode: 'direct',
    createdAt: row.created_at || null,
  };
}

function issueToken(row) {
  const now = Math.floor(Date.now() / 1000);
  const payload = {
    t: 'direct',
    sub: row.id,
    n: row.name || 'Usuario CodeHub',
    c: row.created_at || null,
    iat: now,
    exp: now + TOKEN_TTL_S,
  };
  return signToken(payload);
}

async function ensureDirectAccountTables(supabase, splitSqlStatements) {
  if (!supabase) return false;
  if (!process.env.DIRECT_ACCOUNT_SECRET) {
    console.warn('⚠️  DirectAccounts: DIRECT_ACCOUNT_SECRET no configurado; se deriva de SUPABASE_KEY. Configúralo para que los tokens sobrevivan a un cambio de clave.');
  }
  const spl = typeof splitSqlStatements === 'function'
    ? splitSqlStatements
    : (s) => s.split(';').filter((x) => x.trim());
  try {
    for (const stmt of spl(DIRECT_SQL)) {
      const { error } = await supabase.rpc('exec_sql', { query: stmt });
      if (error) {
        console.warn('⚠️  DirectAccounts: no se pudo crear la tabla — ' + error.message);
        return false;
      }
    }
    console.log('✅ DirectAccounts: tabla direct_accounts lista');
    return true;
  } catch (e) {
    console.warn('⚠️  DirectAccounts: error asegurando tablas:', e.message);
    return false;
  }
}

// El token directo es de larga duración; sin esta comprobación la columna
// `revoked` no tendría efecto hasta que caducara. Cache corto para no
// golpear la base de datos en cada petición del mismo perfil.
const REVOKE_TTL_MS = 60 * 1000;
const revokeCache = new Map();

async function isRevoked(supabase, id) {
  if (!supabase || !id) return false;
  const now = Date.now();
  const hit = revokeCache.get(id);
  if (hit && now - hit.at < REVOKE_TTL_MS) return hit.revoked;
  try {
    const { data, error } = await supabase
      .from('direct_accounts')
      .select('revoked')
      .eq('id', id)
      .maybeSingle();
    // Error transitorio: no bloquear a un perfil válido por la DB caída.
    if (error) return false;
    const revoked = !!(data && data.revoked);
    revokeCache.set(id, { revoked, at: now });
    if (revokeCache.size > 5000) revokeCache.clear();
    return revoked;
  } catch (e) {
    return false;
  }
}

function createRouter(supabase) {
  const router = express.Router();
  const ok = (res, data, code = 200) => res.status(code).json({ ok: true, ...data });
  const fail = (res, error, code = 400) => res.status(code).json({ ok: false, error });

  // POST /api/auth/direct/register — crea un perfil permanente
  router.post('/register', async (req, res) => {
    if (!supabase) return fail(res, 'Servidor sin base de datos', 503);
    if (!tokenSecret()) return fail(res, 'Modo directo no configurado en el servidor', 503);
    const secret = String(req.body?.secret || '');
    if (!SECRET_RE.test(secret)) return fail(res, 'Clave de recuperación inválida');
    const name = cleanName(req.body?.name, 'Usuario CodeHub');
    const platform = cleanPlatform(req.body?.platform);

    for (let attempt = 0; attempt < 4; attempt++) {
      const id = randomId();
      const row = {
        id,
        secret_hash: hashSecret(secret),
        name,
        platform,
        created_at: new Date().toISOString(),
        last_seen_at: new Date().toISOString(),
        revoked: false,
      };
      const { error } = await supabase.from('direct_accounts').insert(row);
      if (!error) {
        return ok(res, {
          account: accountPayload(row),
          token: issueToken(row),
        });
      }
      // 23505 = colisión de ID; reintentar. Cualquier otro error es real.
      if (error.code !== '23505') {
        console.warn('DirectAccounts register:', error.message);
        return fail(res, 'No se pudo crear el perfil directo', 500);
      }
    }
    return fail(res, 'No se pudo generar un ID único. Inténtalo otra vez.', 503);
  });

  // POST /api/auth/direct/session — recupera el perfil con ID + clave
  router.post('/session', async (req, res) => {
    if (!supabase) return fail(res, 'Servidor sin base de datos', 503);
    if (!tokenSecret()) return fail(res, 'Modo directo no configurado en el servidor', 503);
    const id = String(req.body?.id || '').toUpperCase().trim();
    const secret = String(req.body?.secret || '');
    if (!ID_RE.test(id) || !SECRET_RE.test(secret)) return fail(res, 'ID o clave inválidos', 401);

    const { data: row, error } = await supabase
      .from('direct_accounts')
      .select('id,secret_hash,name,created_at,revoked')
      .eq('id', id)
      .maybeSingle();
    if (error && error.code !== 'PGRST116') {
      console.warn('DirectAccounts session:', error.message);
      return fail(res, 'No se pudo validar el perfil', 500);
    }
    if (!row || row.revoked || !safeEqualHex(row.secret_hash, hashSecret(secret))) {
      return fail(res, 'ID o clave incorrectos', 401);
    }

    const patch = { last_seen_at: new Date().toISOString() };
    const requestedName = req.body?.name !== undefined ? cleanName(req.body.name, row.name) : '';
    if (requestedName && requestedName !== row.name) {
      patch.name = requestedName;
      row.name = requestedName;
    }
    await supabase.from('direct_accounts').update(patch).eq('id', id);

    return ok(res, {
      account: accountPayload(row),
      token: issueToken(row),
    });
  });

  return router;
}

module.exports = {
  DIRECT_SQL,
  createRouter,
  ensureDirectAccountTables,
  verifyToken,
  isRevoked,
  ID_RE,
};
