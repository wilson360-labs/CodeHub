/* ═══════════════════════════════════════
   admin-hub.js — CodeHub by Wilson.E
   Backend: Render · DB: MongoDB + Supabase
═══════════════════════════════════════ */

const BACKEND = 'https://codehub-backend.tail3316ae.ts.net';
// ⚠️ La contraseña se valida contra el BACKEND (variable ADMIN_KEY en Render)
let ADMIN_KEY = '';
let ADMIN_SESSION = '';
let _turnstileWidgetId = null;
let _tsAdminError = null; // código del último fallo del widget (p. ej. dominio preview)

// ── VALIDADOR DE LINKS DE IMAGEN ──────────────────────────────
// Mismo criterio de aceptación que usa CodeHub Store para sus
// miniaturas: extensión de imagen conocida, capturas scrapeadas
// de Google Play, o raw de GitHub/GitLab/Codeberg (incluye el
// proxy camo.githubusercontent.com). No bloquea rutas locales
// (/img/...) ni el campo vacío.
function isAcceptedImageLink(url) {
  if (!url) return true; // vacío: se valida aparte
  // Ruta local del repo, con o sin "/" inicial — ej: img/Nombre.png o /img/Nombre.png
  // (así es como apps_data.json guarda las rutas, sin barra inicial)
  if (!/^https?:\/\//i.test(url)) {
    const ext = (url.toLowerCase().split('?')[0] || '').split('#')[0];
    return ['.jpg','.jpeg','.png','.webp','.gif','.bmp','.avif','.svg'].some(e => ext.endsWith(e));
  }
  try {
    const u = new URL(url);
    const host = u.hostname;
    const path = u.pathname;
    if (host.startsWith('private-user')) return false;
    const ext = (path.toLowerCase().split('?')[0] || '').split('#')[0];
    if (['.jpg','.jpeg','.png','.webp','.gif','.bmp','.avif','.svg'].some(e => ext.endsWith(e))) return true;
    if (host.endsWith('googleusercontent.com') && path.startsWith('/play-lh')) return true;
    if (host === 'raw.githubusercontent.com') return true;
    if (host === 'camo.githubusercontent.com') return true;
    if ((host.endsWith('gitlab.com') || host.endsWith('gitlab.io')) && path.includes('/-/raw/')) return true;
    if (host === 'codeberg.org' && path.includes('/raw/branch/')) return true;
    // F-Droid: íconos oficiales de apps open source publicadas ahí,
    // en /repo/icons-*/{packageName}.{versionCode}.png
    if (host === 'f-droid.org' && path.startsWith('/repo/')) return true;
    if (host === 'imgs.f-droid.org') return true;
    return false;
  } catch { return false; }
}

// ── CONVERSOR DE LINKS A DESCARGA DIRECTA ────────────────────
// Convierte links de plataformas en URLs de descarga directa.
// Actualizado con los formatos reales vigentes en 2026.
function convertToDirectLink(url) {
  if (!url || url === '#') return url;
  try {
    const u    = new URL(url);
    const host = u.hostname.replace('www.', '');
    const path = u.pathname;

    // ── Google Drive ──────────────────────────────────────────
    // Soporta todos los formatos actuales de Drive:
    //   /file/d/FILE_ID/view  →  export=download
    //   /file/d/FILE_ID/edit  →  export=download
    //   open?id=FILE_ID       →  export=download
    //   uc?id=FILE_ID         →  ya es descarga (normalizar)
    if (host === 'drive.google.com') {
      let id = u.searchParams.get('id');
      if (!id) {
        const m = path.match(/\/d\/([a-zA-Z0-9_-]{10,})/);
        if (m) id = m[1];
      }
      if (id) {
        // Usar el endpoint de export que funciona sin confirmación
        return `https://drive.usercontent.google.com/download?id=${id}&export=download&authuser=0`;
      }
      return url;
    }

    // ── Dropbox ───────────────────────────────────────────────
    // Formatos:
    //   dropbox.com/s/HASH/file.apk?dl=0       → dl=1
    //   dropbox.com/scl/fi/HASH/file.apk?...   → dl=1
    //   dl.dropboxusercontent.com/...           → ya es directo
    if (host === 'dropbox.com' || host === 'dl.dropboxusercontent.com') {
      // Eliminar parámetro rlkey si existe (causa problemas) — mantener solo dl
      const rlkey = u.searchParams.get('rlkey');
      const newU  = new URL(url);
      newU.searchParams.set('dl', '1');
      // Cambiar dominio a dl.dropboxusercontent.com para descarga directa garantizada
      if (host === 'dropbox.com') {
        newU.hostname = 'dl.dropboxusercontent.com';
        // Limpiar parámetros innecesarios dejando solo dl y rlkey si existe
        const dl     = newU.searchParams.get('dl');
        newU.search  = '';
        newU.searchParams.set('dl', '1');
        if (rlkey) newU.searchParams.set('rlkey', rlkey);
      }
      return newU.toString();
    }

    // ── OneDrive ──────────────────────────────────────────────
    // onedrive.live.com/redir?resid=...  → /download?resid=...
    // 1drv.ms/u/s!...                    → se deja (acortador)
    if (host === 'onedrive.live.com') {
      u.pathname = u.pathname.replace('/redir', '/download');
      u.searchParams.delete('authkey');
      u.searchParams.set('download', '1');
      return u.toString();
    }
    if (host === '1drv.ms') return url;

    // ── MediaFire ─────────────────────────────────────────────
    // mediafire.com/file/HASH/nombre.apk/file
    // El link /file/ redirige a página HTML — no hay API pública.
    // Lo dejamos igual; el usuario llega a la página y descarga.
    // Marcamos como "no convertible" para el preview.
    if (host === 'mediafire.com') return url;

    // ── MEGA ──────────────────────────────────────────────────
    // No tiene descarga directa pública — requiere cliente MEGA.
    if (host === 'mega.nz' || host === 'mega.co.nz') return url;

    // ── Terabox / 1024terabox ─────────────────────────────────
    if (host === 'terabox.com' || host === '1024terabox.com') return url;

    // ── GitHub Releases ───────────────────────────────────────
    // github.com/user/repo/releases/download/... ya es directo
    if (host === 'github.com' && path.includes('/releases/download/')) return url;
    // github.com/user/repo/releases/tag/... → no es descarga directa
    if (host === 'github.com' && path.includes('/releases/tag/')) return url;

    // ── Telegram file links ───────────────────────────────────
    if (host === 'api.telegram.org') return url;

    // ── Supabase Storage ─────────────────────────────────────
    if (host.includes('supabase.co') || host.includes('supabase.in')) return url;

    // ── Archive.org ───────────────────────────────────────────
    // archive.org/download/ITEM/file.apk ya es descarga directa
    if (host === 'archive.org' || host.includes('archive.org')) return url;

    // ── Cualquier otro → sin cambios ──────────────────────────
    return url;
  } catch {
    return url;
  }
}

// ── DETECTAR PLATAFORMA ───────────────────────────────────────
function detectPlatform(url) {
  if (!url || url === '#') return null;
  try {
    const host = new URL(url).hostname.replace('www.', '');
    if (host === 'drive.google.com' || host === 'drive.usercontent.google.com') return 'gdrive';
    if (host === 'dropbox.com' || host === 'dl.dropboxusercontent.com')         return 'dropbox';
    if (host === 'onedrive.live.com' || host === '1drv.ms')                     return 'onedrive';
    if (host === 'mediafire.com')                                                return 'mediafire';
    if (host === 'mega.nz' || host === 'mega.co.nz')                            return 'mega';
    if (host === 'terabox.com' || host === '1024terabox.com')                   return 'terabox';
    if (host === 'github.com')                                                   return 'github';
    if (host === 'api.telegram.org')                                             return 'telegram';
    if (host.includes('supabase'))                                               return 'supabase';
    if (host === 'archive.org' || host.includes('archive.org'))                  return 'archive';
    return 'other';
  } catch { return null; }
}

// Íconos y labels por plataforma
const PLATFORM_INFO = {
  gdrive:    { icon: 'fab fa-google-drive', label: 'Google Drive',  color: '#4285f4', direct: true  },
  dropbox:   { icon: 'fab fa-dropbox',      label: 'Dropbox',       color: '#0061ff', direct: true  },
  onedrive:  { icon: 'fab fa-microsoft',    label: 'OneDrive',      color: '#0078d4', direct: true  },
  mediafire: { icon: 'fas fa-fire',         label: 'MediaFire',     color: '#ef3724', direct: false },
  mega:      { icon: 'fas fa-m',            label: 'MEGA',          color: '#d9272e', direct: false },
  terabox:   { icon: 'fas fa-box',          label: 'Terabox',       color: '#1677ff', direct: false },
  github:    { icon: 'fab fa-github',       label: 'GitHub',        color: '#00e676', direct: true  },
  telegram:  { icon: 'fab fa-telegram',     label: 'Telegram',      color: '#229ed9', direct: true  },
  supabase:  { icon: 'fas fa-database',     label: 'Supabase',      color: '#3ecf8e', direct: true  },
  archive:   { icon: 'fas fa-building-columns', label: 'Archive.org', color: '#428bca', direct: true  },
  other:     { icon: 'fas fa-link',         label: 'Link externo',  color: '#aaa',    direct: null  },
};

// ── PREVIEW DE CONVERSIÓN DE LINK (en tiempo real + al cargar) ────
function previewLink(input, spanId) {
  const span = document.getElementById(spanId);
  if (!span) return;
  const raw = (input.value || '').trim();
  if (!raw || raw === '#') { span.innerHTML = ''; return; }

  const converted = convertToDirectLink(raw);
  const platform  = detectPlatform(raw);
  const info      = PLATFORM_INFO[platform] || PLATFORM_INFO.other;

  const platformBadge = platform
    ? `<span style="display:inline-flex;align-items:center;gap:.25rem;background:${info.color}22;color:${info.color};border:1px solid ${info.color}44;border-radius:999px;padding:.1rem .45rem;font-size:.55rem;font-weight:700;margin-right:.3rem">
        <i class="${info.icon}" style="font-size:.55rem"></i>${info.label}
      </span>`
    : '';

  if (converted !== raw) {
    // Link convertible — mostrar resultado
    span.innerHTML = `${platformBadge}<span style="color:#f7d08a;font-size:.55rem">⚡ Convertido →</span> <span style="opacity:.6;font-size:.52rem;word-break:break-all">${escapeHtml(converted)}</span>`;
  } else if (info.direct === false) {
    // Plataforma sin descarga directa
    span.innerHTML = `${platformBadge}<span style="color:var(--a);font-size:.55rem">⚠️ Sin descarga directa — el usuario verá la página de ${escapeHtml(info.label)}</span>`;
  } else if (info.direct === true || platform) {
    // Ya es link directo o plataforma reconocida
    span.innerHTML = `${platformBadge}<span style="color:#00e676;font-size:.55rem">✅ Link directo</span>`;
  } else {
    span.innerHTML = '';
  }
}

// ── AUTH ──────────────────────────────────────────────────────
function adminHeaders() {
  const h = { 'Content-Type': 'application/json' };
  if (ADMIN_SESSION) h['x-admin-session'] = ADMIN_SESSION;
  else if (ADMIN_KEY) h['x-admin-key'] = ADMIN_KEY;
  return h;
}

function _renderTurnstile() {
  const el = document.getElementById('ts-admin');
  if (!el || typeof window.turnstile === 'undefined') {
    if (el && !el.querySelector('iframe')) setTimeout(_renderTurnstile, 500);
    return;
  }
  if (_turnstileWidgetId !== null) return;
  try {
    _turnstileWidgetId = window.turnstile.render(el, {
      sitekey: '0x4AAAAAAClKd5T1R81GltW_',
      theme: document.documentElement.classList.contains('dark') ? 'dark' : 'light',
      size: 'normal',
      'error-callback': function (code) {
        // p. ej. 110200 = dominio no autorizado (previews/local). Sin
        // excepción sin capturar; el logout de guardia sigue en checkLogin.
        _tsAdminError = code || 'error';
        console.warn('Turnstile error:', code);
        const le = document.getElementById('login-err');
        if (le) le.textContent = '⚠️ Verificación no disponible en este entorno (preview/local). Entra desde el sitio principal.';
        return true;
      },
    });
  } catch (e) { console.warn('Turnstile render failed:', e); }
}

async function checkLogin() {
  const pwd = document.getElementById('pwd-input').value.trim();
  if (!pwd) return;
  const tsToken = document.querySelector('#ts-admin input[name="cf-turnstile-response"]')?.value
               || document.querySelector('input[name="cf-turnstile-response"]')?.value || '';
  const tsLoaded = document.querySelector('#ts-admin iframe');
  if (tsLoaded && !tsToken) {
    document.getElementById('login-err').textContent = '⚠️ Completa la verificación de seguridad';
    return;
  }
  if (!tsToken && _tsAdminError) {
    // Widget caído (p. ej. dominio preview): no enviar token vacío — evita el
    // rechazo server-side y la alerta "TURNSTILE FALLO ADMIN" en Telegram.
    document.getElementById('login-err').textContent = '⚠️ Verificación no disponible en este entorno (preview/local). Entra desde el sitio principal.';
    return;
  }
  const btn = document.querySelector('.login-btn');
  btn.disabled = true; btn.innerHTML = '<i class="fas fa-spinner fa-spin"></i> Verificando...';
  try {
    const res = await fetch(`${BACKEND}/api/admin/auth`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ password: pwd, turnstileToken: tsToken }),
    });
    const data = await res.json().catch(() => ({}));
    if (res.ok && data.ok) {
      ADMIN_KEY = pwd;
      ADMIN_SESSION = data.sessionToken || '';
      document.getElementById('login-screen').style.display = 'none';
      document.getElementById('admin-wrap').style.display = 'flex';
      document.getElementById('admin-wrap').style.flexDirection = 'column';
      const appsRes = await fetch(`${BACKEND}/api/admin/apps`, { headers: adminHeaders() });
      if (appsRes.ok) {
        const appsData = await appsRes.json();
        initAdmin(appsData.apps);
      }
    } else if (res.status === 429) {
      document.getElementById('login-err').textContent = '🚫 ' + (data.error || 'Demasiados intentos. Espera 15 minutos.');
    } else if (res.status === 403 && data.error?.includes('anti-bots')) {
      document.getElementById('login-err').textContent = '⚠️ Verificación de seguridad fallida. Recarga la página.';
    } else {
      document.getElementById('login-err').textContent = '❌ Contraseña incorrecta';
      document.getElementById('pwd-input').value = '';
    }
  } catch {
    document.getElementById('login-err').textContent = '❌ Error de conexión con el servidor';
  }
  btn.disabled = false; btn.innerHTML = '<i class="fas fa-unlock"></i> Ingresar';
}
document.addEventListener('DOMContentLoaded', () => {
  document.getElementById('pwd-input')?.addEventListener('keydown', e => { if (e.key === 'Enter') checkLogin(); });
  _renderTurnstile();
});

function logout() {
  ADMIN_KEY = '';
  ADMIN_SESSION = '';
  document.getElementById('login-screen').style.display = 'flex';
  document.getElementById('admin-wrap').style.display = 'none';
  document.getElementById('pwd-input').value = '';
  document.getElementById('login-err').textContent = '';
  if (_turnstileWidgetId !== null && typeof window.turnstile !== 'undefined') {
    try { window.turnstile.reset(_turnstileWidgetId); } catch (e) {}
    _turnstileWidgetId = null;
  }
}

// ── TABS ──────────────────────────────────────────────────────
function switchTab(id, btn) {
  document.querySelectorAll('.tab-panel').forEach(p => p.classList.remove('active'));
  document.querySelectorAll('.admin-tab').forEach(b => b.classList.remove('active'));
  document.getElementById('tab-' + id).classList.add('active');
  btn.classList.add('active');
  if (id === 'requests') loadAdminRequests();
  if (id === 'codesu')   loadCodeSuPanel();
  if (id === 'stats')    { loadAdminRatings(); loadSupabaseStats(); }
  if (id === 'add')      renderAddForm();
  if (id === 'visitors') loadVisitors();
  if (id === 'status')   { checkStatus(); checkKeys(); }
  if (id === 'push')     {
    const summary = document.getElementById('push-summary');
    if (summary) summary.textContent = 'Se enviará a todos los dispositivos suscritos y activos.';
    loadReleasesList();
  }
  if (id === 'dbrun')    updateDbRunBtn();
  if (id === 'live')     startLiveFeed();
  if (id === 'github') {
    loadGhAutomation();
    loadGhJobs();
    setTimeout(() => { loadGhSecrets(); loadGhSecretAudit(); loadGhVariables(); }, 300);
    const firstSub = document.querySelector('.gh-subnav .gh-sub');
    if (firstSub) ghSub('overview', firstSub);
  }
  if (id === 'config') loadAdminConfig();
}

function clearAdminPush() {
  const t = document.getElementById('push-title');
  const b = document.getElementById('push-body');
  const u = document.getElementById('push-url');
  const ty = document.getElementById('push-type');
  if (t) t.value = '';
  if (b) b.value = '';
  if (u) u.value = '/';
  if (ty) ty.value = 'announcement';
  toast('🧹 Formulario limpio');
}

async function sendAdminBroadcast() {
  const title = document.getElementById('push-title')?.value.trim();
  const body = document.getElementById('push-body')?.value.trim();
  const url = document.getElementById('push-url')?.value.trim() || '/';
  const type = document.getElementById('push-type')?.value || 'announcement';
  if (!title || !body) {
    toast('⚠️ Completa el título y el mensaje antes de enviar');
    return;
  }

  const btn = document.getElementById('push-send-btn');
  if (btn) {
    btn.disabled = true;
    btn.innerHTML = '<i class="fas fa-spinner fa-spin"></i> Enviando...';
  }

  try {
    const res = await fetch(`${BACKEND}/api/admin/push/broadcast`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...adminHeaders() },
      body: JSON.stringify({ title, body, url, type })
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || 'Error enviando la notificación');

    const summary = document.getElementById('push-summary');
    if (summary) {
      // Desglose real (antes solo se mostraba "sent de total" sin decir
      // por qué fallaba nada). Ahora se ve cuánto es web vs Android, y el
      // motivo exacto de cada fallo (útil para detectar suscripciones
      // muertas por rotación de VAPID, tokens FCM inválidos, etc).
      const webPart     = `Web: ${data.sentWeb ?? 0}/${data.webTotal ?? 0}`;
      const androidPart = `Android: ${data.sentAndroid ?? 0}/${data.androidTotal ?? 0}`;
      let html = `✅ Push enviado: ${data.sent || 0} de ${data.total || 0} dispositivos (${webPart} · ${androidPart}).`;
      // Android 0/0 puede significar dos cosas muy distintas: (a) FCM está
      // deshabilitado en el backend (falta FIREBASE_SERVICE_ACCOUNT en las
      // variables de entorno de Render — ningún dispositivo se intenta
      // siquiera), o (b) FCM sí está activo pero ningún token de Android
      // llegó a guardarse (fallo de red en la app o tabla fcm_tokens vacía).
      // Sin esta distinción, "0/0" no dice si hay que revisar el servidor
      // o el cliente.
      if ((data.androidTotal ?? 0) === 0) {
        if (data.fcmEnabled === false) {
          html += '<br><span style="color:#ffb74d">⚠️ FCM está deshabilitado en el servidor — falta la variable de entorno <code>FIREBASE_SERVICE_ACCOUNT</code> en Render. Ningún push a Android se está ni intentando.</span>';
        } else {
          html += '<br><span style="color:#ffb74d">⚠️ FCM está habilitado pero no hay ningún token de Android registrado (tabla vacía). Abre la app en un dispositivo Android y revisa los logs del backend al iniciar sesión — debería llamarse a /api/push/fcm-subscribe.</span>';
        }
      }
      if (Array.isArray(data.failures) && data.failures.length) {
        html += '<br><span style="opacity:.75">Fallos:</span><ul style="margin:4px 0 0 18px;padding:0;font-size:.85em;opacity:.85">' +
          data.failures.map(f =>
            `<li>[${f.kind}] code ${f.code ?? '?'} — ${(f.message || '').toString().slice(0, 120)}</li>`
          ).join('') + '</ul>';
      }
      summary.innerHTML = html;
    }
    toast(`📲 Push enviado · ${data.sent || 0} dispositivos`);
    document.getElementById('push-title').value = '';
    document.getElementById('push-body').value = '';
    document.getElementById('push-url').value = '/';
  } catch (e) {
    toast('❌ ' + e.message);
  } finally {
    if (btn) {
      btn.disabled = false;
      btn.innerHTML = '<i class="fas fa-paper-plane"></i> Enviar a todos';
    }
  }
}

// ── CODEHUB RELEASES ────────────────────────────────────────────
function escapeHtml(str) {
  return String(str == null ? '' : str)
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}

async function publishRelease() {
  const title   = document.getElementById('release-title')?.value.trim();
  const body    = document.getElementById('release-body')?.value.trim() || '';
  const version = document.getElementById('release-version')?.value.trim() || '';
  const url     = document.getElementById('release-url')?.value.trim() || '/';
  const type    = document.getElementById('release-type')?.value || 'release';
  if (!title) {
    toast('⚠️ Escribe el título del release antes de publicar');
    return;
  }

  const btn = document.getElementById('release-send-btn');
  if (btn) { btn.disabled = true; btn.innerHTML = '<i class="fas fa-spinner fa-spin"></i> Publicando...'; }

  try {
    const res = await fetch(`${BACKEND}/api/admin/releases`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...adminHeaders() },
      body: JSON.stringify({ title, body, version, url, type }),
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || 'Error publicando el release');

    toast('🚀 Release publicado' + (data.push?.sent ? ' · push a ' + data.push.sent + ' dispositivos' : ''));
    ['release-title','release-body','release-version'].forEach(id => {
      const el = document.getElementById(id);
      if (el) el.value = '';
    });
    loadReleasesList();
  } catch (e) {
    toast('❌ ' + e.message);
  } finally {
    if (btn) {
      btn.disabled = false;
      btn.innerHTML = '<i class="fas fa-rocket"></i> Publicar release';
    }
  }
}

async function loadReleasesList() {
  const box = document.getElementById('release-list');
  if (!box) return;
  try {
    const res = await fetch(`${BACKEND}/api/admin/releases`, {
      headers: { 'x-admin-session': ADMIN_SESSION || ADMIN_KEY },
    });
    const data = await res.json().catch(() => ({}));
    const list = data.releases || [];
    if (!list.length) {
      box.innerHTML = '<div style="font-size:.68rem;color:var(--muted);font-family:var(--mono)">Todavía no hay releases publicados.</div>';
      return;
    }
    box.innerHTML = list.map(r =>
      '<div style="display:flex;align-items:flex-start;gap:.6rem;padding:.6rem 0;border-top:1px solid var(--border);justify-content:space-between">' +
        '<div style="min-width:0">' +
          '<div style="font-size:.72rem;font-weight:700;color:var(--text)">' +
            (r.version ? '🚀 CodeHub ' + escapeHtml(r.version) + ' — ' : '🚀 ') + escapeHtml(r.title) +
          '</div>' +
          (r.body ? '<div style="font-size:.66rem;color:var(--muted);margin-top:.2rem">' + escapeHtml(r.body).slice(0, 100) + '</div>' : '') +
          '<div style="font-size:.6rem;color:var(--muted);font-family:var(--mono);margin-top:.2rem">' + new Date(r.createdAt).toLocaleString('es-GT') + '</div>' +
        '</div>' +
        '<button class="blog-btn-sec" style="padding:.3rem .5rem;font-size:.6rem" onclick="deleteRelease(\'' + r._id + '\')"><i class="fas fa-trash"></i></button>' +
      '</div>'
    ).join('');
  } catch (e) {
    box.innerHTML = '<div style="font-size:.68rem;color:#ff6b6b">Error cargando releases.</div>';
  }
}

async function deleteRelease(id) {
  if (!confirm('¿Eliminar este release? Los usuarios ya notificados lo conservarán en su campana.')) return;
  try {
    const res = await fetch(`${BACKEND}/api/admin/releases/${id}`, {
      method: 'DELETE',
      headers: { 'x-admin-session': ADMIN_SESSION || ADMIN_KEY },
    });
    if (!res.ok) throw new Error((await res.json()).error);
    toast('🗑️ Release eliminado');
    loadReleasesList();
  } catch (e) { toast('❌ ' + e.message); }
}

// ── INIT ──────────────────────────────────────────────────────
let appsData = [];

function initAdmin(apps) {
  appsData = apps || [];
  renderApps();
  loadAdminStats();
}

// ── GITHUB AUTOMATION ─────────────────────────────────────────
// La lista de workflows se construye SIEMPRE desde GitHub
// (GET /api/admin/github/workflows), así refleja los flujos actuales y
// los que se agreguen en el futuro sin tocar código.
// GH_WF_META solo aporta icono/descripción/dry-run; un workflow nuevo
// sin metadata igual aparece con su nombre real del repo.
const GH_WF_META = {
  'seed-foss-catalog.yml':    { icon: '🌱', name: 'Seed catálogo FOSS',          desc: 'Upsert de las apps de foss-catalog-seed.json en MongoDB + check de versiones.' },
  'dedupe-catalog.yml':       { icon: '🧹', name: 'Limpiar duplicados',          desc: 'Elimina apps duplicadas (dry-run por defecto).' },
  'enrich-app-logos.yml':     { icon: '🖼️', name: 'Aplicar logos FOSS',          desc: 'Universal: para cualquier app open source (nueva o existente) sin logo oficial (portada opengraph o vacío), busca el logo real y lo sube a img/. No toca logos locales ni URLs puestas a mano.', hasDryRun: true },
  'build-apk.yml':            { icon: '📱', name: 'Compilar APK Android',        desc: 'Compila el APK nativo de CodeHub con Bubblewrap/TWA. Genera release con el APK para descarga directa.' },
  'autoscript.yml':           { icon: '⚡', name: 'CodeHub AutoScript',          desc: 'Automatización general del repositorio.' },
  'deploy.yml':               { icon: '🚀', name: 'CodeHub CI/CD',               desc: 'Pipeline de integración y despliegue continuo.' },
  'preview.yml':              { icon: '👁️', name: 'Vista previa de Vercel',      desc: 'Preview de despliegue por pull request.' },
  'quality.yml':              { icon: '✅', name: 'Control de calidad',           desc: 'Checks de calidad del código.' },
  'generate-cert-pin.yml':    { icon: '🔐', name: 'Generar Cert Pin',            desc: 'Calcula el pin del certificado del APK.' },
  'keystore-generate.yml':    { icon: '🔑', name: 'Generar keystore (una vez)',  desc: 'Crea el almacén de claves de release del APK.' },
  'vapid-keys.yml':           { icon: '📡', name: 'Setup VAPID Keys (Render)',   desc: 'Configura las claves VAPID de push sincronizadas con Render.' },
};
let _ghWfList = null; // cache { path, name, state, html_url } de la última carga

function wfMeta(file) {
  const m = GH_WF_META[file] || {};
  return { icon: m.icon || '⚙️', name: m.name || '', desc: m.desc || '', hasDryRun: !!m.hasDryRun };
}

function wfName(file) {
  const cached = (_ghWfList || []).find(w => w.path === file);
  const meta = wfMeta(file);
  return (cached && cached.name) || meta.name || file;
}

async function loadGhAutomation() {
  const listEl = document.getElementById('gh-workflow-list');
  if (!listEl) return;
  listEl.innerHTML = '<div style="color:var(--muted);font-size:.72rem">Cargando workflows…</div>';
  let workflows = [];
  try {
    const res = await fetch(`${BACKEND}/api/admin/github/workflows`, { headers: adminHeaders() });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
      listEl.innerHTML = `<div style="color:var(--muted);font-size:.72rem">${escapeHtml(data.error || 'Error cargando workflows')}</div>`;
      return;
    }
    workflows = data.workflows || [];
    _ghWfList = workflows;
  } catch (e) {
    listEl.innerHTML = `<div style="color:var(--muted);font-size:.72rem">Error de conexión: ${escapeHtml(e.message)}</div>`;
    return;
  }
  if (!workflows.length) {
    listEl.innerHTML = '<div style="color:var(--muted);font-size:.72rem">No hay workflows en el repositorio.</div>';
    return;
  }
  let runs = {};
  try {
    const r = await fetch(`${BACKEND}/api/admin/github/runs`, { headers: adminHeaders() });
    if (r.ok) ({ runs } = await r.json());
  } catch {}
  listEl.innerHTML = workflows.map(w => {
    const meta = wfMeta(w.path);
    const last = runs[w.path];
    const stateBadge = w.state !== 'active'
      ? `<span class="live-badge wf" style="margin-left:.35rem">⛔ ${escapeHtml(w.state || 'deshabilitado')}</span>` : '';
    const runLine = last
      ? `<div style="font-size:.7rem;color:var(--muted);margin-top:.3rem;display:flex;align-items:center;gap:.45rem;flex-wrap:wrap">
          ${last.conclusion === 'success' ? '✅' : (last.conclusion ? '❌' : (last.status === 'completed' ? '⚠️' : '⏳'))}
          <span>${escapeHtml(last.status)}${last.conclusion ? ' / ' + escapeHtml(last.conclusion) : ''}</span>
          <span>${new Date(last.created_at).toLocaleString()}</span>
          <a href="${last.html_url}" target="_blank" rel="noopener" style="color:var(--a)">ver run ↗</a>
        </div>`
      : '<div style="font-size:.7rem;color:var(--muted);margin-top:.3rem">sin ejecuciones todavía</div>';
    return `
     <div class="blog-row" style="display:flex;align-items:flex-start;gap:.8rem;justify-content:space-between;flex-wrap:wrap;padding:.7rem;border:1px solid var(--border);border-radius:9px;margin-bottom:.55rem">
       <div style="min-width:0;flex:1">
         <div style="font-weight:700;font-size:.8rem">${meta.icon} ${escapeHtml(w.name || meta.name || w.path)}${stateBadge}</div>
         <div style="font-size:.68rem;color:var(--muted);font-family:var(--mono)">${escapeHtml(w.path)}</div>
         ${meta.desc ? `<div style="font-size:.7rem;color:var(--muted);margin-top:.15rem">${escapeHtml(meta.desc)}</div>` : ''}
         ${meta.hasDryRun ? `
         <div style="display:flex;gap:.5rem;margin-top:.5rem;flex-wrap:wrap;align-items:center">
           <label class="live-check" title="En modo dry-run el workflow solo reporta las apps candidatas, sin modificar nada">
             <input type="checkbox" id="wf-dry-${w.path}" checked> Dry-run
           </label>
           <span class="live-badge wf" title="Apps open source sin logo real (criterio de enrich-app-logos)">🖼️ <b id="logos-missing-count">…</b> sin logo real</span>
         </div>` : ''}
         ${runLine}
       </div>
       <button class="blog-btn-primary" onclick="dispatchWorkflow('${w.path}', this)" style="white-space:nowrap">
         <i class="fas fa-play"></i> Ejecutar
       </button>
     </div>`;
  }).join('');
  await loadLogosMissing().catch(() => {});
}

async function dispatchWorkflow(file, btn) {
  if (!confirm(`¿Disparar el workflow "${wfName(file)}"?`)) return;
  btn.disabled = true;
  btn.innerHTML = '<i class="fas fa-spinner fa-spin"></i> Disparando…';
  const dryBox = document.getElementById('wf-dry-' + file);
  const inputs = (dryBox && dryBox.checked) ? { dry_run: true } : {};
  try {
    const res = await fetch(`${BACKEND}/api/admin/github/dispatch`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...adminHeaders() },
      body: JSON.stringify({ workflow: file, inputs }),
    });
    const data = await res.json().catch(() => ({}));
    if (res.ok) {
      toast('🚀 Workflow disparado. Su estado se actualiza a continuación.');
      setTimeout(loadGhAutomation, 4000);
      setTimeout(() => loadLiveFeed(true), 1500);
    } else {
      alert('❌ ' + (data.error || 'Error disparando workflow'));
    }
  } catch (e) {
    alert('❌ Error de conexión: ' + e.message);
  }
  btn.disabled = false;
  btn.innerHTML = '<i class="fas fa-play"></i> Ejecutar';
}

// ── TAREAS PROGRAMADAS (cron jobs de Render) ──────────────────
// No son workflows de GitHub: corren en Render (render.yaml). El
// backend los expone en /api/admin/jobs; aquí solo se muestran.
function cronHuman(sched) {
  const m = /^(\d+) (\*|\d+|\d+\/\d+) (\*|\d+) (\*|\*\/\d+) (\*)$/.exec((sched || '').trim());
  if (!m) return sched || '';
  const [, min, hr, dom, mon, dow] = m;
  const time = `${hr.padStart(2, '0')}:${min.padStart(2, '0')}`;
  if (dom === '*' && mon === '*') {
    if (hr === '*/12') return `cada 12 horas (min ${min.padStart(2, '0')})`;
    if (hr === '*/6') return `cada 6 horas (min ${min.padStart(2, '0')})`;
    if (hr === '*') return 'cada hora';
    if (dow === '*') return `todos los días a las ${time} UTC`;
  }
  return sched + ' UTC';
}

async function loadGhJobs() {
  const el = document.getElementById('gh-render-jobs');
  if (!el) return;
  el.innerHTML = '<div style="color:var(--muted);font-size:.72rem">Cargando tareas programadas…</div>';
  try {
    const res = await fetch(`${BACKEND}/api/admin/jobs`, { headers: adminHeaders() });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) { el.innerHTML = `<div style="color:var(--muted);font-size:.72rem">${escapeHtml(data.error || 'Error cargando cron jobs')}</div>`; return; }
    const jobs = data.jobs || [];
    if (!jobs.length) { el.innerHTML = '<div style="color:var(--muted);font-size:.72rem">No hay cron jobs definidos en render.yaml.</div>'; return; }
    el.innerHTML = jobs.map(j => `
     <div class="blog-row" style="display:flex;align-items:flex-start;gap:.8rem;justify-content:space-between;flex-wrap:wrap;padding:.7rem;border:1px solid var(--border);border-radius:9px;margin-bottom:.55rem">
       <div style="min-width:0;flex:1">
         <div style="font-weight:700;font-size:.8rem">${j.icon || '⏰'} ${escapeHtml(j.name)}</div>
         ${j.desc ? `<div style="font-size:.7rem;color:var(--muted);margin-top:.15rem">${escapeHtml(j.desc)}</div>` : ''}
         <div style="font-size:.68rem;color:var(--muted);font-family:var(--mono);margin-top:.15rem">${escapeHtml(j.schedule)} · ${escapeHtml(j.startCommand)}</div>
         <div style="font-size:.72rem;margin-top:.25rem">${escapeHtml(cronHuman(j.schedule))}</div>
         ${j.envKeys && j.envKeys.length ? `<div style="font-size:.68rem;color:var(--muted);margin-top:.3rem">Requiere env del job: <code>${j.envKeys.map(escapeHtml).join('</code>, <code>')}</code></div>` : ''}
       </div>
     </div>`).join('');
  } catch (e) {
    el.innerHTML = `<div style="color:var(--muted);font-size:.72rem">Error de conexión: ${escapeHtml(e.message)}</div>`;
  }
}

// ── EN VIVO — panel de registro de operaciones ejecutadas ────
let _liveTimer = null;
let _liveAuto  = true;
let _liveFilter = 'all';
let _liveBusy  = false;

function startLiveFeed() {
  loadLogosMissing();
  loadLiveFeed(true);
  if (_liveTimer) clearInterval(_liveTimer);
  _liveTimer = setInterval(() => {
    const panel = document.getElementById('tab-live');
    if (!_liveAuto || !panel || !panel.classList.contains('active')) return;
    loadLiveFeed(false);
  }, 6000);
}

function setLiveFilter(f) {
  _liveFilter = f;
  document.querySelectorAll('#live-filters .live-filter').forEach(b => {
    b.classList.toggle('on', b.dataset.lf === f);
  });
  loadLiveFeed(true);
}

async function toggleLiveAuto() {
  _liveAuto = !_liveAuto;
  const btn = document.getElementById('live-pause-btn');
  const dot = document.getElementById('live-dot');
  const sub = document.getElementById('live-sub');
  if (!btn) return;
  if (_liveAuto) {
    btn.innerHTML = '<i class="fas fa-pause"></i> Pausar';
    btn.classList.remove('secondary');
    dot.classList.remove('off');
    if (sub) sub.textContent = 'auto-refresh cada 6s';
    loadLiveFeed(true);
  } else {
    btn.innerHTML = '<i class="fas fa-play"></i> Reanudar';
    btn.classList.add('secondary');
    dot.classList.add('off');
    if (sub) sub.textContent = 'pausado';
  }
}

async function loadLiveFeed(force) {
  if (_liveBusy) return;
  _liveBusy = true;
  try {
    const res = await fetch(`${BACKEND}/api/admin/activity`, {
      headers: { 'x-admin-session': ADMIN_SESSION || ADMIN_KEY },
      cache: 'no-store',
    });
    if (!res.ok) throw new Error((await res.json().catch(() => ({}))).error || 'HTTP ' + res.status);
    const data = await res.json();
    renderLiveFeed(data, force);
  } catch (e) {
    const feed = document.getElementById('live-feed');
    if (feed) feed.innerHTML = `<div class="live-muted">⚠️ Error conectando: ${escapeHtml(e.message)}</div>`;
    const dot = document.getElementById('live-dot');
    if (dot) { dot.classList.add('error'); dot.classList.remove('off'); }
  } finally {
    _liveBusy = false;
  }
}

function liveTimeAgo(ts) {
  if (!ts) return '';
  const d = Math.max(0, Date.now() - ts);
  const s = Math.floor(d / 1000);
  if (s < 60) return 'ahora';
  const m = Math.floor(s / 60);
  if (m < 60) return m + 'm';
  const h = Math.floor(m / 60);
  if (h < 24) return h + 'h';
  return Math.floor(h / 24) + 'd';
}

function liveIcon(action) {
  if (action.startsWith('workflow.dispatch')) return '🚀';
  if (action.startsWith('db.run'))           return '🗄️';
  if (action === 'app.create')               return '➕';
  if (action === 'app.update')               return '✏️';
  if (action === 'app.delete')               return '🗑️';
  if (action.startsWith('app.apk'))          return '📦';
  if (action === 'seed')                     return '🌱';
  if (action === 'icon.extract')             return '🖼️';
  if (action === 'push.broadcast')           return '📢';
  if (action === 'release.create')           return '🏷️';
  if (action === 'config.update')            return '⚙️';
  if (action.startsWith('request'))          return '📥';
  if (action.startsWith('workflow'))         return '⚙️';
  return '●';
}

function liveLabel(action) {
  const t = String(action || 'op');
  if (t === 'workflow.dispatch') return 'Workflow disparado';
  if (t === 'db.run.mongo') return 'Script de DB · Mongo';
  if (t === 'db.run.supabase') return 'Script de DB · Supabase';
  if (t === 'app.create') return 'App creada';
  if (t === 'app.update') return 'App actualizada';
  if (t === 'app.delete') return 'App eliminada';
  if (t === 'app.apk.delete') return 'APK eliminado';
  if (t === 'seed') return 'Seed catálogo FOSS';
  if (t === 'icon.extract') return 'Logo extraído';
  if (t === 'push.broadcast') return 'Push broadcast';
  if (t === 'release.create') return 'Release publicado';
  if (t === 'config.update') return 'Config actualizada';
  if (t.startsWith('request')) return 'Solicitud actualizada';
  return t.split('.').map(x => x.charAt(0).toUpperCase() + x.slice(1)).join(' · ');
}

function liveDetail(details) {
  if (!details || typeof details !== 'object') return '';
  const parts = [];
  if (details.workflow) parts.push(details.workflow);
  if (details.appId) parts.push(details.appId);
  if (details.nombre) parts.push(String(details.nombre).slice(0, 40));
  if (details.created != null || details.updated != null) {
    parts.push('+' + (details.created || 0) + ' creadas · +' + (details.updated || 0) + ' actualizadas');
  }
  if (details.ok != null) parts.push(details.ok + '/' + details.total + ' ok');
  if (details.missing != null) parts.push(details.missing + ' faltantes');
  if (details.sent != null) parts.push(details.sent + ' enviados');
  if (details.title) parts.push(String(details.title).slice(0, 50));
  if (details.version) parts.push('v' + details.version);
  if (details.status) parts.push('estado: ' + details.status);
  if (details.fields && Array.isArray(details.fields)) parts.push('campos: ' + details.fields.slice(0, 6).join(', '));
  if (details.error) parts.push('✗ ' + String(details.error).slice(0, 80));
  return escapeHtml(parts.join(' · '));
}

function renderLiveFeed(data) {
  const dot = document.getElementById('live-dot');
  const sub = document.getElementById('live-sub');
  if (dot) { dot.classList.remove('error', 'off'); }
  if (sub) sub.textContent = 'fuente: ' + data.source + ' · server ' + new Date(data.serverTime).toLocaleTimeString();

  const ops = Array.isArray(data.ops) ? data.ops : [];
  const sourceNum = document.getElementById('live-source-num');
  if (sourceNum) sourceNum.textContent = (data.source === 'mongo' ? 'DB' : 'memoria').toUpperCase();

  const workflows = data.workflows || {};
  const wfList = Object.keys(workflows).sort();
  const wfCountEl = document.getElementById('live-workflow-num');
  if (wfCountEl) wfCountEl.textContent = wfList.length;

  const wfBox = document.getElementById('live-workflows');
  if (wfBox) {
    wfBox.innerHTML = wfList.map(f => {
      const r = workflows[f];
      if (!r) return `<div class="live-wf"><span style="font-size:1rem">🤖</span><span class="wfn">${escapeHtml(f)}</span><span class="wfr">sin runs</span></div>`;
      const run = r.status === 'in_progress' ? `<span class="pulse" style="color:#f0b95a">●</span>` : (r.conclusion === 'success' ? '✅' : (r.conclusion ? '❌' : '⚠️'));
      return `
        <div class="live-wf">
          <span style="font-size:1rem">${run}</span>
          <span class="wfn" title="${escapeHtml(r.display_title || '')}">${escapeHtml(f)}</span>
          <a class="wfr" href="${escapeHtml(r.html_url)}" target="_blank" rel="noopener">#${r.run_id}</a>
        </div>`;
    }).join('') || '<div class="live-muted">Sin datos de GitHub Actions</div>';
  }

  const filtered = _liveFilter === 'all' ? ops : ops.filter(o =>
    _liveFilter === 'error' ? o.status === 'error' : (o.kind || 'op') === _liveFilter
  );

  const opNum = document.getElementById('live-op-num');
  if (opNum) opNum.textContent = filtered.length;

  const feed = document.getElementById('live-feed');
  if (!feed) return;
  if (!filtered.length) {
    feed.innerHTML = `<div class="live-muted" style="padding:1rem">Sin registros${_liveFilter !== 'all' ? ' que coincidan con el filtro' : ''} todavía.</div>`;
    return;
  }
  feed.innerHTML = filtered.map(o => {
    const kind = o.kind || 'op';
    const isErr = o.status === 'error';
    const running = o.status === 'running';
    const badge = isErr ? 'err' : (running ? 'run' : (kind === 'workflow' ? 'wf' : 'ok'));
    const badgeText = isErr ? 'error' : (running ? 'en curso' : (kind === 'workflow' ? 'workflow' : 'ok'));
    return `
      <div class="live-row">
        <span style="font-size:1rem">${liveIcon(o.action)}</span>
        <div style="min-width:0;flex:1">
          <div class="live-title">${escapeHtml(liveLabel(o.action))}</div>
          <div class="live-detail">${liveDetail(o.details) || ''}</div>
          <div style="font-size:.62rem;color:var(--muted);margin-top:.1rem">${escapeHtml(o.actor || 'admin')}</div>
        </div>
        <span class="live-badge ${badge}">${badgeText}</span>
        <span class="live-time" title="${new Date(o.ts || Date.now()).toLocaleString()}">${liveTimeAgo(o.ts)}</span>
      </div>`;
  }).join('');
}

async function loadLogosMissing() {
  try {
    const res = await fetch(`${BACKEND}/api/admin/logos/missing`, {
      headers: { 'x-admin-session': ADMIN_SESSION || ADMIN_KEY },
      cache: 'no-store',
    });
    if (!res.ok) return;
    const data = await res.json();
    const n = data.missing ?? 0;
    document.querySelectorAll('#logos-missing-count').forEach(c => { c.textContent = n; });
    const liveN = document.getElementById('live-logo-num');
    if (liveN) liveN.textContent = n;
  } catch {}
}

async function runLogosDetected() {
  const dry = !!(document.getElementById('logos-dryrun') || {}).checked;
  const btn = document.getElementById('logos-run-btn');
  const resEl = document.getElementById('logos-result');
  if (!btn) return;
  btn.disabled = true;
  const orig = btn.innerHTML;
  btn.innerHTML = '<i class="fas fa-spinner fa-spin"></i> ' + (dry ? 'Analizando…' : 'Disparando…');
  try {
    const r = await fetch(`${BACKEND}/api/admin/github/dispatch`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...adminHeaders() },
      body: JSON.stringify({ workflow: 'enrich-app-logos.yml', inputs: dry ? { dry_run: true } : {} }),
    });
    const data = await r.json().catch(() => ({}));
    if (r.ok) {
      if (resEl) resEl.innerHTML = `<span style="color:#22c55e">✔</span> Workflow <code>enrich-app-logos.yml</code> disparado${dry ? ' en <b>dry-run</b>' : ''}. Revisá los runs en un momento.`;
      setTimeout(() => loadLiveFeed(true), 2000);
    } else {
      if (resEl) resEl.innerHTML = `<span style="color:#f87171">✘</span> ${escapeHtml(data.error || 'Error')}`;
    }
  } catch (e) {
    if (resEl) resEl.innerHTML = `<span style="color:#f87171">✘</span> Error de conexión: ${escapeHtml(e.message)}`;
  } finally {
    btn.disabled = false;
    btn.innerHTML = orig;
  }
}

function quickDispatch(file, btn) {
  if (!confirm('¿Disparar el workflow ' + file + '?')) return;
  const orig = btn.innerHTML;
  btn.disabled = true;
  btn.innerHTML = '<i class="fas fa-spinner fa-spin"></i> …';
  fetch(`${BACKEND}/api/admin/github/dispatch`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...adminHeaders() },
    body: JSON.stringify({ workflow: file }),
  })
    .then(r => r.json().catch(() => ({})))
    .then(d => {
      toast(d.ok ? '🚀 ' + file + ' disparado' : '❌ ' + (d.error || 'Error'));
      setTimeout(() => loadLiveFeed(true), 1500);
    })
    .catch(e => toast('❌ ' + e.message, 'error'))
    .finally(() => { if (btn) { btn.disabled = false; btn.innerHTML = orig; } });
}

// ── GITHUB SECRETS & VARIABLES ────────────────────────────────
async function loadGhSecrets() {
  const el = document.getElementById('gh-secrets-list');
  if (!el) return;
  try {
    const res = await fetch(`${BACKEND}/api/admin/github/secrets`, { headers: { 'x-admin-session': ADMIN_SESSION || ADMIN_KEY } });
    if (!res.ok) { el.innerHTML = `<div style="color:var(--muted);font-size:.7rem">Error: ${escapeHtml((await res.json()).error || '')}</div>`; return; }
    const { secrets } = await res.json();
    if (!secrets.length) { el.innerHTML = '<div style="color:var(--muted);font-size:.7rem">Sin secrets configurados</div>'; return; }
    el.innerHTML = secrets.map(s => `
      <div style="display:flex;align-items:center;justify-content:space-between;padding:.4rem .5rem;border:1px solid var(--border);border-radius:8px;margin-bottom:.35rem;font-size:.72rem">
        <div style="display:flex;align-items:center;gap:.5rem;min-width:0">
          <span style="color:var(--text);font-weight:600;font-family:var(--mono)">${s.name}</span>
          <span style="color:var(--muted);font-size:.65rem">actualizado: ${new Date(s.updated_at).toLocaleDateString()}</span>
        </div>
        <button class="blog-btn-danger" onclick="deleteGhSecret('${s.name}')" style="font-size:.65rem;padding:.25rem .5rem">
          <i class="fas fa-trash"></i>
        </button>
      </div>
    `).join('');
  } catch (e) { el.innerHTML = `<div style="color:var(--muted);font-size:.7rem">Error: ${escapeHtml(e.message)}</div>`; }
}

async function loadGhSecretAudit() {
  const el = document.getElementById('gh-secrets-audit');
  if (!el) return;
  el.innerHTML = '<div style="color:var(--muted);font-size:.7rem">Revisando secrets requeridos…</div>';
  try {
    const res = await fetch(`${BACKEND}/api/admin/github/secrets/audit`, {
      headers: { 'x-admin-session': ADMIN_SESSION || ADMIN_KEY }, cache: 'no-store',
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok || !data.ok) throw new Error(data.error || `HTTP ${res.status}`);
    const labels = {
      missing: ['Falta', '#fb7185'], rotate: ['Rotación sugerida', '#fb923c'],
      review: ['Revisar antigüedad', '#facc15'], unknown: ['Fecha no disponible', 'var(--muted)'],
      ok: ['Configurado', '#4ade80'],
    };
    const rows = (data.required || []).map(item => {
      const [label, color] = labels[item.status] || labels.unknown;
      const detail = item.status === 'missing' ? 'No existe como secret del repo'
        : item.age_days == null ? 'GitHub no devolvió fecha de actualización'
          : `Actualizado hace ${item.age_days} días`;
      return `<div style="display:grid;grid-template-columns:minmax(0,.8fr) minmax(0,1fr) minmax(0,2fr);gap:.45rem;align-items:start;padding:.42rem .5rem;border-bottom:1px solid var(--border);font-size:.68rem">
        <code style="color:var(--text);overflow-wrap:anywhere">${escapeHtml(item.name)}</code>
        <span style="color:${color}">${label} · ${detail}</span>
        <span style="color:var(--muted);overflow-wrap:anywhere">${(item.workflows || []).map(escapeHtml).join(', ')}</span>
      </div>`;
    }).join('') || '<div style="color:var(--muted);font-size:.7rem">No se encontraron referencias a secrets en los workflows.</div>';
    const runtimeLabels = {
      connected: ['Conectado', '#4ade80'], client_ready: ['Cliente configurado', '#4ade80'],
      enabled: ['Habilitado', '#4ade80'], configured_unverified: ['Presente; valor no validado', '#facc15'],
      memory_fallback: ['Usa caché en memoria', '#facc15'], missing: ['Falta en Render', '#fb7185'],
    };
    const runtimeRows = (data.runtime || []).map(item => {
      const [label, color] = runtimeLabels[item.status] || ['Estado no comprobado', 'var(--muted)'];
      return `<div style="display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1.2fr) minmax(0,1fr);gap:.45rem;align-items:start;padding:.42rem .5rem;border-bottom:1px solid var(--border);font-size:.68rem">
        <code style="color:var(--text);overflow-wrap:anywhere">${escapeHtml(item.name)}</code>
        <span style="color:var(--muted)">${escapeHtml(item.service)}</span>
        <span style="color:${color}">${label}${item.required ? ' · requerido' : ' · opcional'}</span>
      </div>`;
    }).join('');
    const missing = (data.required || []).filter(item => item.status === 'missing').length;
    const rotate = (data.required || []).filter(item => item.status === 'rotate').length;
    const review = (data.required || []).filter(item => item.status === 'review').length;
    el.innerHTML = `<div style="display:flex;gap:.45rem;flex-wrap:wrap;margin-bottom:.45rem;font-size:.67rem">
      <span class="live-badge">${data.required?.length || 0} requeridos</span>
      <span class="live-badge" style="color:#fb7185">${missing} faltantes</span>
      <span class="live-badge" style="color:#fb923c">${rotate} rotación sugerida</span>
      <span class="live-badge" style="color:#facc15">${review} por revisar</span>
    </div><div style="font-size:.7rem;color:var(--text);font-weight:700;margin:.55rem 0 .3rem">GitHub Actions · secretos requeridos por workflow</div>
    <div style="border:1px solid var(--border);border-radius:8px;overflow:hidden">${rows}</div>
    <div style="font-size:.7rem;color:var(--text);font-weight:700;margin:.65rem 0 .3rem">CodeHub en Render · variables del proceso</div>
    <div style="border:1px solid var(--border);border-radius:8px;overflow:hidden">${runtimeRows || '<div style="padding:.5rem;color:var(--muted);font-size:.7rem">Sin datos de runtime</div>'}</div>
    <div style="font-size:.64rem;color:var(--muted);margin-top:.45rem;line-height:1.5">GitHub no expone valores ni vencimientos. La antigüedad recomienda revisión a 90 días y rotación a 180; no confirma expiración. Render informa presencia y conexión cuando puede, pero no valida cada valor de proveedor ni revela credenciales.</div>`;
  } catch (e) {
    el.innerHTML = `<div style="color:#fb7185;font-size:.7rem">No se pudo auditar: ${escapeHtml(e.message)}</div>`;
  }
}

async function saveGhSecret() {
  const nameEl = document.getElementById('gh-secret-name');
  const valueEl = document.getElementById('gh-secret-value');
  const name = nameEl?.value?.trim();
  const value = valueEl?.value?.trim();
  if (!name || !value) { toast('⚠️ Completa nombre y valor', 'warn'); return; }
  if (!confirm(`¿Guardar secret "${name}"?`)) return;
  try {
    const res = await fetch(`${BACKEND}/api/admin/github/secrets`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...adminHeaders() },
      body: JSON.stringify({ name, value }),
    });
    const data = await res.json();
    if (res.ok) {
      toast(`✅ Secret "${name}" guardado`);
      nameEl.value = '';
      valueEl.value = '';
      loadGhSecrets();
      loadGhSecretAudit();
    } else {
      toast(`❌ Error: ${data.error}`, 'error');
    }
  } catch (e) { toast(`❌ Error: ${e.message}`, 'error'); }
}

async function deleteGhSecret(name) {
  if (!confirm(`¿Eliminar secret "${name}"?`)) return;
  try {
    const res = await fetch(`${BACKEND}/api/admin/github/secrets/${encodeURIComponent(name)}`, {
      method: 'DELETE',
      headers: { 'x-admin-session': ADMIN_SESSION || ADMIN_KEY },
    });
    const data = await res.json();
    if (res.ok) {
      toast(`🗑️ Secret "${name}" eliminado`);
      loadGhSecrets();
      loadGhSecretAudit();
    } else {
      toast(`❌ Error: ${data.error}`, 'error');
    }
  } catch (e) { toast(`❌ Error: ${e.message}`, 'error'); }
}

async function loadGhVariables() {
  const el = document.getElementById('gh-variables-list');
  if (!el) return;
  try {
    const res = await fetch(`${BACKEND}/api/admin/github/variables`, { headers: { 'x-admin-session': ADMIN_SESSION || ADMIN_KEY } });
    if (!res.ok) { el.innerHTML = `<div style="color:var(--muted);font-size:.7rem">Error: ${escapeHtml((await res.json()).error || '')}</div>`; return; }
    const { variables } = await res.json();
    if (!variables.length) { el.innerHTML = '<div style="color:var(--muted);font-size:.7rem">Sin variables configuradas</div>'; return; }
    el.innerHTML = variables.map(v => `
      <div style="display:flex;align-items:center;justify-content:space-between;padding:.4rem .5rem;border:1px solid var(--border);border-radius:8px;margin-bottom:.35rem;font-size:.72rem">
        <div style="display:flex;align-items:center;gap:.5rem;min-width:0;flex:1">
          <span style="color:var(--text);font-weight:600;font-family:var(--mono)">${v.name}</span>
          <span style="color:var(--muted);font-family:var(--mono);font-size:.65rem;max-width:200px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap">${v.value}</span>
        </div>
        <button class="blog-btn-danger" onclick="deleteGhVariable('${v.name}')" style="font-size:.65rem;padding:.25rem .5rem">
          <i class="fas fa-trash"></i>
        </button>
      </div>
    `).join('');
  } catch (e) { el.innerHTML = `<div style="color:var(--muted);font-size:.7rem">Error: ${escapeHtml(e.message)}</div>`; }
}

async function saveGhVariable() {
  const nameEl = document.getElementById('gh-var-name');
  const valueEl = document.getElementById('gh-var-value');
  const name = nameEl?.value?.trim();
  const value = valueEl?.value?.trim();
  if (!name || !value) { toast('⚠️ Completa nombre y valor', 'warn'); return; }
  if (!confirm(`¿Guardar variable "${name}" = "${value}"?`)) return;
  try {
    const res = await fetch(`${BACKEND}/api/admin/github/variables`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...adminHeaders() },
      body: JSON.stringify({ name, value }),
    });
    const data = await res.json();
    if (res.ok) {
      toast(`✅ Variable "${name}" guardada`);
      nameEl.value = '';
      valueEl.value = '';
      loadGhVariables();
    } else {
      toast(`❌ Error: ${data.error}`, 'error');
    }
  } catch (e) { toast(`❌ Error: ${e.message}`, 'error'); }
}

async function deleteGhVariable(name) {
  if (!confirm(`¿Eliminar variable "${name}"?`)) return;
  try {
    const res = await fetch(`${BACKEND}/api/admin/github/variables/${encodeURIComponent(name)}`, {
      method: 'DELETE',
      headers: { 'x-admin-session': ADMIN_SESSION || ADMIN_KEY },
    });
    const data = await res.json();
    if (res.ok) {
      toast(`🗑️ Variable "${name}" eliminada`);
      loadGhVariables();
    } else {
      toast(`❌ Error: ${data.error}`, 'error');
    }
  } catch (e) { toast(`❌ Error: ${e.message}`, 'error'); }
}

// ══════════════════════════════════════════════════════════════
// GITHUB — CONTROL TOTAL DEL REPOSITORIO
// Panel "Control total del repositorio" dentro del tab GitHub.
// Todas las operaciones pasan por /api/admin/github/* (backend con
// GITHUB_TOKEN) y escriben de verdad en wilson360-labs/CodeHub.
// ══════════════════════════════════════════════════════════════
let _ghBranch = 'main';
let _ghPath = '';
let _ghEdit = null;   // { path, sha, content } del archivo en edición
let _ghPRState = 'open';
let _ghIssState = 'open';

async function ghApi(path, opts) {
  const res = await fetch(BACKEND + path, Object.assign({
    headers: { 'Content-Type': 'application/json', ...adminHeaders() },
  }, opts || {}));
  let data = {};
  try { data = await res.json(); } catch (e) { data = {}; }
  if (!res.ok) throw new Error(data.error || ('HTTP ' + res.status));
  return data;
}

function ghSub(id, btn) {
  if (!btn) {
    btn = [].find.call(document.querySelectorAll('.gh-subnav .gh-sub'), b => (b.getAttribute('onclick') || '').includes("ghSub('" + id + "'"));
  }
  document.querySelectorAll('.gh-subnav .gh-sub').forEach(b => b.classList.toggle('active', b === btn));
  document.querySelectorAll('.gh-panel').forEach(p => p.classList.remove('active'));
  const panel = document.getElementById('gh-panel-' + id);
  if (!panel) return;
  panel.classList.add('active');
  if (id === 'overview')   loadGhOverview();
  if (id === 'commits')    loadGhCommits();
  if (id === 'files')      loadGhFiles(_ghPath);
  if (id === 'branches')   loadGhBranches();
  if (id === 'prs')        loadGhPulls();
  if (id === 'releases')   loadGhReleases();
  if (id === 'issues')     loadGhIssues();
  if (id === 'workflows')  loadGhWorkflows();
  if (id === 'extra')      loadGhExtra();
}

// ── Visión general ───────────────────────────────────────────
async function loadGhOverview() {
  const el = document.getElementById('gh-panel-overview');
  if (!el) return;
  el.innerHTML = '<div class="gh-empty">Cargando visión general…</div>';
  try {
    const [repo, tok] = await Promise.all([
      ghApi('/api/admin/github/repo'),
      ghApi('/api/admin/github/token-check'),
    ]);
    const r = repo.repo;
    const scopes = (tok.scopes && tok.scopes.length)
      ? tok.scopes.map(s => `<span class="gh-state-ok">${escapeHtml(s)}</span>`).join(' ')
      : '<span class="gh-state-bad">sin scopes reportados</span>';
    el.innerHTML = `
      <div class="card" style="margin-bottom:.8rem">
        <div class="gh-head">
          <a href="${r.html_url}" target="_blank" rel="noopener" style="font-weight:700;color:var(--a);font-size:.85rem"><i class="fab fa-github"></i> ${escapeHtml(r.full_name)}</a>
          <span class="gh-state-ok">${r.private ? '🔒 privado' : '🌐 público'}</span>
          ${r.archived ? '<span class="gh-state-bad">ARCHIVED</span>' : ''}
        </div>
        ${r.description ? `<div style="font-size:.75rem;color:var(--muted);margin-bottom:.6rem">${escapeHtml(r.description)}</div>` : ''}
        <div>
          <div class="gh-kv"><b>Token</b><span class="gh-mono">@${escapeHtml(tok.login || '?')}</span></div>
          <div class="gh-kv"><b>Scopes del token</b><span style="text-align:right">${scopes}</span></div>
          <div class="gh-kv"><b>Rama default</b><span class="gh-mono">${escapeHtml(r.default_branch)}</span></div>
          <div class="gh-kv"><b>Estrellas</b><span>${r.stargazers_count}</span></div>
          <div class="gh-kv"><b>Forks</b><span>${r.forks_count}</span></div>
          <div class="gh-kv"><b>Watchers</b><span>${r.watchers_count}</span></div>
          <div class="gh-kv"><b>PRs abiertos</b><span>${r.open_pulls_count}</span></div>
          <div class="gh-kv"><b>Issues abiertos</b><span>${r.open_issues_count}</span></div>
          <div class="gh-kv"><b>Lenguaje</b><span>${escapeHtml(r.language || '—')}</span></div>
          <div class="gh-kv"><b>Tamaño</b><span>${r.size_kb} KB</span></div>
          <div class="gh-kv"><b>Licencia</b><span>${escapeHtml(r.license || '—')}</span></div>
          <div class="gh-kv"><b>Último push</b><span>${fmtDate(r.pushed_at)}</span></div>
          <div class="gh-kv"><b>Creado</b><span>${fmtDate(r.created_at)}</span></div>
        </div>
      </div>
      <div class="gh-row"><span style="font-size:.75rem"><i class="fas fa-fire"></i> Token activo del repositorio.</span>
        <button class="gh-btn" onclick="loadGhOverview()"><i class="fas fa-rotate"></i> Refrescar</button></div>`;
  } catch (e) {
    el.innerHTML = `<div class="gh-empty"><span class="gh-state-bad">❌</span> ${escapeHtml(e.message)}</div>`;
  }
}

// ── Ramas ────────────────────────────────────────────────────
async function loadGhBranches() {
  const el = document.getElementById('gh-panel-branches');
  if (!el) return;
  el.innerHTML = `
    <div style="display:flex;gap:.5rem;flex-wrap:wrap;margin-bottom:.8rem">
      <input id="gh-new-branch" class="gh-input" style="flex:1;min-width:140px" placeholder="nombre-rama-nueva">
      <input id="gh-branch-from" class="gh-input" style="flex:1;min-width:110px" placeholder="desde (rama o SHA)" value="main">
      <button class="gh-btn gh-btn-ok" onclick="createGhBranch()"><i class="fas fa-plus"></i> Crear rama</button>
    </div>
    <div id="gh-branch-list"><div class="gh-empty">Cargando…</div></div>`;
  try {
    const { branches } = await ghApi('/api/admin/github/branches');
    const list = document.getElementById('gh-branch-list');
    list.innerHTML = branches.map(b => `
      <div class="gh-row">
        <span style="font-weight:600;font-size:.76rem"><i class="fas fa-code-branch"></i> ${escapeHtml(b.name)}</span>
        <span class="gh-mono">${b.sha ? b.sha.slice(0, 7) : ''}</span>
        <span style="display:flex;gap:.4rem;flex-wrap:wrap">
          <button class="gh-btn" onclick="_ghBranch='${b.name}';toast('Rama activa: ' + _ghBranch)"><i class="fas fa-arrow-right"></i> Usar</button>
          ${b.name !== 'main' ? `<button class="gh-btn gh-btn-danger" onclick="deleteGhBranch('${b.name}')"><i class="fas fa-trash"></i></button>` : ''}
        </span>
      </div>`).join('') || '<div class="gh-empty">Sin ramas</div>';
  } catch (e) {
    const list = document.getElementById('gh-branch-list');
    if (list) list.innerHTML = `<div class="gh-empty"><span class="gh-state-bad">❌</span> ${escapeHtml(e.message)}</div>`;
  }
}

async function createGhBranch() {
  const name = document.getElementById('gh-new-branch').value.trim();
  const from = document.getElementById('gh-branch-from').value.trim() || 'main';
  if (!name) { toast('⚠️ Escribe un nombre de rama'); return; }
  try {
    await ghApi('/api/admin/github/branches', { method: 'POST', body: JSON.stringify({ name, from }) });
    toast(`🌿 Rama "${name}" creada desde ${from}`);
    loadGhBranches();
  } catch (e) { toast('❌ ' + e.message, 'error'); }
}

async function deleteGhBranch(name) {
  if (!confirm(`¿Borrar la rama "${name}"? No se puede deshacer.`)) return;
  try {
    await ghApi('/api/admin/github/branches/' + encodeURIComponent(name), { method: 'DELETE' });
    toast(`🗑️ Rama "${name}" eliminada`);
    loadGhBranches();
  } catch (e) { toast('❌ ' + e.message, 'error'); }
}

// ── Commits ──────────────────────────────────────────────────
async function loadGhCommits() {
  const el = document.getElementById('gh-panel-commits');
  if (!el) return;
  el.innerHTML = `
    <div class="gh-head">
      <span class="gh-mono">rama</span>
      <input id="gh-commit-branch" class="gh-input" style="width:150px" value="${_ghBranch}" onchange="_ghBranch=this.value.trim()||'main'">
      <button class="gh-btn" onclick="loadGhCommits()"><i class="fas fa-rotate"></i> Cargar</button>
    </div>
    <div id="gh-commit-list"><div class="gh-empty">Cargando…</div></div>
    <div id="gh-commit-detail" style="margin-top:.7rem"></div>`;
  try {
    const { commits } = await ghApi('/api/admin/github/commits?branch=' + encodeURIComponent(_ghBranch) + '&per_page=25');
    const list = document.getElementById('gh-commit-list');
    list.innerHTML = commits.map(c => `
      <div class="gh-row" style="cursor:pointer" onclick="loadGhCommitDetail('${c.sha}')">
        <span style="font-weight:600;font-size:.76rem;flex:1;min-width:0">${escapeHtml(c.message)}</span>
        <span class="gh-mono">${c.short}</span>
        <span style="font-size:.68rem;color:var(--muted)">${fmtDate(c.date)} · ${escapeHtml(c.login || c.author)}</span>
      </div>`).join('') || '<div class="gh-empty">Sin commits</div>';
  } catch (e) {
    const list = document.getElementById('gh-commit-list');
    if (list) list.innerHTML = `<div class="gh-empty"><span class="gh-state-bad">❌</span> ${escapeHtml(e.message)}</div>`;
  }
}

async function loadGhCommitDetail(sha) {
  const el = document.getElementById('gh-commit-detail');
  if (!el) return;
  el.innerHTML = '<div class="gh-empty">Cargando detalle…</div>';
  try {
    const { commit } = await ghApi('/api/admin/github/commits/' + sha);
    const files = (commit.files || []).map(f => `
      <div style="margin-bottom:.75rem">
        <div style="font-size:.72rem;font-weight:600;color:var(--text)">${escapeHtml(f.filename)}
          <span style="color:var(--muted)">${escapeHtml(f.status)} · +${f.additions}/-${f.deletions}</span></div>
        ${f.patch ? `<pre class="gh-code">${escapeHtml(f.patch)}</pre>` : ''}
      </div>`).join('');
    el.innerHTML = `
      <div class="gh-kv"><b>${escapeHtml(commit.message.split('\n')[0])}</b><span class="gh-mono">${sha.slice(0, 7)}</span></div>
      <div class="gh-kv"><b>Autor</b><span>${escapeHtml(commit.author || '')} · ${fmtDate(commit.date)}</span></div>
      <div style="font-size:.72rem;color:var(--muted);margin:.3rem 0">${commit.total_files} archivos · +${commit.stats.additions}/-${commit.stats.deletions}</div>
      <button class="gh-btn" onclick="loadGhCommits()" style="margin-bottom:.6rem"><i class="fas fa-arrow-left"></i> Volver</button>
      ${files}`;
  } catch (e) { el.innerHTML = `<div class="gh-empty"><span class="gh-state-bad">❌</span> ${escapeHtml(e.message)}</div>`; }
}

// ── Archivos (navegador + editor + commits directos) ────────
async function loadGhFiles(path) {
  if (typeof path === 'string') _ghPath = path;
  _ghEdit = null;
  const el = document.getElementById('gh-panel-files');
  if (!el) return;
  el.innerHTML = `
    <div class="gh-head">
      <button class="gh-btn" onclick="showGhNewFile()"><i class="fas fa-file-circle-plus"></i> Nuevo archivo</button>
      <span class="gh-mono" style="margin-left:auto">${_ghBranch}</span>
    </div>
    <div class="gh-quick" id="gh-quick"></div>
    <div class="gh-crumbs" id="gh-crumbs"></div>
    <div id="gh-file-list" style="margin-top:.5rem"><div class="gh-empty">Cargando…</div></div>
    <div id="gh-file-editor" style="margin-top:.8rem"></div>`;
  const QUICK = [
    { path: '',            label: '🗂️ raíz' },
    { path: '.github/workflows', label: '⚙️ Disparos (Actions)' },
    { path: 'backend/scripts',   label: '🧩 Scripts admin' },
    { path: 'backend',           label: '🖥️ backend' },
    { path: 'data',              label: '📊 data' },
    { path: 'js',                label: '🧠 js' },
    { path: 'css',               label: '🎨 css' },
    { path: 'pages',             label: '📄 pages' },
  ];
  const q = document.getElementById('gh-quick');
  if (q) q.innerHTML = QUICK.map(x => `
    <button class="gh-qchip ${_ghPath === x.path ? 'on' : ''}" onclick="loadGhFiles('${x.path.replace(/'/g, "\\'")}')">${x.label}</button>`).join('');
  try {
    const data = await ghApi('/api/admin/github/contents?path=' + encodeURIComponent(_ghPath) + '&branch=' + encodeURIComponent(_ghBranch));
    const parts = _ghPath ? _ghPath.split('/') : [];
    let acc = '';
    let crumbs = `<button onclick="loadGhFiles('')" ${parts.length ? '' : 'style="color:var(--text);font-weight:700"'}>📁 /</button>`;
    parts.forEach((p, i) => {
      acc = acc ? acc + '/' + p : p;
      if (i < parts.length - 1) crumbs += `<span>/</span><button onclick="loadGhFiles('${acc.replace(/'/g, "\\'")}')">${escapeHtml(p)}</button>`;
      else crumbs += `<span>/</span><span style="color:var(--text)">${escapeHtml(p)}</span>`;
    });
    const crumbsEl = document.getElementById('gh-crumbs');
    if (crumbsEl) crumbsEl.innerHTML = crumbs;
    const list = document.getElementById('gh-file-list');
    if (data.kind === 'dir') {
      const dirs = (data.entries || []).filter(e => e.type === 'dir');
      const files = (data.entries || []).filter(e => e.type === 'file');
      const row = e => e.type === 'dir'
        ? `<div class="gh-row" style="cursor:pointer" onclick="loadGhFiles('${e.path.replace(/'/g, "\\'")}')"><span style="font-weight:600;font-size:.76rem"><i class="fas fa-folder"></i> ${escapeHtml(e.name)}</span><span class="gh-mono">/</span></div>`
        : `<div class="gh-row" style="cursor:pointer" onclick="loadGhFiles('${e.path.replace(/'/g, "\\'")}')"><span style="font-size:.76rem"><i class="fas fa-file-lines"></i> ${escapeHtml(e.name)}</span><span class="gh-mono">${e.size} B</span></div>`;
      list.innerHTML = [...dirs, ...files].map(row).join('') || '<div class="gh-empty">Carpeta vacía</div>';
      const ed = document.getElementById('gh-file-editor');
      if (ed) ed.innerHTML = '';
    } else {
      openGhFileEditor(data.path, data.sha, data.content, data.size);
    }
  } catch (e) {
    const list = document.getElementById('gh-file-list');
    if (list) list.innerHTML = `<div class="gh-empty"><span class="gh-state-bad">❌</span> ${escapeHtml(e.message)}</div>`;
  }
}

function openGhFileEditor(path, sha, content, size) {
  const ed = document.getElementById('gh-file-editor');
  if (!ed) return;
  const isWorkflow = /^\.github\/workflows\//.test(path || '');
  ed.innerHTML = `
    <div class="gh-kv"><b>${escapeHtml(path)}</b><span class="gh-mono">${size} B · sha ${sha ? sha.slice(0, 7) : 'nuevo'}</span></div>
    ${isWorkflow ? `<div class="gh-hint"><i class="fas fa-triangle-exclamation"></i> Workflow de GitHub Actions: tras guardar, el GITHUB_TOKEN de Render debe tener permiso <b>workflow</b>, si no GitHub rechaza el commit con error 422.</div>` : ''}
    <textarea id="gh-file-text" class="gh-input" style="width:100%;min-height:280px;margin:.5rem 0;font-size:.7rem" spellcheck="false"></textarea>
    <div style="display:flex;gap:.5rem;flex-wrap:wrap">
      <input id="gh-file-msg" class="gh-input" style="flex:2;min-width:160px" placeholder="Mensaje del commit (obligatorio)">
    </div>
    <div class="gh-file-actions">
      <button class="gh-btn gh-btn-ok" onclick="saveGhEditedFile()"><i class="fas fa-floppy-disk"></i> Guardar y commitear</button>
      <button class="gh-btn gh-btn-danger" onclick="deleteGhEditedFile()"><i class="fas fa-trash"></i> Eliminar</button>
      <button class="gh-btn" onclick="loadGhFilesBack()"><i class="fas fa-arrow-left"></i> Volver</button>
    </div>`;
  document.getElementById('gh-file-text').value = content || '';
  _ghEdit = { path, sha, content: content || '' };
}

function showGhNewFile() {
  const el = document.getElementById('gh-file-editor');
  if (!el) return;
  el.innerHTML = `
    <div class="gh-row" style="align-items:baseline">
      <span class="gh-mono">ruta</span>
      <input id="gh-new-path" class="gh-input" style="flex:1;min-width:120px" placeholder="ej: js/admin-health-check.js">
    </div>
    <textarea id="gh-file-text" class="gh-input" style="width:100%;min-height:240px;margin:.5rem 0;font-size:.7rem" spellcheck="false"></textarea>
    <div style="display:flex;gap:.5rem;flex-wrap:wrap">
      <input id="gh-file-msg" class="gh-input" style="flex:2;min-width:160px" placeholder="Mensaje del commit (obligatorio)">
      <button class="gh-btn gh-btn-ok" onclick="createGhNewFile()"><i class="fas fa-floppy-disk"></i> Crear y commitear</button>
      <button class="gh-btn" onclick="loadGhFilesBack()"><i class="fas fa-xmark"></i> Cancelar</button>
    </div>`;
  _ghEdit = null;
}

async function saveGhEditedFile() {
  if (!_ghEdit) return;
  const ta = document.getElementById('gh-file-text');
  const msg = document.getElementById('gh-file-msg');
  if (!ta || !msg) return;
  const content = ta.value;
  const message = (msg.value || '').trim();
  if (!message) { toast('⚠️ Escribe un mensaje de commit'); return; }
  if (content === _ghEdit.content && _ghEdit.sha) { toast('ℹ️ Sin cambios que guardar'); return; }
  try {
    await ghApi('/api/admin/github/contents', {
      method: 'PUT',
      body: JSON.stringify({ path: _ghEdit.path, content, message, branch: _ghBranch }),
    });
    toast('✅ Archivo guardado y commiteado en ' + _ghBranch);
    loadGhFilesBack();
  } catch (e) { toast('❌ ' + e.message, 'error'); }
}

async function deleteGhEditedFile() {
  if (!_ghEdit || !_ghEdit.sha) { toast('ℹ️ Archivo aún sin guardar: usa Cancelar'); return; }
  if (!confirm('¿Eliminar ' + _ghEdit.path + ' y commitear la eliminación?')) return;
  try {
    await ghApi('/api/admin/github/contents', {
      method: 'DELETE',
      body: JSON.stringify({ path: _ghEdit.path, message: 'Eliminado desde admin-hub', branch: _ghBranch }),
    });
    toast('🗑️ Archivo eliminado');
    loadGhFilesBack();
  } catch (e) { toast('❌ ' + e.message, 'error'); }
}

async function createGhNewFile() {
  const path = (document.getElementById('gh-new-path')?.value || '').trim();
  const ta = document.getElementById('gh-file-text');
  const msg = document.getElementById('gh-file-msg');
  if (!ta || !msg) return;
  const message = (msg.value || '').trim();
  if (!path || !message) { toast('⚠️ Ruta y mensaje de commit son obligatorios'); return; }
  try {
    await ghApi('/api/admin/github/contents', { method: 'PUT', body: JSON.stringify({ path, content: ta.value, message, branch: _ghBranch }) });
    toast('✅ Archivo creado en ' + _ghBranch);
    loadGhFiles('');
  } catch (e) { toast('❌ ' + e.message, 'error'); }
}

function loadGhFilesBack() {
  const up = _ghPath.split('/').slice(0, -1).join('/');
  _ghEdit = null;
  loadGhFiles(up);
}

// ── Pull Requests ────────────────────────────────────────────
async function loadGhPulls() {
  const el = document.getElementById('gh-panel-prs');
  if (!el) return;
  el.innerHTML = `
    <div class="gh-head">
      ${['open', 'closed', 'all'].map(s => `<button class="gh-btn ${_ghPRState === s ? 'gh-btn-ok' : ''}" onclick="_ghPRState='${s}';loadGhPulls()">${s}</button>`).join('')}
      <button class="gh-btn" style="margin-left:auto" onclick="ghPRForm()"><i class="fas fa-plus"></i> Nuevo PR</button>
    </div>
    <div id="gh-pr-create"></div>
    <div id="gh-pr-list" style="margin-top:.5rem"><div class="gh-empty">Cargando…</div></div>`;
  try {
    const { pulls } = await ghApi('/api/admin/github/pulls?state=' + _ghPRState);
    const list = document.getElementById('gh-pr-list');
    list.innerHTML = pulls.map(p => `
      <div class="gh-row">
        <div style="flex:1;min-width:0">
          <div style="font-weight:600;font-size:.76rem">#${p.number} ${escapeHtml(p.title)}</div>
          <div class="gh-mono">${escapeHtml(p.base)} ⇐ ${escapeHtml(p.head)} · ${escapeHtml(p.login || '')} · ${fmtDate(p.created_at)}</div>
        </div>
        <span style="display:flex;gap:.4rem;flex-wrap:wrap">
          ${p.state === 'open'
            ? `<button class="gh-btn gh-btn-ok" onclick="ghMergePR(${p.number})"><i class="fas fa-code-merge"></i> Merge</button>
               <button class="gh-btn gh-btn-danger" onclick="ghPRState(${p.number},'close')"><i class="fas fa-xmark"></i></button>`
            : `<button class="gh-btn" onclick="ghPRState(${p.number},'reopen')"><i class="fas fa-rotate-left"></i> Reabrir</button>`}
        </span>
      </div>`).join('') || '<div class="gh-empty">Sin PRs ' + _ghPRState + '</div>';
  } catch (e) {
    const list = document.getElementById('gh-pr-list');
    if (list) list.innerHTML = `<div class="gh-empty"><span class="gh-state-bad">❌</span> ${escapeHtml(e.message)}</div>`;
  }
}

function ghPRForm() {
  const el = document.getElementById('gh-pr-create');
  if (!el) return;
  el.innerHTML = `
    <div style="border:1px solid var(--border);border-radius:9px;padding:.7rem;margin-bottom:.7rem">
      <input id="gh-pr-title" class="gh-input" style="width:100%;margin-bottom:.4rem" placeholder="Título del PR">
      <input id="gh-pr-head" class="gh-input" style="width:100%;margin-bottom:.4rem" placeholder="head (rama origen) — obligatorio">
      <input id="gh-pr-base" class="gh-input" style="width:100%;margin-bottom:.4rem" placeholder="base (rama destino)" value="main">
      <textarea id="gh-pr-body" class="gh-input" style="width:100%;min-height:70px" placeholder="Descripción"></textarea>
      <div class="gh-file-actions">
        <button class="gh-btn gh-btn-ok" onclick="createGhPR()"><i class="fas fa-code-branch"></i> Crear PR</button>
        <button class="gh-btn" onclick="document.getElementById('gh-pr-create').innerHTML=''"><i class="fas fa-xmark"></i></button>
      </div>
    </div>`;
}

async function createGhPR() {
  const title = document.getElementById('gh-pr-title').value.trim();
  const head = document.getElementById('gh-pr-head').value.trim();
  const base = document.getElementById('gh-pr-base').value.trim() || 'main';
  const body = document.getElementById('gh-pr-body').value.trim();
  if (!title || !head) { toast('⚠️ Título y head son obligatorios'); return; }
  try {
    const r = await ghApi('/api/admin/github/pulls', { method: 'POST', body: JSON.stringify({ title, body, head, base }) });
    toast(`🔀 PR #${r.number} creado`);
    document.getElementById('gh-pr-create').innerHTML = '';
    loadGhPulls();
  } catch (e) { toast('❌ ' + e.message, 'error'); }
}

async function ghMergePR(num) {
  if (!confirm(`¿Mergear el PR #${num} (squash)?`)) return;
  try {
    await ghApi('/api/admin/github/pulls/' + num, { method: 'PATCH', body: JSON.stringify({ action: 'merge' }) });
    toast(`✅ PR #${num} mergeado`);
    loadGhPulls();
  } catch (e) { toast('❌ ' + e.message, 'error'); }
}

async function ghPRState(num, action) {
  try {
    await ghApi('/api/admin/github/pulls/' + num, { method: 'PATCH', body: JSON.stringify({ action }) });
    toast(`PR #${num} ${action === 'close' ? 'cerrado' : 'reabierto'}`);
    loadGhPulls();
  } catch (e) { toast('❌ ' + e.message, 'error'); }
}

// ── Releases ─────────────────────────────────────────────────
async function loadGhReleases() {
  const el = document.getElementById('gh-panel-releases');
  if (!el) return;
  el.innerHTML = '<div class="gh-empty">Cargando…</div>';
  try {
    const { releases } = await ghApi('/api/admin/github/releases');
    el.innerHTML = (releases || []).map(r => `
      <div class="gh-row">
        <div style="flex:1;min-width:0">
          <div style="font-weight:600;font-size:.76rem">${escapeHtml(r.name || r.tag_name)} ${r.prerelease ? '<span class="gh-state-bad">pre</span>' : ''}${r.draft ? '<span class="gh-state-bad">draft</span>' : ''}</div>
          <div class="gh-mono">${escapeHtml(r.tag_name)} · ${fmtDate(r.published_at)}</div>
        </div>
        <a class="gh-btn" href="${r.html_url}" target="_blank" rel="noopener">ver ↗</a>
      </div>`).join('') || '<div class="gh-empty">Sin releases</div>';
  } catch (e) {
    el.innerHTML = `<div class="gh-empty"><span class="gh-state-bad">❌</span> ${escapeHtml(e.message)}</div>`;
  }
}

// ── Issues ───────────────────────────────────────────────────
async function loadGhIssues() {
  const el = document.getElementById('gh-panel-issues');
  if (!el) return;
  el.innerHTML = `
    <div class="gh-head">
      ${['open', 'closed', 'all'].map(s => `<button class="gh-btn ${_ghIssState === s ? 'gh-btn-ok' : ''}" onclick="_ghIssState='${s}';loadGhIssues()">${s}</button>`).join('')}
      <button class="gh-btn" style="margin-left:auto" onclick="ghIssueForm()"><i class="fas fa-plus"></i> Nuevo issue</button>
    </div>
    <div id="gh-issue-create"></div>
    <div id="gh-issue-list" style="margin-top:.5rem"><div class="gh-empty">Cargando…</div></div>`;
  try {
    const { issues } = await ghApi('/api/admin/github/issues?state=' + _ghIssState);
    const list = document.getElementById('gh-issue-list');
    list.innerHTML = (issues || []).map(i => `
      <div class="gh-row">
        <div style="flex:1;min-width:0">
          <div style="font-weight:600;font-size:.76rem">${i.pull_request ? '<i class="fas fa-code-branch"></i>' : '<i class="fas fa-exclamation-circle"></i>'} #${i.number} ${escapeHtml(i.title)}</div>
          <div class="gh-mono">${(i.labels || []).map(escapeHtml).join(' · ')}${i.login ? ' · ' + escapeHtml(i.login) : ''} · ${fmtDate(i.created_at)}</div>
        </div>
        <button class="gh-btn ${i.state === 'open' ? 'gh-btn-danger' : ''}" onclick="ghIssueState(${i.number},'${i.state === 'open' ? 'close' : 'reopen'}')">
          <i class="fas fa-${i.state === 'open' ? 'xmark' : 'rotate-left'}"></i> ${i.state === 'open' ? 'Cerrar' : 'Reabrir'}
        </button>
      </div>`).join('') || '<div class="gh-empty">Sin issues ' + _ghIssState + '</div>';
  } catch (e) {
    const list = document.getElementById('gh-issue-list');
    if (list) list.innerHTML = `<div class="gh-empty"><span class="gh-state-bad">❌</span> ${escapeHtml(e.message)}</div>`;
  }
}

function ghIssueForm() {
  const el = document.getElementById('gh-issue-create');
  if (!el) return;
  el.innerHTML = `
    <div style="border:1px solid var(--border);border-radius:9px;padding:.7rem;margin-bottom:.7rem">
      <input id="gh-iss-title" class="gh-input" style="width:100%;margin-bottom:.4rem" placeholder="Título del issue">
      <textarea id="gh-iss-body" class="gh-input" style="width:100%;min-height:70px" placeholder="Descripción"></textarea>
      <div class="gh-file-actions">
        <button class="gh-btn gh-btn-ok" onclick="createGhIssue()"><i class="fas fa-exclamation-circle"></i> Crear issue</button>
        <button class="gh-btn" onclick="document.getElementById('gh-issue-create').innerHTML=''"><i class="fas fa-xmark"></i></button>
      </div>
    </div>`;
}

async function createGhIssue() {
  const title = document.getElementById('gh-iss-title').value.trim();
  const body = document.getElementById('gh-iss-body').value.trim();
  if (!title) { toast('⚠️ Título obligatorio'); return; }
  try {
    const r = await ghApi('/api/admin/github/issues', { method: 'POST', body: JSON.stringify({ title, body }) });
    toast(`🐞 Issue #${r.number} creado`);
    document.getElementById('gh-issue-create').innerHTML = '';
    loadGhIssues();
  } catch (e) { toast('❌ ' + e.message, 'error'); }
}

async function ghIssueState(num, action) {
  try {
    await ghApi('/api/admin/github/issues/' + num, { method: 'PATCH', body: JSON.stringify({ action }) });
    loadGhIssues();
  } catch (e) { toast('❌ ' + e.message, 'error'); }
}

// ── Workflows (todos) ────────────────────────────────────────
async function loadGhWorkflows() {
  const el = document.getElementById('gh-panel-workflows');
  if (!el) return;
  el.innerHTML = '<div class="gh-empty">Cargando workflows…</div>';
  try {
    const { workflows } = await ghApi('/api/admin/github/workflows');
    if (!workflows.length) { el.innerHTML = '<div class="gh-empty">No hay workflows en el repo</div>'; return; }
    el.innerHTML = workflows.map((w, i) => `
      <div class="gh-row">
        <div style="flex:1;min-width:0">
          <div style="font-weight:600;font-size:.76rem"><i class="fas fa-gear"></i> ${escapeHtml(w.name)}</div>
          <div class="gh-mono">${escapeHtml(w.path)}</div>
        </div>
        <span style="display:flex;gap:.4rem;flex-wrap:wrap">
          <button class="gh-btn" onclick="loadGhWorkflowRuns('${w.path}',${i})"><i class="fas fa-clock-rotate-left"></i> Runs</button>
          <button class="gh-btn" onclick="editGhWorkflow('${w.path}')"><i class="fas fa-pen-to-square"></i> Editar YAML</button>
          <button class="gh-btn gh-btn-ok" onclick="dispatchGhWorkflow('${w.path}')"><i class="fas fa-play"></i> Run</button>
        </span>
      </div>
      <div id="gh-wf-runs-${i}" style="margin:0 0 .9rem 1rem"></div>`).join('');
  } catch (e) {
    el.innerHTML = `<div class="gh-empty"><span class="gh-state-bad">❌</span> ${escapeHtml(e.message)}</div>`;
  }
}

async function dispatchGhWorkflow(file) {
  if (!confirm(`¿Disparar ${file} en la rama ${_ghBranch}?`)) return;
  try {
    await ghApi('/api/admin/github/dispatch', { method: 'POST', body: JSON.stringify({ workflow: file }) });
    toast('🚀 Workflow disparado en ' + _ghBranch);
  } catch (e) { toast('❌ ' + e.message, 'error'); }
}

function editGhWorkflow(file) {
  _ghPath = '.github/workflows/' + file;
  _ghEdit = null;
  ghSub('files');
  toast('✏️ Editando disparo ' + file + ' — usa "Guardar y commitear"');
}

async function loadGhWorkflowRuns(file, i) {
  const box = document.getElementById('gh-wf-runs-' + i);
  if (!box) return;
  box.innerHTML = '<div class="gh-empty">Cargando runs…</div>';
  try {
    const { runs } = await ghApi('/api/admin/github/workflows/' + encodeURIComponent(file) + '/runs?per_page=8');
    box.innerHTML = (runs || []).map(r => `
      <div class="gh-row" style="margin-bottom:.3rem">
        <span style="font-size:.72rem;flex:1;min-width:0">${r.conclusion === 'success' ? '✅' : (r.conclusion ? '❌' : '⏳')} ${escapeHtml(r.display_title || file)} <span class="gh-mono">#${r.id}</span></span>
        <span class="gh-mono">${r.status} · ${fmtDate(r.created_at)}</span>
        <button class="gh-btn" onclick="loadGhRunLogs(${r.id})"><i class="fas fa-terminal"></i> Logs</button>
      </div>
      <div id="gh-run-log-${r.id}" style="margin:0 0 .4rem 1rem"></div>`).join('') || '<div class="gh-empty">Sin runs</div>';
  } catch (e) { box.innerHTML = `<div class="gh-empty"><span class="gh-state-bad">❌</span> ${escapeHtml(e.message)}</div>`; }
}

async function loadGhRunLogs(runId) {
  const box = document.getElementById('gh-run-log-' + runId);
  if (!box) return;
  box.innerHTML = '<div class="gh-empty">Descargando logs…</div>';
  try {
    const d = await ghApi('/api/admin/github/actions/runs/' + runId + '/logs');
    box.innerHTML = `<pre class="gh-code">${escapeHtml(d.text)}</pre>`;
  } catch (e) { box.innerHTML = `<div class="gh-empty"><span class="gh-state-bad">❌</span> ${escapeHtml(e.message)}</div>`; }
}

// ── Webhooks + Colaboradores ─────────────────────────────────
async function loadGhExtra() {
  const el = document.getElementById('gh-panel-extra');
  if (!el) return;
  el.innerHTML = '<div class="gh-empty">Cargando…</div>';
  try {
    const [wh, col] = await Promise.all([
      ghApi('/api/admin/github/webhooks').catch(() => ({ webhooks: [] })),
      ghApi('/api/admin/github/collaborators').catch(() => ({ collaborators: [] })),
    ]);
    el.innerHTML = `
      <div class="section-title"><i class="fas fa-plug"></i> Webhooks del repositorio</div>
      <div style="margin-bottom:1rem">
        ${(wh.webhooks || []).map(w => `
          <div class="gh-row">
            <span class="gh-mono" style="flex:1;min-width:0">${escapeHtml(w.url || '')}</span>
            <span style="font-size:.68rem;color:var(--muted)">${escapeHtml((w.events || []).join(', ') || 'push')}</span>
            <span class="${w.active ? 'gh-state-ok' : 'gh-state-bad'}">${w.active ? 'activo' : 'inactivo'}</span>
          </div>`).join('') || '<div class="gh-empty">Sin webhooks configurados</div>'}
      </div>
      <div class="section-title"><i class="fas fa-users"></i> Colaboradores</div>
      ${(col.collaborators || []).map(c => `
        <div class="gh-row">
          <span style="font-size:.76rem"><b style="color:var(--text)">${escapeHtml(c.login)}</b> <span class="gh-mono">${escapeHtml(c.permission || c.role_name || '')}</span></span>
          <a class="gh-btn" href="${c.html_url}" target="_blank" rel="noopener">↗</a>
        </div>`).join('') || '<div class="gh-empty">Sin colaboradores</div>'}`;
  } catch (e) {
    el.innerHTML = `<div class="gh-empty"><span class="gh-state-bad">❌</span> ${escapeHtml(e.message)}</div>`;
  }
}
// Se ejecuta en el cliente sobre `appsData` (ya cargado), así que
// no depende de un match exacto en MongoDB — normaliza (trim,
// minúsculas, sin ".git" ni "/" final) antes de comparar, por eso
// detecta pares que el dedupe-script por igualdad exacta se salta
// (ej. "TeamNewPipe/NewPipe" vs "teamnewpipe/newpipe ").
// Agrupa por:
//   1) source_repo normalizado (si la app lo tiene) — más confiable,
//      dos apps nunca deberían compartir el mismo repo de GitHub.
//   2) nombre normalizado — respaldo para apps sin source_repo o con
//      source_repo distinto por error.
let showOnlyDuplicates = false;

function normRepo(s)   { return (s || '').trim().toLowerCase().replace(/\.git$/, '').replace(/\/+$/, ''); }
function normNombre(s) { return (s || '').trim().toLowerCase(); }

function computeDuplicateGroups() {
  const byRepo = {}, byNombre = {};
  appsData.forEach(a => {
    const r = normRepo(a.source_repo);
    if (r) (byRepo[r] = byRepo[r] || []).push(a);
    const n = normNombre(a.nombre);
    if (n) (byNombre[n] = byNombre[n] || []).push(a);
  });

  // appId -> { group: [apps...], keepAppId, reason }
  const dupInfo = {};
  const groups = [...Object.values(byRepo), ...Object.values(byNombre)]
    .filter(g => g.length > 1);

  groups.forEach(group => {
    // Deduplicar por si el mismo grupo ya se armó por las dos vías.
    const uniq = [...new Map(group.map(a => [a.appId, a])).values()];
    if (uniq.length < 2) return;
    // Sugerencia de cuál conservar: el que tenga enlace real, y entre
    // esos el más reciente por updatedAt.
    const conEnlace = uniq.filter(a => a.enlace && a.enlace !== '#');
    const pool = conEnlace.length ? conEnlace : uniq;
    const keep = pool.slice().sort((a, b) => new Date(b.updatedAt || 0) - new Date(a.updatedAt || 0))[0];
    uniq.forEach(a => {
      dupInfo[a.appId] = { group: uniq, keepAppId: keep.appId };
    });
  });

  return dupInfo;
}

function toggleDuplicateFilter() {
  showOnlyDuplicates = !showOnlyDuplicates;
  renderApps();
}

async function deleteAppSilent(appId) {
  const res = await fetch(`${BACKEND}/api/admin/apps/${appId}`, {
    method: 'DELETE', headers: { 'x-admin-session': ADMIN_SESSION || ADMIN_KEY }
  });
  if (!res.ok) throw new Error((await res.json()).error || `HTTP ${res.status}`);
}

async function deleteDuplicateGroup(appIds, keepAppId) {
  const losers = appIds.filter(id => id !== keepAppId);
  const names = losers.map(id => (appsData.find(a => a.appId === id) || {}).nombre || id).join(', ');
  if (!confirm(`Se conservará "${keepAppId}" y se eliminará: ${names}\n\n¿Continuar? No se puede deshacer.`)) return;
  let ok = 0, fail = 0;
  for (const id of losers) {
    try { await deleteAppSilent(id); ok++; }
    catch (e) { fail++; console.error('Error borrando', id, e); }
  }
  appsData = appsData.filter(a => !losers.includes(a.appId));
  renderApps();
  toast(fail ? `⚠️ ${ok} eliminada(s), ${fail} con error` : `🗑️ ${ok} duplicado(s) eliminado(s)`);
}

// ── RENDER APPS ───────────────────────────────────────────────
function renderApps() {
  const list = document.getElementById('apps-list');
  const verified = appsData.filter(a => a.verified).length;
  const set = (id, v) => { const el = document.getElementById(id); if (el) el.textContent = v; };
  set('st-apps', appsData.length);
  set('st-verified', verified);

  const dupInfo = computeDuplicateGroups();
  const dupAppIds = Object.keys(dupInfo);
  const dupGroupCount = new Set(dupAppIds.map(id => dupInfo[id].group.map(a => a.appId).sort().join('|'))).size;

  const banner = document.getElementById('dup-banner');
  if (banner) {
    banner.style.display = dupGroupCount ? 'flex' : 'none';
    banner.innerHTML = dupGroupCount ? `
      <span><i class="fas fa-triangle-exclamation"></i> ${dupGroupCount} grupo(s) de apps duplicadas detectadas (${dupAppIds.length} filas) — resaltadas en rojo abajo.</span>
      <button onclick="toggleDuplicateFilter()" style="padding:.3rem .7rem;border-radius:8px;background:rgba(255,107,107,.12);border:1px solid rgba(255,107,107,.3);color:#ff6b6b;font-family:var(--mono);font-size:.62rem;cursor:pointer;white-space:nowrap">
        ${showOnlyDuplicates ? '<i class="fas fa-list"></i> Ver todas' : '<i class="fas fa-filter"></i> Ver solo duplicadas'}
      </button>` : '';
  }

  const rows = showOnlyDuplicates ? appsData.filter(a => dupInfo[a.appId]) : appsData;

  if (!rows.length) {
    list.innerHTML = `<div style="padding:2rem;text-align:center;font-family:var(--mono);font-size:.76rem;color:var(--muted)">${showOnlyDuplicates ? 'No hay duplicados 🎉' : 'No hay apps. Usa "Seed desde JSON" o agrega una manualmente.'}</div>`;
    return;
  }

  list.innerHTML = rows.map(app => {
    const enlace    = app.enlace || '#';
    const pluginEnl = app.plugin_enlace || '';
    // Detectar qué storage tiene el APK principal
    const storageBadge = (() => {
      const url = enlace;
      if (!url || url === '#') return '';
      if (url.includes('archive.org'))    return '<small style="color:#428bca">🏛️ Archive.org</small>';
      if (url.includes('api.telegram'))   return '<small style="color:#229ed9">📨 Telegram</small>';
      if (url.includes('supabase'))       return '<small style="color:var(--g)">☁️ Supabase</small>';
      if (url.includes('drive.google'))   return '<small style="color:#4285f4">🔵 Drive</small>';
      if (url.includes('dropbox'))        return '<small style="color:#0061ff">📦 Dropbox</small>';
      return '';
    })();
    return `
    <div class="app-row" id="row-${escapeHtml(app.appId)}" style="${dupInfo[app.appId] ? 'outline:2px solid rgba(255,107,107,.55);outline-offset:-1px;background:rgba(255,107,107,.05)' : ''}">
      <div class="app-name-cell">
        <div style="display:flex;align-items:center;gap:.5rem;margin-bottom:.3rem">
          <img id="img-prev-${escapeHtml(app.appId)}" src="${escapeHtml(app.imagen || '')}" alt="" style="width:36px;height:36px;border-radius:10px;object-fit:cover;background:var(--card2);flex-shrink:0;${app.imagen ? '' : 'display:none'}" onerror="this.style.display='none'">
          <div>
            ${escapeHtml(app.nombre)}
            <small>${escapeHtml(app.categoria || '')} · ${escapeHtml(app.appId)}</small>
          </div>
        </div>
        ${dupInfo[app.appId] ? `
        <div style="margin-top:.35rem;padding:.4rem .5rem;border-radius:8px;background:rgba(255,107,107,.1);border:1px solid rgba(255,107,107,.25)">
          <div style="font-family:var(--mono);font-size:.56rem;color:#ff6b6b;font-weight:700;margin-bottom:.25rem">
            <i class="fas fa-clone"></i> Duplicado con: ${dupInfo[app.appId].group.filter(g => g.appId !== app.appId).map(g => escapeHtml(g.appId)).join(', ')}
          </div>
          ${app.appId === dupInfo[app.appId].keepAppId
            ? `<span style="font-family:var(--mono);font-size:.55rem;color:var(--g)"><i class="fas fa-check"></i> Sugerido: conservar esta</span>`
            : `<span style="font-family:var(--mono);font-size:.55rem;color:var(--muted)">Sugerido: conservar "${escapeHtml(dupInfo[app.appId].keepAppId)}"</span>`}
          <button onclick='deleteDuplicateGroup(${JSON.stringify(dupInfo[app.appId].group.map(g => g.appId))}, "${dupInfo[app.appId].keepAppId}")' style="display:block;margin-top:.3rem;width:100%;padding:.28rem .4rem;border-radius:7px;background:rgba(255,107,107,.15);border:1px solid rgba(255,107,107,.35);color:#ff6b6b;font-family:var(--mono);font-size:.58rem;cursor:pointer;font-weight:700">
            <i class="fas fa-broom"></i> Resolver duplicado (conservar ${dupInfo[app.appId].keepAppId})
          </button>
        </div>` : ''}
        ${storageBadge}
        <input class="ver-input" type="text" id="img-${app.appId}" value="${(app.imagen || '').replace(/"/g,'&quot;')}" placeholder="/img/NombreApp.png o URL" style="width:100%;margin-top:.35rem;font-size:.56rem" oninput="previewRowImagen('${app.appId}')">
        <div id="img-hint-${app.appId}" style="font-size:.55rem;color:var(--muted);margin-top:.2rem;word-break:break-all"></div>
        <div style="display:flex;gap:.3rem;margin-top:.35rem">
          <input class="ver-input" type="text" id="srcurl-${app.appId}" placeholder="🔗 Repo GitHub / F-Droid / Play Store / imagen" style="flex:1;font-size:.55rem">
          <button onclick="extractIcon('${app.appId}')" id="extract-btn-${app.appId}" title="Extraer el ícono real y subirlo a img/ en tu repo" style="padding:.28rem .5rem;border-radius:8px;background:rgba(247,208,138,.08);border:1px solid rgba(247,208,138,.2);color:var(--c);font-family:var(--mono);font-size:.55rem;cursor:pointer;white-space:nowrap;flex-shrink:0">
            <i class="fas fa-download"></i> Extraer
          </button>
        </div>
      </div>
      <div>
        <input class="ver-input" type="text" value="${app.version || ''}" id="ver-${app.appId}" placeholder="1.0.0">
      </div>
      <div>
        <span class="badge-verified ${app.verified ? 'yes' : 'no'}" id="vbadge-${app.appId}" onclick="toggleVerified('${app.appId}')">
          ${app.verified ? '✅ Sí' : '○ No'}
        </span>
      </div>
      <div>
        <select style="background:rgba(255,255,255,.05);border:1px solid var(--border);border-radius:7px;padding:.28rem .4rem;color:var(--text);font-family:var(--mono);font-size:.63rem;outline:none;width:100%" id="badge-${app.appId}">
          <option value="🆕" ${app.tag==='🆕'||app.tag==='🆕 Nuevo'?'selected':''}>🆕 Nuevo</option>
          <option value="🔄 Actualizada" ${app.tag==='🔄 Actualizada'?'selected':''}>🔄 Actualizada</option>
          <option value="🔥 Popular" ${app.tag==='🔥 Popular'?'selected':''}>🔥 Popular</option>
          <option value="⚡ Beta" ${app.tag==='⚡ Beta'?'selected':''}>⚡ Beta</option>
          <option value="⭐" ${app.tag==='⭐'?'selected':''}>⭐ Destacada</option>
        </select>
      </div>
      <div style="display:flex;flex-direction:column;gap:.38rem">
        <textarea class="changelog-input" rows="2" id="cl-${app.appId}">${app.changelog || ''}</textarea>
        <div style="display:flex;align-items:center;gap:.4rem">
          <label style="font-family:var(--mono);font-size:.56rem;color:var(--muted);white-space:nowrap">📅 Actualizado:</label>
          <input class="ver-input" type="date" id="upd-${app.appId}" value="${app.updatedAt ? app.updatedAt.substring(0,10) : new Date().toISOString().substring(0,10)}" style="flex:1;font-size:.58rem">
        </div>
        <input class="ver-input" type="url" value="${enlace === '#' ? '' : enlace}" id="link-${app.appId}" placeholder="https://... (o sube APK)" oninput="previewLink(this,'lp-${app.appId}')">
        <span id="lp-${app.appId}" style="font-family:var(--mono);font-size:.55rem;color:var(--muted);word-break:break-all;min-height:.8rem;display:block"></span>
        <input class="ver-input" type="url" value="${pluginEnl}" id="plugin-${app.appId}" placeholder="🧩 Plugin URL (opcional)" oninput="previewLink(this,'pp-${app.appId}')">
        <span id="pp-${app.appId}" style="font-family:var(--mono);font-size:.55rem;color:var(--muted);word-break:break-all;min-height:.8rem;display:block"></span>
        <input class="ver-input" type="url" value="${app.tutorial_url||''}" id="tutorial-${app.appId}" placeholder="🎬 Tutorial YouTube (opcional)" style="border-color:rgba(255,0,80,.18)">
      </div>
      <div style="display:flex;flex-direction:column;gap:.38rem">
        <button class="save-row-btn" id="sbtn-${app.appId}" onclick="saveRow('${app.appId}')">
          <i class="fas fa-save"></i> Guardar
        </button>
        <label style="cursor:pointer;display:block">
          <span style="display:flex;align-items:center;justify-content:center;gap:.35rem;padding:.3rem .5rem;border-radius:8px;background:rgba(247,208,138,.08);border:1px solid rgba(247,208,138,.2);color:var(--c);font-family:var(--mono);font-size:.6rem;font-weight:700">
            <i class="fas fa-cloud-arrow-up"></i> APK → Storage
          </span>
          <input type="file" accept=".apk" style="display:none" onchange="uploadAPK('${app.appId}','main',this)">
        </label>
        <button onclick="openPreview('${app.appId}')" style="padding:.28rem .5rem;border-radius:8px;background:rgba(255,189,69,.08);border:1px solid rgba(255,189,69,.2);color:var(--a);font-family:var(--mono);font-size:.6rem;cursor:pointer">
          <i class="fas fa-eye"></i> Preview
        </button>
        <button onclick="deleteAPKFile('${app.appId}','main','${app.nombre.replace(/'/g,'&#39;')}')" style="padding:.28rem .5rem;border-radius:8px;background:rgba(255,140,0,.08);border:1px solid rgba(255,140,0,.25);color:#ffb347;font-family:var(--mono);font-size:.6rem;cursor:pointer">
          <i class="fas fa-file-circle-xmark"></i> Limpiar APK
        </button>
        <button onclick="deleteApp('${app.appId}','${app.nombre.replace(/'/g,'&#39;')}')" style="padding:.28rem .5rem;border-radius:8px;background:rgba(255,107,107,.08);border:1px solid rgba(255,107,107,.2);color:#ff6b6b;font-family:var(--mono);font-size:.6rem;cursor:pointer">
          <i class="fas fa-trash"></i> Eliminar
        </button>
      </div>
    </div>`;
  }).join('');

  // ── Auto-iniciar preview para inputs ya cargados con links que serán convertidos
  appsData.forEach(app => {
    const enlace    = app.enlace || '#';
    const plugin    = app.plugin_enlace || '';
    const linkInput   = document.getElementById('link-'   + app.appId);
    const pluginInput = document.getElementById('plugin-' + app.appId);
    if (linkInput)   previewLink(linkInput,   'lp-' + app.appId);
    if (pluginInput && plugin) previewLink(pluginInput, 'pp-' + app.appId);
    // Muestra de una el aviso si la imagen guardada es un banner de repo
    // u otro link no reconocido, sin que el admin tenga que tocar el campo.
    if (app.imagen) previewRowImagen(app.appId);
  });
}

// ── TOGGLE VERIFIED ───────────────────────────────────────────
function toggleVerified(appId) {
  const app = appsData.find(a => a.appId === appId);
  if (!app) return;
  app.verified = !app.verified;
  const badge = document.getElementById('vbadge-' + appId);
  badge.className = 'badge-verified ' + (app.verified ? 'yes' : 'no');
  badge.textContent = app.verified ? '✅ Sí' : '○ No';
}

// ── NORMALIZADOR DE RUTAS LOCALES DE IMAGEN ─────────────────────
// getOptimizedImageUrl() (opensource.js) solo trata como ruta local
// los valores que empiezan con "/" — cualquier otra cosa la manda
// al proxy wsrv.nl como si fuera una URL externa, y una ruta local
// sin "/" inicial para evitar rutas rotas en el sitio.
// Esta función corrige eso automáticamente: si es local y no trae
// "/" inicial, se la agrega. URLs http(s), data: y blob: no se tocan.
function normalizeImagePath(val) {
  if (!val) return val;
  if (/^https?:\/\//i.test(val) || val.startsWith('data:') || val.startsWith('blob:') || val.startsWith('/')) return val;
  return '/' + val.replace(/^\.?\/+/, '');
}

// ── PREVIEW EN VIVO DEL ÍCONO AL EDITAR UNA FILA ────────────────
// Mismo criterio que previewNewImagen(), pero por appId, para poder
// cambiar la miniatura de las apps ya publicadas desde el panel.
let _rowImgDebounce = {};
function previewRowImagen(appId) {
  clearTimeout(_rowImgDebounce[appId]);
  _rowImgDebounce[appId] = setTimeout(() => {
    const input = document.getElementById('img-' + appId);
    const img   = document.getElementById('img-prev-' + appId);
    const hint  = document.getElementById('img-hint-' + appId);
    if (!input || !img || !hint) return;
    const val = normalizeImagePath(input.value.trim());

    if (!val) { img.style.display = 'none'; hint.textContent = ''; return; }

    if (val.includes('opengraph.githubassets.com')) {
      img.style.display = 'none';
      hint.textContent = '⚠️ Ese es el banner/portada social del repo, no el ícono. Usa el ícono real (assets/, mipmap-xxxhdpi/, etc.)';
      hint.style.color = 'var(--danger, #f66)';
      return;
    }

    if (!isAcceptedImageLink(val)) {
      img.style.display = 'none';
      hint.textContent = '⚠️ Link no reconocido — usa jpg/png/webp, captura de Play Store o raw de GitHub/GitLab/Codeberg';
      hint.style.color = 'var(--danger, #f66)';
      return;
    }

    const optimized = (typeof getOptimizedImageUrl === 'function' && !val.startsWith('/'))
      ? getOptimizedImageUrl(val, 72, 72)
      : val;
    img.src = optimized;
    img.style.display = 'block';
    img.onerror = () => { hint.textContent = '⚠️ El link parece válido pero la imagen no cargó — verifícalo'; hint.style.color = 'var(--danger, #f66)'; };
    img.onload  = () => { hint.textContent = '✅ Imagen cargada correctamente'; hint.style.color = 'var(--ok, #6f6)'; };
  }, 300);
}

// ── EXTRAER ÍCONO DESDE URL UNIVERSAL (repo/F-Droid/Play Store) ─
// Le pega al backend con el link que el admin ya tiene a mano; el
// backend baja el ícono real (no el banner del repo) y lo sube a
// img/ en GitHub. Al terminar, completa el campo imagen y guarda
// la fila automáticamente para que quede en un solo paso.
async function extractIcon(appId) {
  const app = appsData.find(a => a.appId === appId);
  if (!app) return;
  const urlInput = document.getElementById('srcurl-' + appId);
  const sourceUrl = urlInput?.value.trim();
  if (!sourceUrl) return toast('⚠️ Pegá primero el link del repo, F-Droid, Play Store o la imagen');

  const btn = document.getElementById('extract-btn-' + appId);
  const originalHtml = btn.innerHTML;
  btn.disabled = true; btn.innerHTML = '<i class="fas fa-spinner fa-spin"></i>';
  try {
    const res = await fetch(`${BACKEND}/api/admin/extract-icon`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...adminHeaders() },
      body: JSON.stringify({ sourceUrl, filename: appId }),
    });
    const d = await res.json();
    if (!res.ok) throw new Error(d.error || 'No se pudo extraer el ícono');

    const imgInput = document.getElementById('img-' + appId);
    if (imgInput) imgInput.value = d.imagen;
    await previewRowImagen(appId);
    toast('✅ Ícono subido a tu repo (' + d.imagen + ') — guardando...');
    await saveRow(appId);
    logAdminActivity('🖼️ Ícono de ' + app.nombre + ' extraído y subido a ' + d.imagen);
  } catch (e) {
    toast('❌ ' + e.message);
  } finally {
    btn.disabled = false; btn.innerHTML = originalHtml;
  }
}

// ── SAVE ROW ──────────────────────────────────────────────────
async function saveRow(appId) {
  const app = appsData.find(a => a.appId === appId);
  if (!app) return;
  const btn = document.getElementById('sbtn-' + appId);
  btn.disabled = true; btn.innerHTML = '<i class="fas fa-spinner fa-spin"></i>';
  const rawEnlace       = document.getElementById('link-' + appId)?.value.trim() || app.enlace;
  const rawPlugin       = document.getElementById('plugin-' + appId)?.value.trim() || null;
  const convertedEnlace = convertToDirectLink(rawEnlace);
  const convertedPlugin = convertToDirectLink(rawPlugin);

  // Reflejar en el input si el link fue transformado
  const linkInput   = document.getElementById('link-' + appId);
  const pluginInput = document.getElementById('plugin-' + appId);
  if (linkInput   && convertedEnlace !== rawEnlace)  linkInput.value   = convertedEnlace;
  if (pluginInput && convertedPlugin !== rawPlugin)   pluginInput.value = convertedPlugin || '';

  const rawImagen   = document.getElementById('img-' + appId)?.value.trim();
  const normImagen  = normalizeImagePath(rawImagen);
  const imgInput    = document.getElementById('img-' + appId);
  if (imgInput && normImagen !== rawImagen) imgInput.value = normImagen;

  const body = {
    version:       document.getElementById('ver-' + appId)?.value.trim(),
    changelog:     document.getElementById('cl-' + appId)?.value.trim(),
    tag:           document.getElementById('badge-' + appId)?.value,
    verified:      app.verified,
    enlace:        convertedEnlace,
    plugin_enlace: convertedPlugin,
    tutorial_url:  document.getElementById('tutorial-' + appId)?.value.trim() || null,
    imagen:        normImagen,
    updatedAt:     document.getElementById('upd-' + appId)?.value || new Date().toISOString().substring(0,10),
  };
  if (normImagen && !isAcceptedImageLink(normImagen)) {
    toast('⚠️ Ese link de imagen puede no cargar bien — usa jpg/png/webp, una captura de Play Store o un raw de GitHub/GitLab/Codeberg');
  }
  try {
    const res = await fetch(`${BACKEND}/api/admin/apps/${appId}`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json', ...adminHeaders() },
      body: JSON.stringify(body),
    });
    if (!res.ok) throw new Error((await res.json()).error);
    const d = await res.json();
    Object.assign(app, d.app);
    btn.classList.add('saved'); btn.innerHTML = '<i class="fas fa-check"></i> OK';
    toast('✅ ' + app.nombre + ' actualizada');

    // ── Registrar en log de actividades ───────────────────
    const verStr = body.version ? ' v' + body.version : '';
    const clShort = body.changelog ? ' · ' + body.changelog.split(' · ')[0].substring(0, 40) : '';
    logAdminActivity('🔄 ' + app.nombre + ' actualizada' + verStr + clShort);

    // ── Disparar push notification a todos los suscriptores ─
    if (body.tag && body.tag.includes('Actualiz')) {
      sendAppUpdatePush(app, body);
    }

  } catch (e) {
    toast('❌ Error: ' + e.message);
    btn.innerHTML = '<i class="fas fa-save"></i> Guardar';
  }
  setTimeout(() => {
    btn.disabled = false; btn.classList.remove('saved');
    btn.innerHTML = '<i class="fas fa-save"></i> Guardar';
  }, 2500);
}

// ── ENVIAR PUSH A SUSCRIPTORES ────────────────────────────────
async function sendAppUpdatePush(app, body) {
  try {
    const payload = {
      type:      'app_update',
      title:     app.nombre + ' se actualizó',
      body:      body.changelog
                   ? body.changelog.split(' · ')[0].substring(0, 80)
                   : 'Nueva versión' + (body.version ? ' ' + body.version : '') + ' disponible',
      appId:     app.appId,
      version:   body.version || '',
      changelog: body.changelog || '',
      icon:      '/splash/codehub.png',
      url:       '/opensource.html',
      updatedAt: new Date().toISOString(),
    };

    // Broadcast: envía a todos los dispositivos suscritos (el endpoint
    // /api/push/notify requiere un endpoint único y no sirve aquí).
    const res = await fetch(BACKEND + '/api/admin/push/broadcast', {
      method:  'POST',
      headers: { 'Content-Type': 'application/json', ...adminHeaders() },
      body:    JSON.stringify(payload),
    });

    if (res.ok) {
      const d = await res.json();
      toast('📲 Push enviado' + (d.sent ? ' · ' + d.sent + ' dispositivos' : ''));
    }
  } catch (e) {
    console.warn('Push dispatch error:', e);
  }
}

// ── LOG DE ACTIVIDADES ADMIN ──────────────────────────────────
function logAdminActivity(msg) {
  const KEY = 'ch_activity_log';
  try {
    const log = JSON.parse(localStorage.getItem(KEY) || '[]');
    log.unshift({ msg, ts: Date.now() });
    if (log.length > 80) log.length = 80;
    localStorage.setItem(KEY, JSON.stringify(log));
  } catch (e) {}
}

// ── UPLOAD APK ────────────────────────────────────────────────
// Usa XHR para obtener progreso real de subida (fetch no expone upload progress).
// Muestra barra de progreso inline junto al botón durante la subida.
function uploadAPK(appId, slot, input) {
  const file = input.files[0];
  if (!file) return;
  const sizeMB  = (file.size / 1024 / 1024).toFixed(1);
  const destino = file.size > 50 * 1024 * 1024 ? '🏛️ Archive.org' : '📨 Telegram';
  const label   = input.previousElementSibling;

  // Crear/reutilizar barra de progreso inline
  let progressWrap = input.parentElement.querySelector('.apk-progress-wrap');
  if (!progressWrap) {
    progressWrap = document.createElement('div');
    progressWrap.className = 'apk-progress-wrap';
    progressWrap.style.cssText = 'margin-top:.4rem;height:5px;background:rgba(255,255,255,.08);border-radius:999px;overflow:hidden;';
    const bar = document.createElement('div');
    bar.className = 'apk-progress-bar';
    bar.style.cssText = 'height:100%;width:0%;background:linear-gradient(90deg,var(--p),var(--p2));border-radius:999px;transition:width .2s;';
    progressWrap.appendChild(bar);
    input.parentElement.appendChild(progressWrap);
  }
  const progressBar = progressWrap.querySelector('.apk-progress-bar');
  progressBar.style.width = '0%';
  progressWrap.style.display = 'block';

  toast(`⬆️ ${file.name} (${sizeMB} MB) → ${destino}...`);
  label.innerHTML = `<i class="fas fa-spinner fa-spin"></i> 0% · ${sizeMB} MB → ${escapeHtml(destino)}`;
  label.style.color = 'var(--a)';

  const formData = new FormData();
  formData.append('apk', file);
  formData.append('slot', slot);

  const xhr = new XMLHttpRequest();
  xhr.open('POST', `${BACKEND}/api/admin/apps/${appId}/upload`);
  xhr.setRequestHeader(ADMIN_SESSION ? 'x-admin-session' : 'x-admin-key', ADMIN_SESSION || ADMIN_KEY);

  xhr.upload.addEventListener('progress', (e) => {
    if (!e.lengthComputable) return;
    const pct = Math.round((e.loaded / e.total) * 100);
    progressBar.style.width = pct + '%';
    label.innerHTML = `<i class="fas fa-spinner fa-spin"></i> ${pct}% · ${(e.loaded/1024/1024).toFixed(1)}/${sizeMB} MB → ${escapeHtml(destino)}`;
  });

  xhr.addEventListener('load', async () => {
    progressBar.style.width = '100%';
    try {
      const d = JSON.parse(xhr.responseText);
      if (xhr.status >= 400) throw new Error(d.error || 'Error del servidor');
      const storageLabel = { telegram: '📨 Telegram', supabase: '☁️ Supabase', archive: '🏛️ Archive.org' }[d.storage] || d.storage;
      toast(`✅ APK subido · ${d.sizeMB} MB · ${storageLabel}`);
      const linkInput = document.getElementById('link-' + appId);
      if (linkInput) linkInput.value = d.downloadUrl;
      const app = appsData.find(a => a.appId === appId);
      if (app) { if (slot === 'plugin') app.plugin_enlace = d.downloadUrl; else app.enlace = d.downloadUrl; }
      label.innerHTML = '<i class="fas fa-check"></i> Subido ✅';
      label.style.color = 'var(--g)';
      setTimeout(() => { progressWrap.style.display = 'none'; progressBar.style.width = '0%'; }, 2000);
      await refreshApps();
    } catch (e) {
      toast('❌ Error: ' + e.message);
      label.innerHTML = '<i class="fas fa-cloud-arrow-up"></i> APK → Storage';
      label.style.color = 'var(--c)';
      progressBar.style.background = '#ff6b6b';
      setTimeout(() => { progressWrap.style.display = 'none'; progressBar.style.background = 'linear-gradient(90deg,var(--p),var(--p2))'; }, 2500);
    }
    input.value = '';
  });

  xhr.addEventListener('error', () => {
    toast('❌ Error de red al subir el APK');
    label.innerHTML = '<i class="fas fa-cloud-arrow-up"></i> APK → Storage';
    label.style.color = 'var(--c)';
    progressWrap.style.display = 'none';
    input.value = '';
  });

  xhr.send(formData);
}

// ── DELETE APP ────────────────────────────────────────────────
// ── LIMPIAR APK (elimina solo el archivo de Telegram/Storage/Archive.org, mantiene la app) ─
async function deleteAPKFile(appId, slot = 'main', nombre = '') {
  if (!confirm(`¿Eliminar el APK de "${nombre}" de Telegram/Storage?\nLa app se mantiene en la tienda — solo se borra el archivo.\nTras esto puedes subir la nueva versión.`)) return;
  try {
    const res = await fetch(`${BACKEND}/api/admin/apps/${appId}/apk?slot=${slot}`, {
      method: 'DELETE', headers: { 'x-admin-session': ADMIN_SESSION || ADMIN_KEY }
    });
    const d = await res.json();
    if (!res.ok) throw new Error(d.error);
    // Actualizar el enlace localmente para reflejar que ya no hay APK
    const app = appsData.find(a => a.appId === appId);
    if (app) { if (slot === 'plugin') app.plugin_enlace = null; else app.enlace = '#'; }
    renderApps();
    toast(`🗑️ APK eliminado de ${d.deleted.archive ? 'Archive.org' : d.deleted.telegram ? 'Telegram' : 'Storage'}: ${nombre}`);
  } catch (e) { toast('❌ Error: ' + e.message); }
}

async function deleteApp(appId, nombre) {
  if (!confirm(`¿Eliminar "${nombre}" de la tienda? No se puede deshacer.`)) return;
  try {
    const res = await fetch(`${BACKEND}/api/admin/apps/${appId}`, {
      method: 'DELETE', headers: { 'x-admin-session': ADMIN_SESSION || ADMIN_KEY }
    });
    if (!res.ok) throw new Error((await res.json()).error);
    appsData = appsData.filter(a => a.appId !== appId);
    renderApps();
    toast('🗑️ Eliminada: ' + nombre);
  } catch (e) { toast('❌ Error: ' + e.message); }
}

// ── REFRESH APPS ──────────────────────────────────────────────
async function refreshApps() {
  const btn = document.querySelector('.top-actions .blog-btn-primary, .top-actions button[onclick*="refresh"]');
  if (btn) { btn.disabled = true; btn.innerHTML = '<i class="fas fa-spinner fa-spin"></i> Actualizando...'; }

  const tasks = [];

  // 1. Apps
  tasks.push(
    fetch(`${BACKEND}/api/admin/apps`, { headers: { 'x-admin-session': ADMIN_SESSION || ADMIN_KEY } })
      .then(r => r.ok ? r.json() : null)
      .then(d => { if (d) { appsData = d.apps; renderApps(); } })
      .catch(() => {})
  );

  // 2. Stats
  tasks.push(loadAdminStats().catch(() => {}));

  // 3. GitHub workflows + runs
  tasks.push(loadGhAutomation().catch(() => {}));

  // 3b. Tareas programadas (cron jobs de Render)
  tasks.push(loadGhJobs().catch(() => {}));

  // 4. GitHub secrets
  tasks.push(loadGhSecrets().catch(() => {}));

  // 5. GitHub variables
  tasks.push(loadGhVariables().catch(() => {}));

  // 6. Releases
  tasks.push(loadReleasesList().catch(() => {}));

  // 7. Visitors
  tasks.push(loadVisitors().catch(() => {}));

  // 8. Backend status
  tasks.push(checkStatus().catch(() => {}));

  await Promise.allSettled(tasks);

  if (btn) { btn.disabled = false; btn.innerHTML = '<i class="fas fa-sync-alt"></i> Refresh'; }
  toast('🔄 Panel actualizado — todo al día');
}

// ── PREVIEW ───────────────────────────────────────────────────
function openPreview(appId) {
  const app = appsData.find(a => a.appId === appId);
  if (!app) return;
  document.getElementById('prev-img').src = app.imagen || '';
  document.getElementById('prev-name').textContent = app.nombre;
  document.getElementById('prev-ver').textContent = 'v' + (app.version || '—') + ' · ' + (app.categoria || '');
  document.getElementById('prev-desc').textContent = app.descripcion || '';
  document.getElementById('preview-overlay').style.display = 'flex';
}
function closePreview() { document.getElementById('preview-overlay').style.display = 'none'; }

// ── SEARCH desktop ────────────────────────────────────────────
function searchApps(q) {
  const resEl = document.getElementById('srch-res');
  if (!resEl) return;
  if (!q.trim()) { resEl.style.display = 'none'; return; }
  const matches = appsData.filter(a =>
    a.nombre.toLowerCase().includes(q.toLowerCase()) || a.appId.includes(q.toLowerCase())
  );
  if (!matches.length) { resEl.style.display = 'none'; return; }
  resEl.style.display = 'block';
  resEl.innerHTML = matches.map(a => `
    <div class="srch-row" onclick="scrollToApp('${a.appId}')">
      <div><div class="srch-name">${a.nombre}</div><div class="srch-cat">${a.categoria || ''} · v${a.version || '—'}</div></div>
    </div>`).join('');
}

// ── SEARCH mobile ─────────────────────────────────────────────
function searchAppsM(q) {
  const resEl = document.getElementById('srch-res-m');
  if (!resEl) return;
  if (!q.trim()) { resEl.style.display = 'none'; return; }
  const matches = appsData.filter(a =>
    a.nombre.toLowerCase().includes(q.toLowerCase()) || a.appId.includes(q.toLowerCase())
  );
  if (!matches.length) { resEl.style.display = 'none'; return; }
  resEl.style.display = 'block';
  resEl.innerHTML = matches.map(a => `
    <div class="srch-row" onclick="scrollToApp('${a.appId}');document.getElementById('srch-res-m').style.display='none'">
      <div><div class="srch-name">${a.nombre}</div><div class="srch-cat">${a.categoria || ''} · v${a.version || '—'}</div></div>
    </div>`).join('');
}

function scrollToApp(appId) {
  ['srch-res','srch-res-m'].forEach(id => { const el = document.getElementById(id); if (el) el.style.display = 'none'; });
  const row = document.getElementById('row-' + appId);
  if (!row) return;
  row.scrollIntoView({ behavior: 'smooth', block: 'center' });
  row.style.outline = '2px solid var(--p)';
  setTimeout(() => { row.style.outline = ''; }, 1800);
}

// ── ADD FORM ──────────────────────────────────────────────────
function renderAddForm() {
  const panel = document.getElementById('tab-add');
  if (!panel) return;
  const nextId = 'app-' + (appsData.length + 1);
  panel.innerHTML = `
    <div class="section-title"><i class="fas fa-plus-circle"></i> Agregar Nueva App</div>
    <div class="card" style="max-width:640px">
      <div style="margin-bottom:1rem">
        <label style="font-family:var(--mono);font-size:.58rem;color:var(--muted);display:block;margin-bottom:.4rem;text-transform:uppercase;letter-spacing:.08em">Catálogo</label>
        <div id="dest-hint" style="font-size:.68rem;color:var(--c, #f7d08a);padding:.55rem .75rem;border-radius:10px;background:rgba(247,208,138,.06);border:1px solid rgba(247,208,138,.18)"><i class="fab fa-github"></i> Todas las apps se publican en el catálogo <strong>Open Source</strong> (aparecen en /opensource y activan el monitor automático de GitHub Releases).</div>
      </div>
      <div style="display:grid;grid-template-columns:1fr 1fr;gap:.85rem;margin-bottom:1rem">
        <div>
          <label style="font-family:var(--mono);font-size:.58rem;color:var(--muted);display:block;margin-bottom:.3rem;text-transform:uppercase;letter-spacing:.08em">App ID</label>
          <input class="ver-input" id="new-appId" value="${nextId}" style="width:100%" placeholder="app-14">
        </div>
        <div>
          <label style="font-family:var(--mono);font-size:.58rem;color:var(--muted);display:block;margin-bottom:.3rem;text-transform:uppercase;letter-spacing:.08em">Nombre</label>
          <input class="ver-input" id="new-nombre" style="width:100%" placeholder="NewPipe" oninput="onNewAppFieldsChange()">
        </div>
        <div>
          <label style="font-family:var(--mono);font-size:.58rem;color:var(--muted);display:block;margin-bottom:.3rem;text-transform:uppercase;letter-spacing:.08em">Versión</label>
          <input class="ver-input" id="new-version" style="width:100%" placeholder="1.0.0">
        </div>
        <div>
          <label style="font-family:var(--mono);font-size:.58rem;color:var(--muted);display:block;margin-bottom:.3rem;text-transform:uppercase;letter-spacing:.08em">
            Categoría <span id="new-catalog-badge" style="text-transform:none;letter-spacing:0;font-weight:700">💎 Premium</span>
          </label>
          <select class="ver-input" id="new-cat" style="width:100%">
            <option>Música</option><option>Video</option><option>Foto</option>
            <option>Utilidad</option><option>Seguridad</option><option>Juegos</option>
            <option>Root y Sistema</option><option>Multimedia</option>
            <option>Productividad</option><option>Lectura</option><option>Mensajería</option>
            <option>VPN y Privacidad</option><option>Redes Sociales</option><option>Tecnología</option>
          </select>
          <div id="new-cat-hint" style="font-size:.62rem;color:var(--muted);margin-top:.3rem"></div>
        </div>
        <div style="grid-column:1/-1">
          <label style="font-family:var(--mono);font-size:.58rem;color:var(--muted);display:block;margin-bottom:.3rem;text-transform:uppercase;letter-spacing:.08em">Descripción</label>
          <input class="ver-input" id="new-desc" style="width:100%" placeholder="Disfruta de..." oninput="onNewAppFieldsChange()">
        </div>
        <div style="grid-column:1/-1">
          <label style="font-family:var(--mono);font-size:.58rem;color:var(--muted);display:block;margin-bottom:.3rem;text-transform:uppercase;letter-spacing:.08em">Link Descarga</label>
          <input class="ver-input" id="new-enlace" style="width:100%" placeholder="https://...">
        </div>
        <div style="grid-column:1/-1">
          <label style="font-family:var(--mono);font-size:.58rem;color:var(--muted);display:block;margin-bottom:.3rem;text-transform:uppercase;letter-spacing:.08em">Imagen (ruta o URL)</label>
          <div style="display:flex;gap:.7rem;align-items:center">
            <img id="new-imagen-preview" src="" alt="" style="width:44px;height:44px;border-radius:12px;object-fit:cover;background:var(--card2);flex-shrink:0;display:none">
            <input class="ver-input" id="new-imagen" style="width:100%" placeholder="/img/NombreApp.png o https://raw.githubusercontent.com/..." oninput="previewNewImagen()">
          </div>
          <div id="new-imagen-hint" style="font-size:.62rem;color:var(--muted);margin-top:.35rem"></div>
          <div style="display:flex;gap:.5rem;margin-top:.5rem">
            <input class="ver-input" type="text" id="new-srcurl" placeholder="🔗 O pegá acá: repo GitHub / F-Droid / Play Store / imagen" style="flex:1">
            <button type="button" onclick="extractIconNew()" id="extract-btn-new" title="Extraer el ícono real y subirlo a img/ en tu repo (necesita el AppId cargado arriba)" style="padding:.4rem .7rem;border-radius:8px;background:rgba(247,208,138,.08);border:1px solid rgba(247,208,138,.2);color:var(--c);font-family:var(--mono);font-size:.62rem;cursor:pointer;white-space:nowrap">
              <i class="fas fa-download"></i> Extraer
            </button>
          </div>
        </div>
        <div style="grid-column:1/-1">
          <label style="font-family:var(--mono);font-size:.58rem;color:var(--muted);display:block;margin-bottom:.3rem;text-transform:uppercase;letter-spacing:.08em">Repositorio Open Source (opcional)</label>
          <input class="ver-input" id="new-source-repo" style="width:100%" placeholder="owner/repo — ej: TeamNewPipe/NewPipe" oninput="onNewAppFieldsChange()">
          <div style="font-size:.62rem;color:var(--muted);margin-top:.35rem">Si lo llenas, la app aparece en el catálogo Open Source en vez de Premium, y activa el monitor automático de releases de GitHub.</div>
        </div>
      </div>
      <button class="pub-btn" id="create-app-btn" style="background:linear-gradient(135deg,var(--p),var(--p2))" onclick="createApp()">
        <i class="fas fa-plus"></i> Crear App
      </button>
    </div>`;
  setAppDestino('opensource');
  updateCatalogBadge();
}

// ── DESTINO DE LA NUEVA APP: siempre Open Source (estático) ──
function setAppDestino(destino) {
  window._appDestino = 'opensource';
  const btn = document.getElementById('create-app-btn');
  const hint = document.getElementById('dest-hint');
  if (btn) btn.innerHTML = '<i class="fab fa-github"></i> Crear App Open Source';
  if (hint) hint.textContent = 'Se crea directo en MongoDB con source_repo — aparece en /opensource y el cron de GitHub Releases empieza a monitorearla en la próxima corrida. Repositorio Open Source es obligatorio.';
}

// ── AUTO-DETECCIÓN DE CATÁLOGO (Open Source vs Premium) Y CATEGORÍA ──
// Heurística por palabras clave, 100% en el navegador (sin llamar al
// backend ni a ninguna IA). Corre sobre nombre + descripción + repo
// cada vez que el admin escribe, y sugiere la categoría más probable.
// El admin siempre puede corregirla a mano en el <select>.
const CATEGORY_KEYWORDS = {
  'Redes Sociales':   ['whatsapp', 'instagram', 'tiktok', 'facebook', 'twitter', 'threads', 'reddit', 'status', 'red social'],
  'Mensajería':       ['mail', 'correo', 'messenger', 'sms', 'signal', 'tusky', 'mastodon', 'k-9', 'thunderbird', 'chat'],
  'Música':           ['music', 'música', 'spotify', 'tidal', 'deezer', 'audio', 'song', 'podcast', 'antennapod', 'reproductor de música'],
  'Video':            ['video', 'stream', 'pelicula', 'película', 'movie', 'netflix', 'player', 'reproductor de video', 'tv', 'anime', 'cloudstream', 'flix'],
  'Foto':             ['photo', 'foto', 'gallery', 'galería', 'camera', 'cámara', 'picsart', 'remini', 'scanner', 'escáner', 'imagen'],
  'Root y Sistema':   ['root', 'magisk', 'kernel', 'shizuku', 'debloat', 'uninstall', 'desinstal', 'freeze', 'congela', 'optimiz', 'lsposed', 'xposed', 'app manager'],
  'VPN y Privacidad': ['vpn', 'proxy', 'privacy', 'privacidad', ' tor ', 'firewall', 'dns', 'adblock', 'bloquea anuncios', 'anti-track'],
  'Productividad':    ['file manager', 'explorador de archivos', 'archivo', 'nota', 'tarea', 'calendar', 'calendario', 'password', 'contraseñ', 'nextcloud', 'office'],
  'Lectura':          ['reader', 'lector', 'manga', 'book', 'libro', 'pdf', 'comic', 'cómic'],
  'Tecnología':       ['sdk', 'terminal', 'developer', 'desarroll', 'api', 'debug', 'emulator', 'emulador', 'ide', 'compilador'],
  'Utilidad':         ['tool', 'utilidad', 'recorder', 'grabad', 'saver', 'guarda', 'cleaner', 'limpia', 'booster', 'optimizador', 'descargador'],
  'Juegos':           ['game', 'juego', 'gaming', 'emulador de juegos'],
  'Seguridad':        ['security', 'seguridad', 'antivirus', 'malware', 'bitwarden', 'contraseñas'],
};

function detectCategoria() {
  const text = [
    document.getElementById('new-nombre')?.value || '',
    document.getElementById('new-desc')?.value || '',
    document.getElementById('new-source-repo')?.value || '',
  ].join(' ').toLowerCase();
  if (!text.trim()) return null;

  let best = null, bestScore = 0;
  for (const [cat, keywords] of Object.entries(CATEGORY_KEYWORDS)) {
    const score = keywords.reduce((n, k) => n + (text.includes(k) ? 1 : 0), 0);
    if (score > bestScore) { bestScore = score; best = cat; }
  }
  return best;
}

function updateCatalogBadge() {
  const repo  = document.getElementById('new-source-repo')?.value.trim();
  const badge = document.getElementById('new-catalog-badge');
  if (!badge) return;
  if (repo) { badge.textContent = '🌐 Open Source'; badge.style.color = 'var(--c, #f7d08a)'; }
  else      { badge.textContent = '💎 Premium';      badge.style.color = 'var(--p, #ff0080)'; }
}

let _catDetectDebounce = null;
function onNewAppFieldsChange() {
  updateCatalogBadge();
  clearTimeout(_catDetectDebounce);
  _catDetectDebounce = setTimeout(() => {
    const hint = document.getElementById('new-cat-hint');
    const detected = detectCategoria();
    const select = document.getElementById('new-cat');
    if (!select) return;
    if (detected) {
      select.value = detected;
      if (hint) hint.textContent = `🔍 Categoría detectada automáticamente: ${detected} (podés cambiarla si no es correcta)`;
    } else if (hint) {
      hint.textContent = '';
    }
  }, 350);
}

// ── PREVIEW EN VIVO DEL ÍCONO AL CREAR APP ──────────────────────
// Usa el mismo optimizador (wsrv.nl) que ya corre en opensource.js
// para que el preview refleje exactamente lo que verá el usuario.
let _previewDebounce = null;
function previewNewImagen() {
  clearTimeout(_previewDebounce);
  _previewDebounce = setTimeout(() => {
    const val   = document.getElementById('new-imagen').value.trim();
    const img   = document.getElementById('new-imagen-preview');
    const hint  = document.getElementById('new-imagen-hint');
    if (!val) { img.style.display = 'none'; hint.textContent = ''; return; }

    if (val.includes('opengraph.githubassets.com')) {
      img.style.display = 'none';
      hint.textContent = '⚠️ Ese es el banner/portada social del repo, no el ícono de la app. Busca el ícono real dentro del repo (assets/, fastlane/, mipmap-xxxhdpi/) o en su ficha de F-Droid.';
      hint.style.color = 'var(--danger, #f66)';
      return;
    }

    if (!isAcceptedImageLink(val)) {
      img.style.display = 'none';
      hint.textContent = '⚠️ Link no reconocido — usa jpg/png/webp, captura de Play Store, raw de GitHub/GitLab/Codeberg, o ícono de F-Droid';
      hint.style.color = 'var(--danger, #f66)';
      return;
    }

    const optimized = (typeof getOptimizedImageUrl === 'function' && !val.startsWith('/'))
      ? getOptimizedImageUrl(val, 88, 88)
      : val;
    img.src = optimized;
    img.style.display = 'block';
    img.onerror = () => { hint.textContent = '⚠️ El link parece válido pero la imagen no cargó — verifícalo'; hint.style.color = 'var(--danger, #f66)'; };
    img.onload  = () => { hint.textContent = '✅ Imagen cargada correctamente'; hint.style.color = 'var(--ok, #6f6)'; };
  }, 300);
}

// ── EXTRAER ÍCONO EN EL FORMULARIO DE NUEVA APP ─────────────────
// Igual que extractIcon(), pero para una app que todavía no existe
// en la base de datos: solo sube la imagen a img/ y completa el
// campo "Imagen" del formulario. "Crear App" hace el resto.
async function extractIconNew() {
  const appIdVal = document.getElementById('new-appId').value.trim();
  if (!appIdVal) return toast('⚠️ Completá el AppId arriba primero (se usa como nombre del archivo)');
  const sourceUrl = document.getElementById('new-srcurl').value.trim();
  if (!sourceUrl) return toast('⚠️ Pegá primero el link del repo, F-Droid, Play Store o la imagen');

  const btn = document.getElementById('extract-btn-new');
  const originalHtml = btn.innerHTML;
  btn.disabled = true; btn.innerHTML = '<i class="fas fa-spinner fa-spin"></i>';
  try {
    const res = await fetch(`${BACKEND}/api/admin/extract-icon`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...adminHeaders() },
      body: JSON.stringify({ sourceUrl, filename: appIdVal }),
    });
    const d = await res.json();
    if (!res.ok) throw new Error(d.error || 'No se pudo extraer el ícono');

    document.getElementById('new-imagen').value = d.imagen;
    previewNewImagen();
    toast('✅ Ícono subido a tu repo (' + d.imagen + ') — ahora dale "Crear App"');
  } catch (e) {
    toast('❌ ' + e.message);
  } finally {
    btn.disabled = false; btn.innerHTML = originalHtml;
  }
}

async function createApp() {
  const body = {
    appId:       document.getElementById('new-appId').value.trim(),
    nombre:      document.getElementById('new-nombre').value.trim(),
    version:     document.getElementById('new-version').value.trim(),
    categoria:   document.getElementById('new-cat').value,
    descripcion: document.getElementById('new-desc').value.trim(),
    enlace:      convertToDirectLink(document.getElementById('new-enlace').value.trim() || '#'),
    imagen:      normalizeImagePath(document.getElementById('new-imagen').value.trim()),
    source_repo: document.getElementById('new-source-repo').value.trim() || null,
    tag: '🆕', verified: true,
  };
  if (!body.appId || !body.nombre) return toast('❌ AppId y Nombre son obligatorios');
  if (body.imagen && !isAcceptedImageLink(body.imagen)) {
    toast('⚠️ Ese link de imagen puede no cargar bien — usa jpg/png/webp, una captura de Play Store o un raw de GitHub/GitLab/Codeberg');
  }

  // ── DESTINO: OPEN SOURCE — requiere repo (activa el monitor de releases) ──
  if (!body.source_repo) {
    return toast('❌ Repositorio Open Source (owner/repo) es obligatorio');
  }

  try {
    const res = await fetch(`${BACKEND}/api/admin/apps`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...adminHeaders() },
      body: JSON.stringify(body),
    });
    if (!res.ok) throw new Error((await res.json()).error);
    toast('✅ App Open Source creada: ' + body.nombre + ' — el monitor de releases la revisa en la próxima corrida del cron');
    await refreshApps();
    document.querySelectorAll('.admin-tab')[0].click();
  } catch (e) { toast('❌ ' + e.message); }
}

// ── SEED ──────────────────────────────────────────────────────
async function syncNewOpenSourceApps(button = null) {
  button ||= document.getElementById('sync-open-source-btn') || document.getElementById('csu-sync-btn');
  const original = button?.innerHTML;
  if (button) { button.disabled = true; button.innerHTML = '<i class="fas fa-spinner fa-spin"></i> Revisando lista…'; }
  try {
    const previewRes = await fetch(`${BACKEND}/api/admin/apps/catalog-sync-preview`, { headers: adminHeaders() });
    const preview = await previewRes.json().catch(() => null);
    if (!previewRes.ok || !preview?.ok) throw new Error(preview?.error || `No se pudo leer la vista previa (HTTP ${previewRes.status})`);

    const create  = Array.isArray(preview.create) ? preview.create : [];
    const additions = create.map(app => `• ${app.nombre || app.appId} (${app.appId})`).join('\n') || '• Ninguna';
    const message = [
      `Fuentes: ${(Array.isArray(preview.source) ? preview.source : [preview.source]).join(' + ')}`,
      `Apps encontradas: ${preview.total}`,
      `Ya existentes (se conservan sin cambios): ${preview.existing ?? preview.current ?? 0}`,
      `Nuevas para agregar: ${create.length}`,
      `Nuevas:\n${additions}`,
      '',
      'La sincronización solo agrega IDs nuevos. No edita ni elimina registros existentes ni sus APK, logos o metadatos.',
      '',
      '¿Sincronizar las apps nuevas?'
    ].join('\n');
    if (!confirm(message)) return;

    if (button) button.innerHTML = '<i class="fas fa-spinner fa-spin"></i> Actualizando catálogo…';
    const resultRes = await fetch(`${BACKEND}/api/admin/apps/sync-new-catalog`, {
      method: 'POST',
      headers: adminHeaders(),
    });
    const result = await resultRes.json().catch(() => null);
    if (!resultRes.ok || !result?.ok) throw new Error(result?.error || `Falló la sincronización (HTTP ${resultRes.status})`);

    toast(result.created
      ? `✅ Store sincronizada: ${result.created} apps nuevas agregadas; ${result.existing} existentes conservadas`
      : `✅ Store al día: no hay apps nuevas; ${result.existing} registros existentes conservados`);
    await refreshApps();
    if (document.getElementById('tab-codesu')) loadCodeSuPanel();
  } catch (e) {
    toast('❌ No se pudieron sincronizar las apps: ' + e.message);
  } finally {
    if (button) { button.disabled = false; button.innerHTML = original; }
  }
}

// ── SOLICITUDES ───────────────────────────────────────────────
async function loadAdminRequests() {
  const list = document.getElementById('req-list-admin');
  list.innerHTML = '<div style="padding:2rem;text-align:center;font-family:var(--mono);font-size:.74rem;color:var(--muted)">Cargando...</div>';
  try {
    const res = await fetch(`${BACKEND}/api/requests`);
    const d   = await res.json();
    const set = (id, v) => { const el = document.getElementById(id); if (el) el.textContent = v; };
    set('st-requests', d.requests?.length || 0);
    if (!d.requests?.length) {
      list.innerHTML = '<div style="padding:2rem;text-align:center;font-family:var(--mono);font-size:.74rem;color:var(--muted)">No hay solicitudes pendientes</div>';
      return;
    }
    list.innerHTML = d.requests.map(r => `
      <div class="req-row">
        <div class="req-name">${escapeHtml(r.appName)}<small>${escapeHtml(r.reason || '')}</small></div>
        <div class="req-votes">+${r.votes} votos</div>
        <button class="req-action req-done"   onclick="markRequest('${r._id}','done')"><i class="fas fa-check"></i> Agregar</button>
        <button class="req-action req-reject" onclick="markRequest('${r._id}','rejected')"><i class="fas fa-times"></i> Rechazar</button>
      </div>`).join('');
  } catch {
    list.innerHTML = '<div style="padding:2rem;text-align:center;font-family:var(--mono);font-size:.74rem;color:#ff6b6b">Error conectando al backend</div>';
  }
}

async function markRequest(id, status) {
  try {
    await fetch(`${BACKEND}/api/requests/${id}`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json', ...adminHeaders() },
      body: JSON.stringify({ status }),
    });
    toast(status === 'done' ? '✅ Marcada como agregada' : '🗑️ Rechazada');
    loadAdminRequests();
  } catch { toast('❌ Error'); }
}

// ── RATINGS ───────────────────────────────────────────────────
async function loadAdminRatings() {
  const list = document.getElementById('ratings-list');
  try {
    const res = await fetch(`${BACKEND}/api/ratings`);
    const d   = await res.json();
    const ratings = d.ratings || {};
    const total = Object.values(ratings).reduce((s, r) => s + r.count, 0);
    const set = (id, v) => { const el = document.getElementById(id); if (el) el.textContent = v; };
    set('st-ratings', total);
    if (!Object.keys(ratings).length) {
      list.innerHTML = '<div style="padding:2rem;text-align:center;font-family:var(--mono);font-size:.74rem;color:var(--muted)">Aún no hay ratings</div>';
      return;
    }
    list.innerHTML = Object.entries(ratings).map(([id, r]) => {
      const app = appsData.find(a => a.appId === id);
      const stars = '⭐'.repeat(Math.round(r.avg));
      return `<div class="req-row">
        <div class="req-name">${escapeHtml((app && app.nombre) || id)}</div>
        <div style="font-family:var(--mono);font-size:.74rem;color:var(--a)">${stars} ${r.avg}/5</div>
        <div style="font-family:var(--mono);font-size:.63rem;color:var(--muted)">${r.count} votos</div>
        <div></div>
      </div>`;
    }).join('');
  } catch {
    list.innerHTML = '<div style="padding:2rem;text-align:center;font-family:var(--mono);font-size:.74rem;color:#ff6b6b">Error</div>';
  }
}

async function loadAdminStats() {
  try {
    const [reqRes, ratRes] = await Promise.all([
      fetch(`${BACKEND}/api/requests`),
      fetch(`${BACKEND}/api/ratings`)
    ]);
    const req = await reqRes.json();
    const rat = await ratRes.json();
    const set = (id, v) => { const el = document.getElementById(id); if (el) el.textContent = v; };
    set('st-requests', req.requests?.length || 0);
    set('st-ratings',  Object.values(rat.ratings || {}).reduce((s, r) => s + r.count, 0));
  } catch {}
}

// ── SUPABASE STATS ────────────────────────────────────────────
// Backend devuelve: { daily[], tools[], downloads[], total_events }
// daily[]     -> { date, visits, downloads, chat_msgs, tool_uses, contacts }
// tools[]     -> { tool_name, uses }
// downloads[] -> { app_name, downloads }
async function loadSupabaseStats() {
  const set = (id, v) => { const el = document.getElementById(id); if (el) el.textContent = v ?? '—'; };
  try {
    const res = await fetch(`${BACKEND}/api/stats/supabase`);
    if (!res.ok) throw new Error('HTTP ' + res.status);
    const d = await res.json();
    if (d.error) throw new Error(d.error);

    // Fila de hoy para los KPIs diarios
    const today = new Date().toISOString().slice(0, 10);
    const todayRow = (d.daily || []).find(r => r.date === today) || {};

    set('sb-events',    d.total_events       ?? 0);
    set('sb-visits',    todayRow.visits       ?? 0);
    set('sb-downloads', todayRow.downloads    ?? 0);
    set('sb-chats',     todayRow.chat_msgs    ?? 0);

    // Renderizar gráficas con el mapping correcto
    renderCharts({
      daily_visits:  (d.daily     || []).slice(0, 30).reverse(), // asc para el chart
      top_tools:      d.tools     || [],
      top_downloads:  d.downloads || [],
    });
  } catch (e) {
    console.warn('Supabase stats error:', e.message);
    ['sb-events','sb-visits','sb-downloads','sb-chats'].forEach(id => set(id, '—'));
  }
}

// ── CHARTS ────────────────────────────────────────────────────
const _charts = {};
function renderCharts(data) {
  if (typeof Chart === 'undefined') return;
  const palette   = ['#d98a1f','#00e676','#f7d08a','#f0b95a','#d9a08f','#ff5f56','#22c55e','#22c55e'];
  const gridColor = 'rgba(255,255,255,.05)';
  const tickFont  = { size: 10, family: 'JetBrains Mono' };
  const tickColor = 'rgba(240,240,250,.4)';

  const mkBar = (id, labels, values, color) => {
    const ctx = document.getElementById(id);
    if (!ctx) return;
    if (_charts[id]) _charts[id].destroy();
    _charts[id] = new Chart(ctx, {
      type: 'bar',
      data: { labels, datasets: [{ data: values, backgroundColor: color + '33', borderColor: color, borderWidth: 2, borderRadius: 6 }] },
      options: { responsive: true, maintainAspectRatio: true,
        plugins: { legend: { display: false } },
        scales: {
          x: { grid: { color: gridColor }, ticks: { color: tickColor, font: tickFont } },
          y: { grid: { color: gridColor }, ticks: { color: tickColor, font: tickFont }, beginAtZero: true }
        }
      }
    });
  };

  const mkDoughnut = (id, labels, values) => {
    const ctx = document.getElementById(id);
    if (!ctx) return;
    if (_charts[id]) _charts[id].destroy();
    _charts[id] = new Chart(ctx, {
      type: 'doughnut',
      data: { labels, datasets: [{ data: values, backgroundColor: palette.map(c => c + '88'), borderColor: palette, borderWidth: 2 }] },
      options: { responsive: true, maintainAspectRatio: true,
        plugins: { legend: { position: 'bottom', labels: { color: tickColor, font: tickFont, padding: 12, boxWidth: 10 } } }
      }
    });
  };

  if (data.daily_visits?.length)   mkBar('chart-visits',     data.daily_visits.map(d => d.date?.slice(5) || ''),   data.daily_visits.map(d => d.visits || 0),      '#f7d08a');
  if (data.top_tools?.length)      mkDoughnut('chart-tools',     data.top_tools.map(t => t.tool_name),              data.top_tools.map(t => t.uses));
  if (data.top_downloads?.length)  mkDoughnut('chart-downloads', data.top_downloads.map(t => t.app_name),           data.top_downloads.map(t => t.downloads));
}

// ═══════════════════════════════════════════
//  DB RUNNER — subir .sql/.json y aplicarlo a Supabase o MongoDB
// ═══════════════════════════════════════════
let dbTarget = null;

function selectDbTarget(target) {
  dbTarget = target;
  document.getElementById('db-card-supabase').classList.toggle('active', target === 'supabase');
  document.getElementById('db-card-mongo').classList.toggle('active', target === 'mongo');

  const input = document.getElementById('db-file-input');
  input.accept = target === 'supabase' ? '.sql,.txt' : '.json';

  document.getElementById('db-drop-label').textContent =
    target === 'supabase' ? 'Arrastra tu archivo .sql aquí' : 'Arrastra tu archivo .json aquí';
  document.getElementById('db-drop-sub').textContent =
    target === 'supabase'
      ? 'Se ejecutará como SQL crudo contra Postgres (requiere exec_sql — ver bootstrap_exec_sql.sql)'
      : 'Formato: { "collections": [{ "name": "...", "indexes": [{ "keys": {...} }] }] }';
  document.getElementById('db-run-target').textContent = target === 'supabase' ? 'Supabase' : 'MongoDB';
  updateDbRunBtn();
}

function handleDbDrop(e) {
  e.preventDefault();
  e.currentTarget.classList.remove('drag-over');
  if (e.dataTransfer.files?.length) handleDbFile(e.dataTransfer.files);
}

function handleDbFile(files) {
  const f = files?.[0];
  if (!f) return;
  if (!dbTarget) { toast('⚠️ Elige primero Supabase o MongoDB'); return; }
  const reader = new FileReader();
  reader.onload = () => { document.getElementById('db-content').value = reader.result; updateDbRunBtn(); };
  reader.onerror = () => toast('❌ No se pudo leer el archivo');
  reader.readAsText(f);
}

function updateDbRunBtn() {
  const btn = document.getElementById('db-run-btn');
  if (!btn) return;
  const has = !!dbTarget && document.getElementById('db-content').value.trim().length > 0;
  btn.disabled = !has;
}

function clearDbRunner() {
  document.getElementById('db-content').value = '';
  document.getElementById('db-file-input').value = '';
  updateDbRunBtn();
  renderDbLog([]);
}

function dbEsc(s) {
  return String(s ?? '').replace(/[&<>"']/g, c => ({ '&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;' }[c]));
}

function renderDbLog(results, meta) {
  const box = document.getElementById('db-log');
  if (!box) return;
  if (!results || !results.length) {
    box.innerHTML = '<div style="color:var(--muted);font-family:var(--mono);font-size:.7rem">Sin ejecuciones todavía.</div>';
    return;
  }
  const head = meta ? `<div style="margin-bottom:.6rem;font-family:var(--mono);font-size:.72rem;font-weight:700">${dbEsc(meta)}</div>` : '';
  box.innerHTML = head + results.map(r => {
    const label = r.stmt || r.collection || '(sin nombre)';
    return `<div class="db-log-line">
      <i class="fas ${r.ok ? 'fa-circle-check' : 'fa-circle-xmark'}" style="color:${r.ok ? 'var(--g)' : '#ff6b6b'}"></i>
      <div>
        <div style="color:${r.ok ? 'var(--text)' : '#ff6b6b'}">${dbEsc(label)}</div>
        ${r.ok ? '' : `<div style="color:#ff6b6b;opacity:.85;margin-top:.15rem">${dbEsc(r.error)}</div>`}
      </div>
    </div>`;
  }).join('');
}

async function runDbScript() {
  if (!dbTarget) return;
  const content = document.getElementById('db-content').value.trim();
  if (!content) return;

  const label = dbTarget === 'supabase' ? 'Supabase (SQL crudo)' : 'MongoDB (esquema de colecciones)';
  if (!confirm(`⚠️ Vas a ejecutar cambios reales en ${label}.\n\nRevisa que el contenido sea correcto — esta acción no se deshace automáticamente.\n\n¿Continuar?`)) return;

  const btn = document.getElementById('db-run-btn');
  const originalHtml = btn.innerHTML;
  btn.disabled = true;
  btn.innerHTML = '<i class="fas fa-spinner fa-spin"></i> Ejecutando...';

  try {
    const res = await fetch(`${BACKEND}/api/admin/db/run`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...adminHeaders() },
      body: JSON.stringify({ target: dbTarget, content }),
    });
    const data = await res.json();
    if (!res.ok && !data.results) throw new Error(data.error || `HTTP ${res.status}`);

    const total = data.total ?? (data.results || []).length;
    const failed = data.failed ?? (data.results || []).filter(r => !r.ok).length;
    renderDbLog(data.results || [], `${data.ok ? '✅' : '⚠️'} ${total - failed}/${total} sentencias OK`);
    toast(data.ok ? '✅ Ejecutado sin errores' : `⚠️ ${failed} fallaron — revisa el log`);
  } catch (e) {
    renderDbLog([{ ok: false, stmt: 'Error de conexión', error: e.message }]);
    toast('❌ ' + e.message);
  } finally {
    btn.disabled = false;
    btn.innerHTML = originalHtml;
    updateDbRunBtn();
  }
}

// ═══════════════════════════════════════════
//  VISITANTES — Supabase visitor_logs
// ═══════════════════════════════════════════
let _allVisitors = [];

async function loadVisitors() {
  const body = document.getElementById('vt-body');
  if (!body) return;
  body.innerHTML = '<tr><td colspan="8" style="text-align:center;padding:2.5rem;font-family:var(--mono);color:var(--muted)"><i class="fas fa-spinner fa-spin" style="margin-right:.5rem"></i>Cargando visitantes desde Supabase...</td></tr>';
  try {
    const res  = await fetch(`${BACKEND}/api/admin/visitors?limit=500`, {
      headers: { 'x-admin-session': ADMIN_SESSION || ADMIN_KEY }
    });
    const data = await res.json();
    if (!res.ok || !data.ok) throw new Error(data.error || 'Error del servidor');
    _allVisitors = data.visitors || [];
    renderVisitors(_allVisitors);
    updateVisitorKPIs(_allVisitors);
  } catch (e) {
    body.innerHTML = `<tr><td colspan="8" style="text-align:center;padding:2rem;color:#ff6b6b;font-family:var(--mono)">${escapeHtml(e.message)}</td></tr>`;
  }
}

function countryFlag(code) {
  if (!code || code.length !== 2) return '🌐';
  return String.fromCodePoint(...[...code.toUpperCase()].map(c => 0x1F1E6 + c.charCodeAt(0) - 65));
}

function riskPill(score) {
  if (!score) return '<span style="color:var(--muted);font-size:.65rem">—</span>';
  const color = score >= 70 ? '#ff5f56' : score >= 30 ? '#ffbd2e' : '#00e676';
  const bg    = score >= 70 ? 'rgba(255,95,86,.12)' : score >= 30 ? 'rgba(255,189,46,.12)' : 'rgba(0,230,118,.12)';
  return `<span class="risk-pill" style="background:${bg};color:${color}">${score}/100</span>`;
}

function fmtDate(iso) {
  if (!iso) return '—';
  const d = new Date(iso);
  return d.toLocaleDateString('es-GT', { day: '2-digit', month: 'short', year: '2-digit' })
       + ' ' + d.toLocaleTimeString('es-GT', { hour: '2-digit', minute: '2-digit' });
}

function renderVisitors(list) {
  const body = document.getElementById('vt-body');
  if (!body) return;
  if (!list.length) {
    body.innerHTML = '<tr><td colspan="8" style="text-align:center;padding:2.5rem;font-family:var(--mono);color:var(--muted)">Sin visitas registradas aún — visita index.html para generar datos</td></tr>';
    return;
  }
  body.innerHTML = list.map((v, i) => `
    <tr onclick="showVisitorJSON(${i})">
      <td style="font-family:var(--mono);font-size:.7rem;color:var(--c)">${escapeHtml(v.ip || '—')}</td>
      <td>${countryFlag(v.country_code)} <span style="font-size:.76rem">${escapeHtml(v.country || '—')}</span></td>
      <td style="color:var(--muted);font-size:.7rem">${escapeHtml(v.city || '—')}${v.region ? ', '+escapeHtml(v.region) : ''}</td>
      <td style="max-width:150px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-size:.68rem;color:var(--muted)" title="${escapeHtml(v.isp||'')}">${escapeHtml(v.isp || v.org || '—')}</td>
      <td>${riskPill(v.risk_score)}</td>
      <td>
        ${v.is_vpn   ? '<span class="flag-badge" style="background:rgba(255,189,46,.15);color:#ffbd2e">VPN</span>'   : ''}
        ${v.is_proxy ? '<span class="flag-badge" style="background:rgba(255,95,86,.15);color:#ff5f56">PROXY</span>' : ''}
        ${v.is_bot   ? '<span class="flag-badge" style="background:rgba(217,160,143,.15);color:#d9a08f">BOT</span>'  : ''}
        ${(!v.is_vpn && !v.is_proxy && !v.is_bot) ? '<span style="color:var(--muted);font-size:.65rem">—</span>' : ''}
      </td>
      <td style="font-family:var(--mono);font-size:.65rem;color:var(--muted)">${escapeHtml(v.page || '/')}</td>
      <td style="font-family:var(--mono);font-size:.65rem;color:var(--muted);white-space:nowrap">${fmtDate(v.visited_at)}</td>
    </tr>
  `).join('');
}

function showVisitorJSON(index) {
  const data = _allVisitors[index];
  if (!data) return;
  document.getElementById('vt-json-content').textContent = JSON.stringify(data, null, 2);
  document.getElementById('vt-json-overlay').style.display = 'flex';
}
function closeVisitorJSON() { document.getElementById('vt-json-overlay').style.display = 'none'; }

function updateVisitorKPIs(list) {
  const today     = new Date().toDateString();
  const todayN    = list.filter(v => new Date(v.visited_at).toDateString() === today).length;
  const countries = new Set(list.map(v => v.country_code).filter(Boolean)).size;
  const vpnProxy  = list.filter(v => v.is_vpn || v.is_proxy).length;
  const set = (id, v) => { const el = document.getElementById(id); if (el) el.textContent = v; };
  set('vt-total',     list.length);
  set('vt-today',     todayN);
  set('vt-countries', countries);
  set('vt-vpn',       vpnProxy);
}

function filterVisitors() {
  const q = (document.getElementById('vt-search')?.value || '').toLowerCase();
  const filtered = q
    ? _allVisitors.filter(v => [v.ip, v.country, v.city, v.region, v.isp, v.org, v.page]
        .some(f => (f || '').toLowerCase().includes(q)))
    : _allVisitors;
  renderVisitors(filtered);
}

function exportVisitors() {
  if (!_allVisitors.length) { toast('No hay datos para exportar'); return; }
  const headers = ['IP','País','Código','Ciudad','Región','ISP','Org','VPN','Proxy','Bot','Riesgo','Página','Fecha'];
  const rows = _allVisitors.map(v => [
    v.ip, v.country, v.country_code, v.city, v.region,
    v.isp, v.org, v.is_vpn, v.is_proxy, v.is_bot,
    v.risk_score, v.page, v.visited_at
  ].map(x => `"${String(x ?? '').replace(/"/g,'""')}"`).join(','));
  const csv  = [headers.join(','), ...rows].join('\n');
  const blob = new Blob(['\uFEFF' + csv], { type: 'text/csv;charset=utf-8' });
  const a    = Object.assign(document.createElement('a'), {
    href: URL.createObjectURL(blob),
    download: `visitantes_${new Date().toISOString().slice(0,10)}.csv`
  });
  a.click(); toast('✅ CSV exportado');
}

// ── STATUS CHECK ──────────────────────────────────────────────
async function checkStatus() {
  const services = [
    { id: 'backend',   name: 'Backend — Render',          url: BACKEND },
    { id: 'mongo',     name: 'MongoDB Atlas',             url: BACKEND },
    { id: 'supabase',  name: 'Supabase',                  url: BACKEND },
    { id: 'groq',      name: 'Groq AI',                   url: BACKEND },
    { id: 'vercel',    name: 'Vercel (Frontend)',         url: 'https://wilson360-labs.vercel.app' },
    { id: 'webpush',   name: 'Web Push (VAPID)',          url: BACKEND },
    { id: 'fcm',       name: 'Push Android (FCM)',        url: BACKEND },
    { id: 'keepalive', name: 'Keepalive Render',          url: BACKEND },
    { id: 'webhook',   name: 'Webhook GitHub (releases)', url: BACKEND },
  ];
  const grid = document.getElementById('svc-grid');
  grid.innerHTML = services.map(s => `
    <div class="svc-card loading" id="svc-${s.id}">
      <div><span class="svc-dot"></span><span class="svc-name">${s.name}</span></div>
      <div class="svc-url">${s.url.replace('https://','')}</div>
      <div class="svc-latency">Verificando...</div>
    </div>`).join('');

  const setCard = (id, status, latency) => {
    const el = document.getElementById('svc-' + id);
    if (!el) return;
    el.className = 'svc-card ' + status;
    el.querySelector('.svc-latency').textContent = latency;
  };

  try {
    const t0  = Date.now();
    const res = await fetch(`${BACKEND}/api/health`, { headers: { 'x-admin-session': ADMIN_SESSION || ADMIN_KEY } });
    const d   = await res.json();
    const lat = Date.now() - t0;
    setCard('backend',  'online',                                         `${lat}ms`);
    setCard('mongo',    d.mongo    === 'connected' ? 'online' : 'offline', d.mongo === 'connected' ? `${lat}ms` : 'Desconectado');
    setCard('supabase', d.storage  === 'supabase'  ? 'online' : 'offline', d.storage === 'supabase' ? `${lat}ms` : 'Sin configurar (URL/KEY)');
    setCard('groq',     d.groq     === 'ok'        ? 'online' : 'warning', d.groq    === 'ok'        ? `${lat}ms` : 'Sin API key');
    setCard('webpush',  d.push_web?.startsWith('ok') ? 'online' : 'warning', d.push_web?.startsWith('ok') ? 'VAPID OK' : 'Faltan VAPID keys');
    setCard('fcm',      d.push_android?.startsWith('ok') ? 'online' : 'warning', d.push_android?.startsWith('ok') ? 'FCM OK' : 'Falta FIREBASE_SERVICE_ACCOUNT');
    setCard('keepalive', d.render_keepalive?.startsWith('ok') ? 'online' : 'warning', d.render_keepalive?.startsWith('ok') ? 'RENDER_EXTERNAL_URL OK' : 'Falta RENDER_EXTERNAL_URL');
    setCard('webhook',  d.github_webhook_secret?.startsWith('ok') ? 'online' : 'warning', d.github_webhook_secret?.startsWith('ok') ? 'Webhook OK' : 'Falta GITHUB_WEBHOOK_SECRET');
  } catch {
    ['backend','mongo','supabase','groq','webpush','fcm','keepalive','webhook'].forEach(k => setCard(k, 'offline', 'Sin respuesta'));
  }

  try {
    const t0 = Date.now();
    await fetch('https://wilson360-labs.vercel.app', { mode: 'no-cors' });
    setCard('vercel', 'online', `${Date.now()-t0}ms`);
  } catch {
    setCard('vercel', 'warning', 'CORS (ok)');
  }
}

// ── KEY PROBE (funcionamiento real + latencia) ────────────────
async function checkKeys(force = false) {
  const listEl = document.getElementById('key-check-list');
  const sumEl  = document.getElementById('key-check-summary');
  if (!listEl || !sumEl) return;
  if (!force && listEl.dataset.loaded === '1') return;
  listEl.dataset.loaded = '1';
  const colors = { ok: '#4ade80', warning: '#facc15', error: '#fb7185', unverified: 'var(--muted)', missing: 'var(--muted)' };
  const labels = { ok: 'OK', warning: 'Aviso', error: 'Fallo', unverified: 'Sin prueba', missing: 'No configurada' };
  sumEl.innerHTML = '<span class="live-badge" style="color:var(--muted)">Comprobando keys…</span>';
  listEl.innerHTML = '<div style="padding:.5rem;color:var(--muted)">Comprobando keys y latencia…</div>';
  try {
    const res = await fetch(`${BACKEND}/api/admin/keys/probe${force ? '?refresh=1' : ''}`, {
      headers: adminHeaders(), cache: 'no-store',
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok || !data.ok) throw new Error(data.error || `HTTP ${res.status}`);
    const c = data.counts || {};
    sumEl.innerHTML = [
      `<span class="live-badge" style="color:${colors.ok}">${c.ok || 0} OK</span>`,
      `<span class="live-badge" style="color:${colors.error}">${c.error || 0} fallos</span>`,
      `<span class="live-badge" style="color:${colors.warning}">${c.warning || 0} avisos</span>`,
      `<span class="live-badge" style="color:var(--muted)">${(c.unverified || 0) + (c.missing || 0)} sin prueba / ausentes</span>`,
      `<span class="live-badge" style="color:var(--muted)">${data.total_ms ?? 0}ms total${data.cached ? ' · caché' : ''}</span>`,
    ].join('');
    listEl.innerHTML = (data.results || []).map(item => `
      <div style="display:grid;grid-template-columns:minmax(0,1.1fr) minmax(0,1.5fr) minmax(56px,auto);gap:.45rem;align-items:start;padding:.42rem .5rem;border-bottom:1px solid var(--border);min-width:0">
        <code style="color:var(--text);overflow-wrap:anywhere;min-width:0">${escapeHtml(item.key)}</code>
        <span style="color:${colors[item.status] || 'var(--muted)'};overflow-wrap:anywhere;min-width:0">${escapeHtml(labels[item.status] || item.status)} · ${escapeHtml(item.reason || '')}</span>
        <span style="color:var(--muted);text-align:right;white-space:nowrap">${item.latency_ms == null ? '—' : item.latency_ms + 'ms'}</span>
      </div>`).join('') || '<div style="padding:.5rem;color:var(--muted)">Sin resultados</div>';
  } catch (e) {
    sumEl.innerHTML = '';
    listEl.innerHTML = `<div style="padding:.5rem;color:#fb7185">No se pudo comprobar: ${escapeHtml(e.message)}</div>`;
  }
}

// ── BULK UPLOAD ───────────────────────────────────────────────
function handleBulkDrop(e) {
  e.preventDefault();
  document.getElementById('bulk-drop').classList.remove('drag-over');
  handleBulkFiles(e.dataTransfer.files);
}

function handleBulkFiles(files) {
  const list = document.getElementById('bulk-list');
  const arr  = Array.from(files);
  list.innerHTML = arr.map((f, i) => `
    <div class="bulk-item" id="bulk-item-${i}">
      <i class="fas fa-file-arrow-up" style="color:var(--c);font-size:.88rem"></i>
      <span class="bulk-item-name">${f.name}</span>
      <span class="bulk-item-size">${(f.size/1024/1024).toFixed(1)} MB</span>
      <span id="bstatus-${i}" style="font-family:var(--mono);font-size:.63rem;color:var(--muted);white-space:nowrap">Pendiente</span>
      <div id="bbar-wrap-${i}" style="display:none;width:60px;height:4px;background:rgba(255,255,255,.08);border-radius:999px;overflow:hidden;">
        <div id="bbar-${i}" style="height:100%;width:0%;background:linear-gradient(90deg,var(--p),var(--p2));border-radius:999px;transition:width .15s;"></div>
      </div>
    </div>`).join('');
  if (!arr.length) return;
  const prog = document.getElementById('bulk-progress');
  const bar  = document.getElementById('bulk-bar');
  const stat = document.getElementById('bulk-status');
  prog.style.display = 'block';
  bar.style.width = '0%';
  stat.textContent = 'Procesando...';

  // ⚠️ FIX: forEach+async no espera — usar for-of secuencial con Promise
  (async () => {
    for (let i = 0; i < arr.length; i++) {
      const file  = arr[i];
      const match = file.name.match(/^(.+?)_(main|plugin)\.apk$/i);
      const appId = match ? match[1] : null;
      const slot  = match ? match[2] : 'main';
      const bstat    = document.getElementById('bstatus-' + i);
      const bbarWrap = document.getElementById('bbar-wrap-' + i);
      const bbar     = document.getElementById('bbar-' + i);

      if (!appId || !appsData.find(a => a.appId === appId)) {
        bstat.textContent = '⚠️ No encontrada'; bstat.style.color = 'var(--a)';
        bar.style.width = ((i + 1) / arr.length * 100) + '%';
        continue;
      }

      bstat.textContent = '⬆️ 0%'; bstat.style.color = 'var(--c)';
      bbarWrap.style.display = 'block';
      stat.textContent = `Subiendo ${i + 1}/${arr.length}: ${file.name}`;

      await new Promise((resolve) => {
        const fd = new FormData();
        fd.append('apk', file); fd.append('slot', slot);
        const xhr = new XMLHttpRequest();
        xhr.open('POST', `${BACKEND}/api/admin/apps/${appId}/upload`);
        xhr.setRequestHeader(ADMIN_SESSION ? 'x-admin-session' : 'x-admin-key', ADMIN_SESSION || ADMIN_KEY);
        xhr.upload.addEventListener('progress', (e) => {
          if (!e.lengthComputable) return;
          const pct = Math.round(e.loaded / e.total * 100);
          bbar.style.width = pct + '%';
          bstat.textContent = `⬆️ ${pct}%`;
        });
        xhr.addEventListener('load', () => {
          bbar.style.width = '100%';
          if (xhr.status >= 400) {
            bstat.textContent = '❌ Error'; bstat.style.color = '#ff6b6b';
          } else {
            bstat.textContent = '✅ OK'; bstat.style.color = 'var(--g)';
          }
          bar.style.width = ((i + 1) / arr.length * 100) + '%';
          resolve();
        });
        xhr.addEventListener('error', () => {
          bstat.textContent = '❌ Red'; bstat.style.color = '#ff6b6b';
          bar.style.width = ((i + 1) / arr.length * 100) + '%';
          resolve();
        });
        xhr.send(fd);
      });
    }
    stat.textContent = '✅ Proceso completado';
    refreshApps();
  })();
}

// ── TOAST ─────────────────────────────────────────────────────
function toast(m) {
  const t = document.getElementById('toast');
  t.textContent = m; t.classList.add('show');
  setTimeout(() => t.classList.remove('show'), 3500);
}

// ── REAL-TIME AUTO-REFRESH ────────────────────────────────────
// Actualiza el panel automáticamente cada 30s si hay pestaña activa.
// También detecta cambios en GitHub Actions runs para notificar.
(function initRealTimeRefresh() {
  let lastRuns = {};
  let refreshTimer = null;

  // Guardar estado de runs para detectar cambios
  async function snapshotRuns() {
    try {
      const res = await fetch(`${BACKEND}/api/admin/github/runs`, { headers: { 'x-admin-session': ADMIN_SESSION || ADMIN_KEY } });
      if (!res.ok) return;
      const { runs } = await res.json();
      const snapshot = {};
      for (const [k, v] of Object.entries(runs)) {
        snapshot[k] = v ? `${v.status}/${v.conclusion}` : 'none';
      }
      return snapshot;
    } catch { return null; }
  }

  // Detectar cambios y notificar
  async function checkForChanges() {
    if (!ADMIN_KEY) return;
    const newRuns = await snapshotRuns();
    if (!newRuns || !lastRuns) { lastRuns = newRuns || {}; return; }

    for (const [wf, status] of Object.entries(newRuns)) {
      if (lastRuns[wf] && lastRuns[wf] !== status) {
        const name = wfName(wf);
        if (status.includes('success')) {
          toast(`✅ ${name} completado exitosamente`);
        } else if (status.includes('failure')) {
          toast(`❌ ${name} falló — revisá el log`);
        } else if (status.includes('in_progress')) {
          toast(`⏳ ${name} en ejecución...`);
        }
      }
    }
    lastRuns = newRuns;
  }

  // Auto-refresh cada 30s
  function startAutoRefresh() {
    if (refreshTimer) clearInterval(refreshTimer);
    refreshTimer = setInterval(() => {
      if (document.hidden) return; // No refrescar si la pestaña está oculta
      if (!ADMIN_KEY) return;
      checkForChanges();
    }, 30000);
  }

  // Iniciar cuando se hace login
  document.addEventListener('DOMContentLoaded', () => {
    const observer = new MutationObserver(() => {
      const adminWrap = document.getElementById('admin-wrap');
      if (adminWrap && adminWrap.style.display !== 'none' && ADMIN_KEY) {
        startAutoRefresh();
        snapshotRuns().then(s => { lastRuns = s || {}; });
      }
    });
    observer.observe(document.body, { attributes: true, subtree: true, attributeFilter: ['style'] });
  });
})();

// ── REMOTE CONFIG PANEL — fuera del IIFE para que HTML/switchTab puedan
  // invocar load/save/reset (antes eran privadas -> ReferenceError).
  var _cfgData = null;

  function loadAdminConfig() {
    var status = document.getElementById('cfg-status');
    if (status) status.textContent = 'Cargando...';
    fetch(BACKEND + '/api/admin/config', {
      headers: { 'X-Admin-Session': ADMIN_SESSION }
    }).then(function(r) { return r.json(); }).then(function(d) {
      if (d.ok && d.config) {
        _cfgData = d.config;
        var editor = document.getElementById('cfg-editor');
        if (editor) editor.value = JSON.stringify(d.config, null, 2);
        var verEl = document.getElementById('cfg-version');
        var updEl = document.getElementById('cfg-updated');
        if (verEl) verEl.textContent = d.config.version || '—';
        if (updEl) updEl.textContent = d.config.updated ? new Date(d.config.updated).toLocaleString('es-GT') : '—';
        if (status) status.textContent = 'Cargado';
      } else {
        if (status) status.textContent = 'Error: ' + (d.error || 'unknown');
      }
    }).catch(function(e) {
      if (status) status.textContent = 'Error: ' + e.message;
    });
  }

  function saveAdminConfig() {
    var editor = document.getElementById('cfg-editor');
    var status = document.getElementById('cfg-status');
    if (!editor || !editor.value.trim()) return;
    var parsed;
    try { parsed = JSON.parse(editor.value); } catch (e) {
      if (status) status.textContent = 'JSON inválido: ' + e.message;
      return;
    }
    if (status) status.textContent = 'Guardando...';
    fetch(BACKEND + '/api/admin/config', {
      method: 'PATCH',
      headers: {
        'Content-Type': 'application/json',
        'X-Admin-Session': ADMIN_SESSION
      },
      body: JSON.stringify({ config: parsed })
    }).then(function(r) { return r.json(); }).then(function(d) {
      if (d.ok) {
        if (status) status.textContent = 'Guardado (v' + d.version + ')';
        loadAdminConfig();
        toast('Config actualizada v' + d.version);
      } else {
        if (status) status.textContent = 'Error: ' + (d.error || 'unknown');
      }
    }).catch(function(e) {
      if (status) status.textContent = 'Error: ' + e.message;
    });
  }

  function resetAdminConfig() {
    if (!confirm('¿Restaurar la config por defecto? Se perderán todos los cambios.')) return;
    var status = document.getElementById('cfg-status');
    if (status) status.textContent = 'Restaurando...';
    fetch(BACKEND + '/api/admin/config', {
      method: 'PATCH',
      headers: {
        'Content-Type': 'application/json',
        'X-Admin-Session': ADMIN_SESSION
      },
      body: JSON.stringify({ config: {} })
    }).then(function(r) { return r.json(); }).then(function(d) {
      if (d.ok) {
        if (status) status.textContent = 'Restaurado';
        loadAdminConfig();
        toast('Config restaurada a defaults');
      } else {
        if (status) status.textContent = 'Error: ' + (d.error || 'unknown');
      }
    }).catch(function(e) {
      if (status) status.textContent = 'Error: ' + e.message;
    });
  }
// ═══════════════════════════════════════════════════════════
// MONITOREO Y SIMULACROS DE SISMO (admin-hub)
// ═══════════════════════════════════════════════════════════

let _quakeDevices = [];

async function loadQuakeDevices() {
  const listEl = document.getElementById('quake-devices-list');
  const summaryEl = document.getElementById('quake-devices-summary');
  const targetSel = document.getElementById('quake-sim-target');
  if (!listEl) return;
  listEl.innerHTML = '<div style="color:var(--muted);font-size:.78rem;text-align:center;padding:1rem">Cargando dispositivos...</div>';
  try {
    const res = await fetch(BACKEND + '/api/admin/quake-devices', { headers: adminHeaders() });
    const data = await res.json();
    if (!data.ok) throw new Error(data.error || 'Error');
    _quakeDevices = data.devices || [];
    renderQuakeDevices(_quakeDevices);
    if (summaryEl) summaryEl.textContent = _quakeDevices.length + ' dispositivo(s) registrado(s)';
    // Update target selector
    if (targetSel) {
      targetSel.innerHTML = '<option value="all">Todos los dispositivos (' + _quakeDevices.length + ')</option>';
      _quakeDevices.forEach(function(d, i) {
        const label = (d.city || 'Sin ciudad') + ' · v' + (d.app_version || '?') + ' · ' + (d.platform || 'android');
        const opt = document.createElement('option');
        opt.value = d.token;
        opt.textContent = label;
        targetSel.appendChild(opt);
      });
    }
  } catch (e) {
    listEl.innerHTML = '<div style="color:#ff6b6b;font-size:.78rem;text-align:center;padding:1rem">Error: ' + e.message + '</div>';
    if (summaryEl) summaryEl.textContent = 'Error cargando dispositivos';
  }
}

function renderQuakeDevices(devices) {
  const listEl = document.getElementById('quake-devices-list');
  if (!listEl) return;
  if (devices.length === 0) {
    listEl.innerHTML = '<div style="color:var(--muted);font-size:.78rem;text-align:center;padding:1rem">No hay dispositivos registrados</div>';
    return;
  }
  let html = '';
  devices.forEach(function(d) {
    const city = d.city || 'Sin ubicación';
    const country = d.country || '';
    const ver = d.app_version || '?';
    const plat = d.platform || 'android';
    const updated = d.updated_at ? new Date(d.updated_at).toLocaleString('es') : '—';
    const coords = (d.lat && d.lon) ? d.lat.toFixed(2) + ', ' + d.lon.toFixed(2) : 'Sin coords';
    html += '<div style="display:flex;align-items:center;gap:.75rem;padding:.6rem .75rem;border-bottom:1px solid var(--border);font-size:.78rem">';
    html += '<div style="width:36px;height:36px;border-radius:10px;background:rgba(255,107,107,.12);display:flex;align-items:center;justify-content:center;flex-shrink:0"><i class="fas fa-mobile-screen" style="color:#ff6b6b"></i></div>';
    html += '<div style="flex:1;min-width:0">';
    html += '<div style="font-weight:600;color:var(--text)">' + city + (country ? ', ' + country : '') + '</div>';
    html += '<div style="font-size:.68rem;color:var(--muted);font-family:var(--mono)">' + coords + ' · v' + ver + ' · ' + plat + '</div>';
    html += '<div style="font-size:.65rem;color:var(--muted)">Actualizado: ' + updated + '</div>';
    html += '</div>';
    html += '<button class="blog-btn-sec" style="padding:.3rem .6rem;font-size:.68rem" onclick="sendQuakeSimSingle(\'' + d.token + '\')"><i class="fas fa-bolt"></i> Test</button>';
    html += '</div>';
  });
  listEl.innerHTML = html;
}

async function sendQuakeSim() {
  const mag = parseFloat(document.getElementById('quake-sim-mag').value) || 5.5;
  const dist = parseFloat(document.getElementById('quake-sim-dist').value) || 45;
  const dir = document.getElementById('quake-sim-dir').value;
  const place = document.getElementById('quake-sim-place').value || 'Simulacro - CodeHub';
  const target = document.getElementById('quake-sim-target').value;
  const alertType = document.getElementById('quake-sim-type') ? document.getElementById('quake-sim-type').value : 'earthquake';
  const isSim = !(document.getElementById('quake-sim-mode') && document.getElementById('quake-sim-mode').value === 'real');
  const btn = document.getElementById('quake-sim-send-btn');
  const resultEl = document.getElementById('quake-sim-result');

  btn.disabled = true;
  btn.innerHTML = '<i class="fas fa-spinner fa-spin"></i> Enviando...';
  resultEl.textContent = '';

  try {
    let res, data;
    if (target === 'all') {
      res = await fetch(BACKEND + '/api/admin/quake-test', {
        method: 'POST',
        headers: adminHeaders(),
        body: JSON.stringify({ magnitude: mag, distance: dist, direction: dir, place: place, simulate: isSim, alertType: alertType })
      });
      data = await res.json();
      if (data.ok) {
        resultEl.innerHTML = '<span style="color:var(--g)">✓ Enviado a ' + data.sent + ' dispositivo(s)</span>' + (data.failed > 0 ? ' · ' + data.failed + ' fallaron' : '');
        addToQuakeHistory(mag, dist, dir, place, !isSim, data.sent);
      } else {
        resultEl.innerHTML = '<span style="color:#ff6b6b">Error: ' + (data.error || 'desconocido') + '</span>';
      }
    } else {
      res = await fetch(BACKEND + '/api/admin/quake-test-single', {
        method: 'POST',
        headers: adminHeaders(),
        body: JSON.stringify({ token: target, magnitude: mag, distance: dist, direction: dir, place: place, simulate: isSim, alertType: alertType })
      });
      data = await res.json();
      if (data.ok) {
        resultEl.innerHTML = '<span style="color:var(--g)">✓ Enviado correctamente</span>';
        addToQuakeHistory(mag, dist, dir, place, !isSim, 1);
      } else {
        resultEl.innerHTML = '<span style="color:#ff6b6b">Error: ' + (data.reason || data.error || 'desconocido') + '</span>';
      }
    }
  } catch (e) {
    resultEl.innerHTML = '<span style="color:#ff6b6b">Error de red: ' + e.message + '</span>';
  }
  btn.disabled = false;
  btn.innerHTML = '<i class="fas fa-bolt"></i> Enviar simulacro';
}

async function sendQuakeSimSingle(token) {
  const mag = parseFloat(document.getElementById('quake-sim-mag').value) || 5.5;
  const dist = parseFloat(document.getElementById('quake-sim-dist').value) || 45;
  const dir = document.getElementById('quake-sim-dir').value;
  const place = document.getElementById('quake-sim-place').value || 'Simulacro - CodeHub';
  const alertType = document.getElementById('quake-sim-type') ? document.getElementById('quake-sim-type').value : 'earthquake';
  const isSim = !(document.getElementById('quake-sim-mode') && document.getElementById('quake-sim-mode').value === 'real');
  const btn = document.getElementById('quake-sim-send-btn');
  const resultEl = document.getElementById('quake-sim-result');

  try {
    const res = await fetch(BACKEND + '/api/admin/quake-test-single', {
      method: 'POST',
      headers: adminHeaders(),
      body: JSON.stringify({ token: token, magnitude: mag, distance: dist, direction: dir, place: place, simulate: isSim, alertType: alertType })
    });
    const data = await res.json();
    const resultEl = document.getElementById('quake-sim-result');
    if (data.ok) {
      if (resultEl) resultEl.innerHTML = '<span style="color:var(--g)">✓ Enviado al dispositivo</span>';
      addToQuakeHistory(mag, dist, dir, place, !isSim, 1);
    } else {
      if (resultEl) resultEl.innerHTML = '<span style="color:#ff6b6b">Error: ' + (data.reason || data.error || 'desconocido') + '</span>';
    }
  } catch (e) {
    const resultEl = document.getElementById('quake-sim-result');
    if (resultEl) resultEl.innerHTML = '<span style="color:#ff6b6b">Error: ' + e.message + '</span>';
  }
}

function previewQuakeSim() {
  const mag = parseFloat(document.getElementById('quake-sim-mag').value) || 5.5;
  const dist = parseFloat(document.getElementById('quake-sim-dist').value) || 45;
  const dir = document.getElementById('quake-sim-dir').value;
  const place = document.getElementById('quake-sim-place').value || 'Simulacro - CodeHub';
  const alertType = document.getElementById('quake-sim-type') ? document.getElementById('quake-sim-type').value : 'earthquake';
  const isSim = !(document.getElementById('quake-sim-mode') && document.getElementById('quake-sim-mode').value === 'real');
  const btn = document.getElementById('quake-sim-send-btn');
  const resultEl = document.getElementById('quake-sim-result');
  // Show a preview overlay in the browser
  let overlay = document.getElementById('quake-preview-overlay');
  if (!overlay) {
    overlay = document.createElement('div');
    overlay.id = 'quake-preview-overlay';
    overlay.style.cssText = 'position:fixed;inset:0;z-index:99999;background:#0a0a14;display:flex;flex-direction:column;align-items:center;justify-content:center;padding:2rem;font-family:system-ui,sans-serif;color:#f2f5fa';
    document.body.appendChild(overlay);
  }
  overlay.innerHTML = '<div style="text-align:center;max-width:400px">' +
    '<div style="font-size:3rem;margin-bottom:1rem">⚠️</div>' +
    '<div style="font-size:1.5rem;font-weight:800;color:#ff6b6b;margin-bottom:.5rem">' + (!isSim ? 'ALERTA DE SISMO' : '🧪 SIMULACRO DE SISMO') + '</div>' +
    '<div style="font-size:4rem;font-weight:800;font-family:monospace;color:#ff6b6b;margin:1rem 0">M ' + mag.toFixed(1) + '</div>' +
    '<div style="font-size:1.1rem;margin-bottom:.25rem">a ' + Math.round(dist) + ' km ' + dir + ' de tu ubicación</div>' +
    '<div style="font-size:.85rem;color:#8b93a7;margin-bottom:1.5rem">' + place + '</div>' +
    (!isSim ? '' : '<div style="background:rgba(255,215,0,.1);border:1px solid rgba(255,215,0,.3);border-radius:12px;padding:.75rem;margin-bottom:1.5rem;color:#ffd700;font-weight:700">⚠️ SIMULACRO — Esto es una prueba. No hay sismo real.</div>') +
    '<div style="background:#14142a;border:1px solid #1a1a2e;border-radius:12px;padding:1rem;margin-bottom:1rem;text-align:left">' +
    '<div style="font-weight:700;margin-bottom:.5rem">Qué hacer ahora:</div>' +
    '<div style="margin-bottom:.4rem">1. <b>AGÁCHATE</b> — Ponte de rodillas</div>' +
    '<div style="margin-bottom:.4rem">2. <b>CÚBRETE</b> — Protege cabeza y cuello</div>' +
    '<div>3. <b>AGÁRRATE</b> — Sujétate firmemente</div>' +
    '</div>' +
    '<button onclick="document.getElementById(\'quake-preview-overlay\').remove()" style="padding:.75rem 2rem;background:#ff6b6b;border:none;border-radius:12px;color:#fff;font-size:1rem;font-weight:700;cursor:pointer">Cerrar vista previa</button>' +
    '</div>';
  overlay.style.display = 'flex';
}

function addToQuakeHistory(mag, dist, dir, place, isReal, count) {
  const listEl = document.getElementById('quake-history-list');
  if (!listEl) return;
  const now = new Date().toLocaleString('es');
  const entry = document.createElement('div');
  entry.style.cssText = 'display:flex;align-items:center;gap:.75rem;padding:.5rem .75rem;border-bottom:1px solid var(--border);font-size:.75rem';
  entry.innerHTML = '<div style="width:32px;height:32px;border-radius:8px;background:' + (isReal ? 'rgba(255,107,107,.15)' : 'rgba(255,215,0,.15)') + ';display:flex;align-items:center;justify-content:center;flex-shrink:0"><i class="fas ' + (isReal ? 'fa-triangle-exclamation' : 'fa-flask') + '" style="color:' + (isReal ? '#ff6b6b' : '#ffd700') + '"></i></div>' +
    '<div style="flex:1;min-width:0">' +
    '<div style="font-weight:600">' + (isReal ? 'Alerta real' : 'Simulacro') + ' M' + mag.toFixed(1) + ' · ' + Math.round(dist) + 'km ' + dir + '</div>' +
    '<div style="font-size:.65rem;color:var(--muted)">' + place + ' · ' + count + ' dispositivo(s) · ' + now + '</div>' +
    '</div>';
  if (listEl.firstChild && listEl.firstChild.textContent.includes('Sin alertas')) listEl.innerHTML = '';
  listEl.insertBefore(entry, listEl.firstChild);
}

function exportQuakeDevices() {
  if (_quakeDevices.length === 0) { alert('No hay dispositivos para exportar'); return; }
  const csv = 'Ciudad,País,Coords,Versión,Plataforma,Actualizado\n' +
    _quakeDevices.map(function(d) {
      return (d.city||'') + ',' + (d.country||'') + ',' + (d.lat||'') + ',' + (d.lon||'') + ',' + (d.app_version||'') + ',' + (d.platform||'') + ',' + (d.updated_at||'');
    }).join('\n');
  const blob = new Blob([csv], { type: 'text/csv' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url; a.download = 'quake-devices.csv'; a.click();
  URL.revokeObjectURL(url);
}

// Auto-load devices when quake tab is activated
const _origSwitchTab = (typeof switchTab === 'function') ? switchTab : null;
if (_origSwitchTab) {
  // Wrap to auto-load quake devices
  const _wrappedSwitchTab = function(tab, btn) {
    _origSwitchTab(tab, btn);
    if (tab === 'quake') setTimeout(loadQuakeDevices, 100);
  };
  // Replace globally
  window.switchTab = _wrappedSwitchTab;
}

// ── CODESU / STORE — espejo del catálogo curado de la app ─────
// Mismo conjunto de herramientas que NativeStoreActivity.curatedLocalApps().
const CODESU_TOOLS = [
  { id: 'tool-ashellyou',     nombre: 'aShell You',                  version: 'v8.1.1',      badge: 'ADB', repo: 'DP-Hridayan/aShellYou',      icon: '/img/opensource/tool-ashellyou.svg',     desc: 'Terminal ADB local para ejecutar comandos en el dispositivo.' },
  { id: 'tool-shizuku',       nombre: 'Shizuku',                     version: 'latest',      badge: 'ADB', repo: 'RikkaApps/Shizuku',          icon: '/img/opensource/os-shizuku.png',        desc: 'Servicio ADB/Root de referencia; CodeSu incluye su propio CodeService.', cloudId: 'os-shizuku' },
  { id: 'tool-dirtyfrag',     nombre: 'DirtyFrag Root',              version: 'v1.19',       badge: 'ROOT', repo: 'mitschud/DirtyFrag',          icon: '/img/opensource/tool-dirtyfrag.svg',    desc: 'Root temporal Samsung (CVE-2026-43284). Requiere SU manager con libksud.so.' },
  { id: 'tool-ksu-samsung',   nombre: 'KSU para Samsung (recomendado)', version: 'samsung-v2.2', badge: 'ROOT', repo: 'diabl0w/KernelSU',        icon: '/img/opensource/tool-ksu-samsung.svg',  desc: "KernelSU de diabl0w para Samsung: libksud.so requerido por DirtyFrag." },
  { id: 'tool-ghostsam',      nombre: 'GhostSam Root',               version: 'v0.2.4',      badge: 'ROOT', repo: 'snothin/GhostSam',           icon: '/img/opensource/tool-ghostsam.svg',     desc: 'Toolkit de root temporal para Galaxy S22/S26/Z Fold8.' },
  { id: 'tool-kernelsu',      nombre: 'KernelSU',                    version: 'v3.3.2',      badge: 'SU',   repo: 'tiann/KernelSU',             icon: '/img/opensource/tool-kernelsu.svg',     desc: 'SU manager oficial de tiann con libksud.so.' },
  { id: 'tool-kernelsu-next', nombre: 'KernelSU-Next',               version: 'v3.4.2',      badge: 'SU',   repo: 'KernelSU-Next/KernelSU-Next', icon: '/img/opensource/tool-kernelsu-next.svg', desc: 'Variante avanzada de KernelSU con libksud.so.' },
  { id: 'tool-kowsu',         nombre: 'KowSU',                       version: 'canal oficial', badge: 'SU', repo: 'KOWX712/KernelSU',            icon: '/img/opensource/tool-kowsu.svg',       desc: 'Fork de KernelSU; sin APK en Releases, usa t.me/kowsu_build.', channel: 'https://t.me/kowsu_build' },
  { id: 'tool-bakasu',        nombre: 'BakaSU (antes ReSukiSU)',     version: 'v1.0.0',      badge: 'SU',   repo: 'Baka-SU/BakaSU',              icon: '/img/opensource/tool-bakasu.svg',      desc: 'Sucesor de ReSukiSU con libksud.so para DirtyFrag.' },
];

function csuSet(id, text, cls) {
  const el = document.getElementById(id);
  if (!el) return;
  el.textContent = text;
  if (cls) el.className = 'csu-stat-val ' + cls;
}

async function loadCodeSuPanel() {
  const toolsEl = document.getElementById('csu-tools');
  if (!toolsEl) return;
  toolsEl.innerHTML = '<div style="color:var(--muted);font-size:.72rem">Cargando herramientas y estado de nube…</div>';

  const req = (url, admin) => fetch(url, admin ? { headers: adminHeaders() } : undefined)
    .then(r => r.ok ? r.json() : null).catch(() => null);
  const [cloud, preview, health, releases, runs] = await Promise.all([
    req(`${BACKEND}/api/apps`, false),
    req(`${BACKEND}/api/admin/apps/catalog-sync-preview`, true),
    req(`${BACKEND}/api/health`, false),
    req(`${BACKEND}/api/releases`, false),
    req(`${BACKEND}/api/admin/github/runs`, true),
  ]);

  const byId = new Map((cloud?.apps || []).map(a => [a.appId, a]));
  const inCloud = CODESU_TOOLS.filter(t => byId.has(t.cloudId || t.id)).length;
  const seedTotal = preview?.total ?? '—';
  const latestRel = (releases?.releases || [])[0];
  const latestWf = (runs?.runs || [])[0];

  csuSet('csu-render', health?.status === 'ok' ? `ONLINE · v${health.version || '?'}` : 'Sin respuesta',
    health?.status === 'ok' ? 'ok' : 'warn');
  csuSet('csu-vercel', 'wilson360-labs.vercel.app', 'ok');
  csuSet('csu-catalog', `${cloud?.total ?? '—'} apps · seed ${seedTotal}`);
  csuSet('csu-apk', latestRel?.version ? `v${latestRel.version}` : 'Ver Releases GitHub');
  const info = document.getElementById('csu-sync-info');
  if (info) {
    const add = preview?.create?.length ?? 0;
    info.textContent = `En nube: ${inCloud}/${CODESU_TOOLS.length} herramientas · pendientes de sync: ${add}`;
  }

  toolsEl.innerHTML = CODESU_TOOLS.map(t => {
    const app = byId.get(t.cloudId || t.id);
    const badgeCls = t.badge === 'SU' ? 'su' : t.badge === 'ADB' ? 'adb' : '';
    const repoHref = t.channel || `https://github.com/${t.repo}`;
    const repoLabel = t.channel ? '↗ Canal oficial' : '↗ Repo';
    const dlUrl = app?.enlace || '';
    const dlHref = dlUrl && /^https?:\/\//.test(dlUrl) ? dlUrl : `https://github.com/${t.repo}/releases`;
    return `<div class="csu-card">
      <div class="csu-head">
        <img class="csu-icon" src="${escapeHtml(t.icon)}" alt="" loading="lazy">
        <div class="csu-info">
          <div class="csu-name">${escapeHtml(t.nombre)}</div>
          <div class="csu-meta">${escapeHtml(t.version)} · ${escapeHtml(t.repo)}</div>
        </div>
      </div>
      <div class="csu-desc">${escapeHtml(t.desc)}</div>
      <div class="csu-actions">
        <span class="csu-badge ${badgeCls}">${escapeHtml(t.badge)}</span>
        <span class="csu-badge cloud">${app ? '✓ En nube' : 'Solo app'}</span>
        <a class="csu-link" href="${escapeHtml(repoHref)}" target="_blank" rel="noopener">${repoLabel}</a>
        <a class="csu-link dl" href="${escapeHtml(dlHref)}" target="_blank" rel="noopener"><i class="fas fa-download"></i> APK</a>
      </div>
    </div>`;
  }).join('');

  if (latestWf) {
    const wfInfo = document.getElementById('csu-sync-info');
    if (wfInfo) wfInfo.textContent += ` · último CI: ${escapeHtml(latestWf.name || latestWf.workflow_name || 'GitHub Actions')} (${escapeHtml(latestWf.conclusion || latestWf.status || '?')})`;
  }
}
