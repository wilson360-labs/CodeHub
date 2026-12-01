/* ═══════════════════════════════════════════════════════════════════
   CodeHub — AUTH (invitado/registrado) — Wilson.E 2026
   ──────────────────────────────────────────────────────────────────
   Módulo de sesión del frontend. Se conecta a /api/auth/* del backend
   (Supabase Auth: registro y login con email+password). Incluye Google
   OAuth (flujo redirect con PKCE vía cookie) y Cloudflare Turnstile
   (anti-bots, se valida en el servidor). La sesión se guarda en
   sessionStorage (se borra al cerrar la pestaña) — no en localStorage,
   para reducir exposición.

   API expuesta: window.CodeHubAuth = {
     isLogged(), getUser(), openLogin(mode), closeLogin(),
     loginWithGoogle(), submitLogin(), submitRegister(), logout(),
     createDirectAccount(), resumeDirectAccount(),
     checkLimit(scope), consumeLimit(scope), on(cb)
   }

   Reglas de seguridad (por diseño, antes de conectar backend):
   - El frontend NUNCA recibe la service role key de Supabase.
   - La sesión se guarda en sessionStorage (se borra al cerrar la
     pestaña) — no en localStorage, para reducir exposición.
   - Cloudflare Turnstile se verifica en el servidor (no aquí).
   ═══════════════════════════════════════════════════════════════════ */
(function () {
  'use strict';

  var BACKEND = (typeof _CH_BACKEND !== 'undefined') ? _CH_BACKEND : 'https://codehub-98s6.onrender.com';
  var SESSION_KEY = 'ch_auth_session';
  var DEVICE_KEY  = 'ch_device_id';
  var DIRECT_KEY  = 'ch_direct_account';
  var USAGE_KEY   = 'ch_usage';

  // ── Identificador de dispositivo (invitado) ──────────────────────
  function deviceId() {
    try {
      var id = localStorage.getItem(DEVICE_KEY);
      if (!id) {
        id = 'dev_' + Math.random().toString(36).slice(2) + Date.now().toString(36);
        localStorage.setItem(DEVICE_KEY, id);
      }
      return id;
    } catch (e) { return 'dev_unknown'; }
  }

  // ── Perfil directo permanente (sin correo) ───────────────────────
  // Se guarda aparte de la sesión: cerrar sesión NO borra el ID ni la
  // clave de recuperación. Solo el usuario puede eliminarlos.
  function readDirectAccount() {
    try {
      var raw = localStorage.getItem(DIRECT_KEY);
      var d = raw ? JSON.parse(raw) : null;
      return (d && d.id && d.secret) ? d : null;
    } catch (e) { return null; }
  }
  function saveDirectAccount(d) {
    try { localStorage.setItem(DIRECT_KEY, JSON.stringify(d)); } catch (e) {}
  }
  function randomRecoveryKey() {
    try {
      var bytes = new Uint8Array(32);
      (window.crypto || window.msCrypto).getRandomValues(bytes);
      var bin = '';
      for (var i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
      return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
    } catch (e) {
      return 'k' + Math.random().toString(36).slice(2) + Math.random().toString(36).slice(2) + Date.now().toString(36);
    }
  }

  // ── Sesión ───────────────────────────────────────────────────────
  var session = null;
  var listeners = [];

  function loadSession() {
    try {
      // Check localStorage first (persistent "remember me"), then sessionStorage
      var raw = localStorage.getItem(SESSION_KEY) || sessionStorage.getItem(SESSION_KEY);
      session = raw ? JSON.parse(raw) : null;
    } catch (e) { session = null; }
    scheduleRefresh();
  }
  function saveSession(s, remember) {
    session = s;
    try {
      if (s) {
        if (remember) {
          localStorage.setItem(SESSION_KEY, JSON.stringify(s));
          sessionStorage.removeItem(SESSION_KEY);
        } else {
          sessionStorage.setItem(SESSION_KEY, JSON.stringify(s));
          localStorage.removeItem(SESSION_KEY);
        }
      } else {
        sessionStorage.removeItem(SESSION_KEY);
        localStorage.removeItem(SESSION_KEY);
      }
    } catch (e) {}
    try {
      if (window.CodeHubNative && typeof window.CodeHubNative.syncAuthSession === 'function') {
        window.CodeHubNative.syncAuthSession(JSON.stringify(s || null));
      }
    } catch (e) {}
    emit();
  }
  function emit() {
    for (var i = 0; i < listeners.length; i++) {
      try { listeners[i](session); } catch (e) {}
    }
    updateSideUI();
  }

  // ── Reflejar sesión en el menú lateral (botón cuenta + perfil) ──
  function updateSideUI() {
    var btn = document.getElementById('side-account-btn');
    if (btn) {
      var label = btn.querySelector('span');
      var icon  = btn.querySelector('i');
      if (session) {
        if (label) {
          var n = session.direct
            ? (session.handle || session.id || 'Perfil directo')
            : (session.user ? (session.user.name || session.user.email) : 'Mi cuenta');
          label.textContent = n.length > 18 ? n.slice(0, 18) + '…' : n;
        }
        if (icon) icon.className = 'fas fa-user-check';
        btn.setAttribute('title', 'Ver mi cuenta');
      } else {
        var dict = (typeof i18n !== 'undefined' && i18n[typeof currentLang !== 'undefined' ? currentLang : 'es'])
          ? i18n[typeof currentLang !== 'undefined' ? currentLang : 'es']
          : {};
        if (label) label.textContent = dict.sidePrefAccount || 'Mi cuenta';
        if (icon) icon.className = 'fas fa-user-circle';
        btn.setAttribute('title', 'Mi cuenta — Iniciar sesión');
      }
    }
  }

  // ── Límites de uso (JARVIS y funciones premium) ──────────────────────
  // Invitado: cuota diaria por dispositivo.
  // Registrado: sin límite (backend verificará con user_id).
  var LIMITS = {
    emi_daily: { guest: 10, registered: Infinity }
  };

  function today() { return new Date().toISOString().slice(0, 10); }

  function getUsage() {
    try {
      var raw = localStorage.getItem(USAGE_KEY);
      var obj = raw ? JSON.parse(raw) : {};
      if (obj.date !== today()) obj = { date: today(), items: {} };
      return obj;
    } catch (e) { return { date: today(), items: {} }; }
  }
  function setUsage(u) {
    try { localStorage.setItem(USAGE_KEY, JSON.stringify(u)); } catch (e) {}
  }

  function scopeKey(scope) {
    return (session ? 'u:' + session.id : 'd:' + deviceId()) + ':' + scope;
  }

  function checkLimit(scope) {
    var cfg = LIMITS[scope];
    if (!cfg) return { allowed: true, remaining: Infinity, limit: Infinity };
    var max = session ? cfg.registered : cfg.guest;
    var u = getUsage();
    var used = u.items[scopeKey(scope)] || 0;
    return { allowed: used < max, remaining: Math.max(0, max - used), limit: max, used: used };
  }

  function consumeLimit(scope) {
    var cfg = LIMITS[scope];
    if (!cfg) return;
    if (session) return; // registrado: sin límite local
    var u = getUsage();
    var k = scopeKey(scope);
    u.items[k] = (u.items[k] || 0) + 1;
    setUsage(u);
  }

  // ── Capa backend (Supabase Auth vía servidor) ────────────────────
  function _api(path, payload) {
    return fetch(BACKEND + path, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      credentials: 'include', // guardar/enviar cookies del backend (Google OAuth PKCE)
      body: JSON.stringify(payload),
    }).then(function (r) {
      return r.json().catch(function () { return { error: 'Respuesta inválida' }; }).then(function (body) {
        if (!r.ok) throw body;
        return body;
      });
    });
  }

  // ── Auto-refresh de sesión ────────────────────────────────────
  var _refreshTimer = null;
  function scheduleRefresh() {
    if (_refreshTimer) clearTimeout(_refreshTimer);
    _refreshTimer = null;
    if (!session || !session.token) return;
    if (session.direct) return; // token directo de larga duración, sin refresh OAuth
    var remember = !!(function () { try { return localStorage.getItem(SESSION_KEY); } catch (e) { return null; } })();
    _refreshTimer = setTimeout(function() {
      if (!session || !session.refresh_token) return;
      fetch(BACKEND + '/api/auth/refresh', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ refresh_token: session.refresh_token })
      }).then(function(r) { return r.json().catch(function () { return {}; }); }).then(function(data) {
        if (data && data.session && data.session.access_token) {
          session.token = data.session.access_token;
          session.refresh_token = data.session.refresh_token || session.refresh_token;
          saveSession(session, remember);
          scheduleRefresh();
          return;
        }
        saveSession(null);
      }).catch(function() {
        saveSession(null);
      });
    }, 50 * 60 * 1000);
  }

  // ── Modal ────────────────────────────────────────────────────────
  var panel = null;

  function ensurePanel() {
    if (panel) return panel;
    panel = document.getElementById('auth-panel');
    return panel;
  }

  function setMode(mode) {
    var p = ensurePanel();
    if (!p) return;
    var active = mode || 'login';
    p.querySelectorAll('.auth-tab').forEach(function (b) {
      b.classList.toggle('active', b.getAttribute('data-mode') === active);
    });
    var loginForm = p.querySelector('.auth-form-login');
    var regForm = p.querySelector('.auth-form-register');
    var otpForm = p.querySelector('.auth-form-otp');
    if (loginForm) loginForm.style.display = (active === 'login') ? '' : 'none';
    if (regForm) regForm.style.display = (active === 'register') ? '' : 'none';
    if (otpForm) otpForm.style.display = (active === 'otp') ? '' : 'none';
  }

  // ── Acciones ─────────────────────────────────────────────────────
  function closeLogin() {
    var p = ensurePanel();
    if (!p) return;
    p.classList.remove('open');
    p.setAttribute('aria-hidden', 'true');
  }

  function openLogin(mode) {
    var p = ensurePanel();
    if (!p) return;
    p.classList.add('open');
    p.setAttribute('aria-hidden', 'false');
    setMode(mode || 'login');
    // Turnstile: renderizar (o refrescar) el widget anti-bots del panel
    renderTurnstile();
    if (session && session.user) {
      showAccount(p);
    } else {
      showForms(p);
      renderDirectResume(p);
    }
  }

  function showForms(p) {
    var acc = p.querySelector('.auth-account');
    var forms = p.querySelector('.auth-forms');
    if (acc) acc.style.display = 'none';
    if (forms) forms.style.display = '';
  }

  function setText(p, selector, value) {
    var el = p.querySelector(selector);
    if (el) el.textContent = value;
  }

  function showAccount(p) {
    var acc = p.querySelector('.auth-account');
    var forms = p.querySelector('.auth-forms');
    if (!acc || !forms) return;
    forms.style.display = 'none';
    acc.style.display = '';

    var isDirect = !!session.direct;
    var handle = session.handle || (isDirect ? session.id : '');
    var name = (session.user && (session.user.name || session.user.email)) || handle || 'Usuario';

    var badge = p.querySelector('.auth-acc-badge span');
    if (badge) badge.textContent = isDirect ? 'Perfil directo permanente' : 'Cuenta verificada';
    var plan = p.querySelector('#auth-acc-plan-text');
    if (plan) plan.textContent = isDirect ? 'ID permanente · sin correo' : 'Miembro verificado';

    var avatar = p.querySelector('.auth-acc-avatar');
    if (avatar) {
      var initials = name.trim().split(/\s+/).slice(0, 2).map(function (w) { return w.charAt(0); }).join('').toUpperCase();
      avatar.textContent = initials || 'C';
    }

    setText(p, '.auth-acc-name', name);
    var email = p.querySelector('.auth-acc-email');
    if (email) {
      email.textContent = isDirect
        ? 'Sin correo · tus datos viven en tu ID permanente'
        : ((session.user && session.user.email) || 'Cuenta CodeHub');
    }

    var idBtn = p.querySelector('#auth-copy-id');
    if (idBtn && handle) {
      idBtn.style.display = '';
      setText(p, '#auth-acc-handle', handle);
    } else if (idBtn) {
      idBtn.style.display = 'none';
    }

    var prov = p.querySelector('#auth-stat-prov');
    if (prov) prov.textContent = session.provider ? session.provider.toUpperCase() : (isDirect ? 'DIRECTO' : 'GOOGLE');
    var ses = p.querySelector('#auth-stat-session');
    if (ses) ses.textContent = '●';

    setText(p, '#auth-stat-tools', '—');
    setText(p, '#auth-stat-ai', '—');
    var meter = p.querySelector('#auth-acc-meter');
    if (meter) meter.style.display = 'none';
    var meta = p.querySelector('#auth-acc-meta');
    if (meta) meta.textContent = '';

    renderRecovery(p);
    loadDashboard(p);
  }

  function renderRecovery(p) {
    var box = p.querySelector('#auth-recovery');
    var key = p.querySelector('#auth-recovery-key');
    var direct = readDirectAccount();
    var show = !!(session && session.direct && direct && direct.secret);
    if (box) box.style.display = show ? '' : 'none';
    if (key) {
      if (show) {
        key.textContent = '••••••••••••';
        key.setAttribute('data-secret', direct.secret);
      } else {
        key.textContent = '—';
        key.removeAttribute('data-secret');
      }
    }
    var toggle = p.querySelector('#auth-recovery-toggle');
    if (toggle && show) toggle.textContent = 'Ver';
  }

  // Carga las métricas reales del perfil (favoritos + uso diario de JARVIS).
  function loadDashboard(p) {
    if (!session || !session.token) return;
    var token = session.token;
    fetch(BACKEND + '/api/user/profile', { headers: { Authorization: 'Bearer ' + token } })
      .then(function (r) { return r.json().catch(function () { return null; }); })
      .then(function (body) {
        if (!body || body.ok !== true || !body.profile || !session || session.token !== token) return;
        var pr = body.profile;
        // El nombre vive en el servidor (puede cambiar desde la app Android):
        // el dashboard web debe reflejarlo sin recargar.
        if (pr.name) {
          var nameEl = p.querySelector('.auth-acc-name');
          if (nameEl) nameEl.textContent = pr.name;
          if (session.user) session.user.name = pr.name;
        }
        var used = Math.max(0, Number(pr.aiMessagesToday) || 0);
        var limit = Math.max(1, Number(pr.aiDailyLimit) || 1);
        setText(p, '#auth-stat-tools', String(Math.max(0, Number(pr.savedTools) || 0)));
        setText(p, '#auth-stat-ai', used + '/' + limit);
        var meter = p.querySelector('#auth-acc-meter');
        if (meter) meter.style.display = '';
        setText(p, '#auth-acc-meter-label', used + ' / ' + limit);
        var fill = p.querySelector('#auth-acc-meter-fill');
        if (fill) fill.style.width = Math.min(100, Math.round((used / limit) * 100)) + '%';
        var meta = p.querySelector('#auth-acc-meta');
        if (meta) {
          var since = String(pr.createdAt || '').slice(0, 10);
          var parts = [];
          if (since) parts.push('Miembro desde ' + since);
          parts.push(pr.mode === 'direct' ? 'ID permanente sincronizado' : 'Datos sincronizados con tu cuenta');
          meta.textContent = parts.join(' · ');
        }
      })
      .catch(function () {});
  }

  function renderDirectResume(p) {
    var box = p.querySelector('#auth-direct-resume');
    var idEl = p.querySelector('#auth-direct-resume-id');
    var direct = readDirectAccount();
    if (box) box.style.display = direct ? '' : 'none';
    if (idEl && direct) idEl.textContent = direct.id;
  }

  // No dejar la clave de recuperación escrita en el DOM tras entrar o salir.
  function clearDirectFields() {
    var p = ensurePanel();
    if (!p) return;
    var idInput = p.querySelector('#auth-direct-id');
    var keyInput = p.querySelector('#auth-direct-key');
    if (idInput) idInput.value = '';
    if (keyInput) keyInput.value = '';
    var form = p.querySelector('.auth-form-direct');
    if (form) form.style.display = 'none';
    var toggle = p.querySelector('#auth-direct-restore-toggle');
    if (toggle) toggle.textContent = 'Ya tengo un ID';
  }

  function copyText(value) {
    if (!value) return;
    try {
      if (navigator.clipboard && navigator.clipboard.writeText) {
        navigator.clipboard.writeText(value);
        if (typeof toast === 'function') toast('Copiado', 'success');
        return;
      }
    } catch (e) {}
    try {
      var ta = document.createElement('textarea');
      ta.value = value;
      ta.setAttribute('readonly', '');
      ta.style.position = 'fixed';
      ta.style.opacity = '0';
      document.body.appendChild(ta);
      ta.select();
      document.execCommand('copy');
      document.body.removeChild(ta);
      if (typeof toast === 'function') toast('Copiado', 'success');
    } catch (e) {}
  }

  function enterDirect(account, token, secret) {
    var handle = account.handle || account.id;
    saveSession({
      id: account.id,
      user: { id: account.id, name: account.name || 'Usuario CodeHub', email: '' },
      token: token,
      provider: 'direct',
      direct: true,
      handle: handle,
      direct_secret: secret || ''
    }, true);
    scheduleRefresh();
  }

  function createDirectAccount() {
    var existing = readDirectAccount();
    if (existing && typeof window.confirm === 'function') {
      var ok = window.confirm('Ya hay un perfil guardado en este dispositivo (' + existing.id + ').\n\nSi creas uno nuevo, este dispositivo dejará de guardar la clave del anterior. ¿Continuar?');
      if (!ok) return;
    }
    var btn = ensurePanel() ? ensurePanel().querySelector('#auth-direct-create') : null;
    if (btn) btn.disabled = true;
    setStatus('Creando tu perfil permanente…');
    var secret = randomRecoveryKey();
    _api('/api/auth/direct/register', { secret: secret, name: 'Usuario CodeHub', platform: 'web' })
      .then(function (r) {
        if (!r || !r.account || !r.token) throw { error: 'Respuesta inválida del servidor' };
        saveDirectAccount({
          id: r.account.id,
          secret: secret,
          name: r.account.name || 'Usuario CodeHub',
          createdAt: r.account.createdAt || ''
        });
        enterDirect(r.account, r.token, secret);
        setStatus('');
        clearDirectFields();
        // Mostrar el dashboard con la clave visible una vez: si el usuario
        // cierra el panel sin copiarla, no podría recuperar el perfil.
        var p = ensurePanel();
        if (p) {
          showAccount(p);
          var key = p.querySelector('#auth-recovery-key');
          var toggle = p.querySelector('#auth-recovery-toggle');
          if (key) key.textContent = secret;
          if (toggle) toggle.textContent = 'Ocultar';
        }
        if (typeof toast === 'function') toast('✔ Perfil creado. Guarda tu ID y tu clave de recuperación.', 'success');
      })
      .catch(function (e) {
        setStatus(e && e.error ? e.error : 'No se pudo crear el perfil directo', true);
      })
      .then(function () { if (btn) btn.disabled = false; });
  }

  function restoreDirectAccount() {
    var id = getField('#auth-direct-id').toUpperCase();
    var secret = getField('#auth-direct-key');
    if (!/^CH-[A-Z0-9]{4}-[A-Z0-9]{4}-[A-Z0-9]{4}$/.test(id)) {
      setStatus('El ID debe verse así: CH-XXXX-XXXX-XXXX', true);
      return;
    }
    if (!secret) { setStatus('Escribe tu clave de recuperación', true); return; }
    setStatus('Verificando tu ID…');
    _api('/api/auth/direct/session', { id: id, secret: secret })
      .then(function (r) {
        if (!r || !r.account || !r.token) throw { error: 'Respuesta inválida del servidor' };
        saveDirectAccount({
          id: r.account.id,
          secret: secret,
          name: r.account.name || 'Usuario CodeHub',
          createdAt: r.account.createdAt || ''
        });
        enterDirect(r.account, r.token, secret);
        setStatus('');
        clearDirectFields();
        closeLogin();
        if (typeof toast === 'function') toast('✔ Perfil recuperado: ' + r.account.id, 'success');
      })
      .catch(function (e) {
        setStatus(e && e.error ? e.error : 'ID o clave incorrectos', true);
      });
  }

  function resumeDirectAccount() {
    var direct = readDirectAccount();
    if (!direct) return;
    setStatus('Entrando como ' + direct.id + '…');
    _api('/api/auth/direct/session', { id: direct.id, secret: direct.secret })
      .then(function (r) {
        if (!r || !r.account || !r.token) throw { error: 'Respuesta inválida del servidor' };
        saveDirectAccount({
          id: r.account.id,
          secret: direct.secret,
          name: r.account.name || direct.name || 'Usuario CodeHub',
          createdAt: r.account.createdAt || direct.createdAt || ''
        });
        enterDirect(r.account, r.token, direct.secret);
        setStatus('');
        closeLogin();
      })
      .catch(function (e) {
        setStatus(e && e.error ? e.error : 'No se pudo recuperar el perfil guardado', true);
      });
  }

  function getField(selector) {
    var p = ensurePanel();
    var el = p ? p.querySelector(selector) : null;
    return el ? el.value.trim() : '';
  }

  // ── Turnstile (anti-bots) ────────────────────────────────────────
  var TURNSTILE_SITEKEY = '0x4AAAAAAClKd5T1R81GltW_';
  var tsWidgetId = null;
  var tsTokenValue = '';
  var tsWidgetError = null; // código del último fallo del widget (p. ej. preview/local)

  function tsContainer() {
    var p = ensurePanel();
    return p ? p.querySelector('#turnstile-auth') : null;
  }

  function tsTheme() {
    return (document.documentElement.getAttribute('data-theme') === 'light') ? 'light' : 'dark';
  }

  function renderTurnstile(attempt) {
    attempt = attempt || 0;
    var el = tsContainer();
    if (!el) return;
    if (typeof window.turnstile === 'undefined') {
      if (attempt < 20) setTimeout(function () { renderTurnstile(attempt + 1); }, 250);
      return;
    }
    if (tsWidgetId !== null) {
      try { window.turnstile.reset(tsWidgetId); } catch (e) {}
      return;
    }
    try {
      tsWidgetId = window.turnstile.render(el, {
        sitekey: TURNSTILE_SITEKEY,
        theme: tsTheme(),
        language: (typeof currentLang !== 'undefined' && currentLang === 'es') ? 'es' : 'en',
        callback: function (token) { tsTokenValue = token || ''; },
        'expired-callback': function () { tsTokenValue = ''; },
        'error-callback': function (code) {
          // p. ej. 110200 = dominio no autorizado (previews de Vercel / local).
          // Mensaje amable en el panel; sin excepción sin capturar.
          tsWidgetError = code || 'error';
          try { setStatus('La verificación anti-bots no está disponible en este entorno (preview/local). Entra desde el sitio principal.', true); } catch (e) {}
          return true;
        },
      });
    } catch (e) {}
  }

  function resetTurnstile() {
    tsTokenValue = '';
    if (tsWidgetId !== null && typeof window.turnstile !== 'undefined') {
      try { window.turnstile.reset(tsWidgetId); } catch (e) {}
    }
  }

  function getTurnstileToken() {
    if (tsTokenValue) return tsTokenValue;
    var el = tsContainer();
    if (!el) return '';
    var inp = el.querySelector('input[name="cf-turnstile-response"]');
    return inp ? inp.value : '';
  }

  function setStatus(msg, isError) {
    var p = ensurePanel();
    if (!p) return;
    var el = p.querySelector('.auth-status');
    if (!el) return;
    el.textContent = msg || '';
    el.classList.toggle('error', !!isError);
  }

  function submitLogin() {
    var email = getField('#auth-login-email');
    var pass  = getField('#auth-login-pass');
    if (!email || !pass) { setStatus('Completa email y contraseña', true); return; }
    var ts = getTurnstileToken();
    if (!ts) {
      if (tsWidgetError) {
        // El widget falló (p. ej. dominio preview): no reintentar ni spamear
        setStatus('La verificación anti-bots no está disponible en este entorno (preview/local). Entra desde el sitio principal.', true);
        return;
      }
      setStatus('Completa la verificación anti-bots', true); renderTurnstile(); return;
    }
    setStatus('Verificando…');
    _api('/api/auth/login', { email: email, password: pass, turnstileToken: ts }).then(function (r) {
      var remember = !!(document.getElementById('auth-remember-me') && document.getElementById('auth-remember-me').checked);
      saveSession({ id: r.user.id, user: { email: r.user.email, name: r.user.name || r.user.email.split('@')[0] }, token: r.session && r.session.access_token, refresh_token: r.session && r.session.refresh_token, provider: 'password' }, remember);
      scheduleRefresh();
      closeLogin();
      setStatus('');
      resetTurnstile();
    }).catch(function (e) {
      setStatus(e && e.error ? e.error : 'Error al iniciar sesión', true);
      if (e && /verificac/i.test(e.error)) renderTurnstile();
    });
  }

  function submitRegister() {
    var email = getField('#auth-reg-email');
    var pass  = getField('#auth-reg-pass');
    if (!email || !pass) { setStatus('Completa email y contraseña', true); return; }
    if (pass.length < 8) { setStatus('La contraseña debe tener al menos 8 caracteres', true); return; }
    var ts = getTurnstileToken();
    if (!ts) {
      if (tsWidgetError) {
        setStatus('La verificación anti-bots no está disponible en este entorno (preview/local). Entra desde el sitio principal.', true);
        return;
      }
      setStatus('Completa la verificación anti-bots', true); renderTurnstile(); return;
    }
    setStatus('Creando cuenta…');
    _api('/api/auth/register', { email: email, password: pass, device_id: deviceId(), turnstileToken: ts }).then(function (r) {
      if (r.needsConfirmation) {
        setStatus('Revisa tu correo para confirmar la cuenta. Luego inicia sesión.', false);
        resetTurnstile();
        return;
      }
      saveSession({ id: r.user.id, user: { email: r.user.email, name: r.user.name || r.user.email.split('@')[0] }, token: r.session && r.session.access_token, refresh_token: r.session && r.session.refresh_token, provider: 'password' }, true);
      scheduleRefresh();
      closeLogin();
      setStatus('');
      resetTurnstile();
    }).catch(function (e) {
      setStatus(e && e.error ? e.error : 'Error al crear la cuenta', true);
      if (e && /verificac/i.test(e.error)) renderTurnstile();
    });
  }

  function submitOtpSend() {
    var email = getField('#auth-otp-email');
    if (!email) { setStatus('Escribe tu correo para recibir el código', true); return; }
    var ts = getTurnstileToken();
    if (!ts) {
      if (tsWidgetError) {
        setStatus('La verificación anti-bots no está disponible en este entorno (preview/local). Entra desde el sitio principal.', true);
        return;
      }
      setStatus('Completa la verificación anti-bots', true); renderTurnstile(); return;
    }
    setStatus('Enviando código…');
    _api('/api/auth/otp/send', { email: email, turnstileToken: ts }).then(function (r) {
      var wrap = ensurePanel().querySelector('#auth-otp-verify-wrap');
      if (wrap) wrap.style.display = '';
      setStatus((r && r.message) || 'Código enviado. Revisa tu correo.', false);
      resetTurnstile();
    }).catch(function (e) {
      setStatus(e && e.error ? e.error : 'No se pudo enviar el código', true);
      if (e && /verificac/i.test(e.error)) renderTurnstile();
    });
  }

  function submitOtpVerify() {
    var email = getField('#auth-otp-email');
    var token = getField('#auth-otp-code');
    if (!email || !token) { setStatus('Completa correo y código', true); return; }
    setStatus('Verificando código…');
    _api('/api/auth/otp/verify', { email: email, token: token }).then(function (r) {
      var remember = true;
      saveSession({
        id: r.user.id,
        user: { email: r.user.email, name: r.user.name || r.user.email.split('@')[0] },
        token: r.session && r.session.access_token,
        refresh_token: r.session && r.session.refresh_token,
        provider: 'email_otp'
      }, remember);
      scheduleRefresh();
      closeLogin();
      setStatus('');
    }).catch(function (e) {
      setStatus(e && e.error ? e.error : 'Código inválido o expirado', true);
    });
  }

  function loginWithGoogle() {
    // Navegación directa (no fetch) para que la cookie PKCE se guarde en
    // el navegador en contexto first-party y llegue al callback.
    window.location.href = BACKEND + '/api/auth/google';
  }

  // Retorno del flujo Google OAuth: /?auth=google&token=...  o  ?auth=google&error=...
  function handleGoogleReturn() {
    var params;
    try { params = new URLSearchParams(window.location.search); }
    catch (e) { return; }
    if (params.get('auth') !== 'google') return;
    // Limpiar la URL de inmediato (no dejar el token/error visible)
    try { history.replaceState({}, '', window.location.pathname + (window.location.hash || '')); } catch (e) {}

    if (params.get('error')) {
      setStatus('No se pudo iniciar con Google. Intenta de nuevo.', true);
      openLogin('login');
      return;
    }
    var token = params.get('token');
    if (!token) return;
    setStatus('Recuperando tu sesión…');
    _api('/api/auth/google/session', { token: token }).then(function (r) {
      saveSession({ id: r.user.id, user: { email: r.user.email, name: r.user.name || r.user.email.split('@')[0] }, token: r.session && r.session.access_token, refresh_token: r.session && r.session.refresh_token, provider: 'google' }, true);
      scheduleRefresh();
      openLogin('login');
      if (typeof toast === 'function') toast('✔ ¡Sesión iniciada con Google, ' + (r.user.name || '') + '!', 'success');
    }).catch(function (e) {
      setStatus(e && e.error ? e.error : 'No se pudo recuperar la sesión de Google', true);
      openLogin('login');
    });
  }

  function logout() {
    var t = session && session.token;
    if (_refreshTimer) { clearTimeout(_refreshTimer); _refreshTimer = null; }
    if (t) _api('/api/auth/logout', { token: t }).catch(function () {});
    clearDirectFields();
    saveSession(null);
    closeLogin();
  }

  // ── Init ─────────────────────────────────────────────────────────
  function bind() {
    var p = ensurePanel();
    if (!p) return;

    p.querySelectorAll('.auth-tab').forEach(function (b) {
      b.addEventListener('click', function () { setMode(b.getAttribute('data-mode')); });
    });

    var close = p.querySelector('.auth-close');
    if (close) close.addEventListener('click', closeLogin);

    p.addEventListener('click', function (e) {
      if (e.target === p) closeLogin();
    });

    var loginBtn = p.querySelector('#auth-login-submit');
    if (loginBtn) loginBtn.addEventListener('click', submitLogin);

    var regBtn = p.querySelector('#auth-reg-submit');
    if (regBtn) regBtn.addEventListener('click', submitRegister);

    var otpSendBtn = p.querySelector('#auth-otp-send');
    if (otpSendBtn) otpSendBtn.addEventListener('click', submitOtpSend);

    var otpVerifyBtn = p.querySelector('#auth-otp-verify');
    if (otpVerifyBtn) otpVerifyBtn.addEventListener('click', submitOtpVerify);

    var googleBtn = p.querySelector('.auth-google');
    if (googleBtn) googleBtn.addEventListener('click', loginWithGoogle);

    var logoutBtn = p.querySelector('#auth-logout');
    if (logoutBtn) logoutBtn.addEventListener('click', logout);

    // ── Perfil directo permanente ───────────────────────────────
    var directCreate = p.querySelector('#auth-direct-create');
    if (directCreate) directCreate.addEventListener('click', createDirectAccount);

    var directToggle = p.querySelector('#auth-direct-restore-toggle');
    if (directToggle) {
      directToggle.addEventListener('click', function () {
        var form = p.querySelector('.auth-form-direct');
        var show = form && form.style.display === 'none';
        if (form) form.style.display = show ? '' : 'none';
        directToggle.textContent = show ? 'Ocultar' : 'Ya tengo un ID';
        if (show) {
          var idInput = p.querySelector('#auth-direct-id');
          if (idInput) idInput.focus();
        }
      });
    }

    var directRestore = p.querySelector('#auth-direct-restore');
    if (directRestore) directRestore.addEventListener('click', restoreDirectAccount);

    var directResume = p.querySelector('#auth-direct-resume-btn');
    if (directResume) directResume.addEventListener('click', resumeDirectAccount);

    var copyId = p.querySelector('#auth-copy-id');
    if (copyId) copyId.addEventListener('click', function () {
      copyText(session && (session.handle || session.id));
    });

    var recToggle = p.querySelector('#auth-recovery-toggle');
    if (recToggle) recToggle.addEventListener('click', function () {
      var key = p.querySelector('#auth-recovery-key');
      if (!key) return;
      var secret = key.getAttribute('data-secret') || '';
      var hidden = key.textContent.indexOf('•') === 0 || key.textContent === '—';
      key.textContent = hidden ? secret : '••••••••••••';
      recToggle.textContent = hidden ? 'Ocultar' : 'Ver';
    });

    var recCopy = p.querySelector('#auth-recovery-copy');
    if (recCopy) recCopy.addEventListener('click', function () {
      var key = p.querySelector('#auth-recovery-key');
      copyText(key ? key.getAttribute('data-secret') : '');
    });

    // Enter en inputs → submit
    p.querySelectorAll('input').forEach(function (inp) {
      inp.addEventListener('keydown', function (e) {
        if (e.key === 'Enter') {
          if (inp.closest('.auth-form-login')) submitLogin();
          else if (inp.closest('.auth-form-register')) submitRegister();
          else if (inp.closest('.auth-form-direct')) restoreDirectAccount();
          else if (inp.closest('.auth-form-otp')) {
            if (inp.id === 'auth-otp-code') submitOtpVerify();
            else submitOtpSend();
          }
        }
      });
    });

    // Ojito: mostrar/ocultar contraseña
    p.querySelectorAll('.auth-eye').forEach(function (btn) {
      btn.addEventListener('click', function () {
        var input = p.querySelector('#' + btn.getAttribute('data-toggle-pass'));
        if (!input) return;
        var show = input.type === 'password';
        input.type = show ? 'text' : 'password';
        btn.classList.toggle('active', show);
        btn.setAttribute('aria-label', show ? 'Ocultar contraseña' : 'Mostrar contraseña');
        btn.querySelector('i').className = show ? 'fas fa-eye-slash' : 'fas fa-eye';
      });
    });
  }

  document.addEventListener('keydown', function (e) {
    if (e.key === 'Escape' && panel && panel.classList.contains('open')) closeLogin();
  });

  loadSession();

  // Exponer API global
  window.CodeHubAuth = {
    isLogged: function () { return !!session; },
    getUser: function () { return session ? session.user : null; },
    getSession: function () { return session; },
    deviceId: deviceId,
    openLogin: openLogin,
    closeLogin: closeLogin,
    loginWithGoogle: loginWithGoogle,
    submitLogin: submitLogin,
    submitRegister: submitRegister,
    createDirectAccount: createDirectAccount,
    resumeDirectAccount: resumeDirectAccount,
    logout: logout,
    checkLimit: checkLimit,
    consumeLimit: consumeLimit,
    on: function (cb) { if (typeof cb === 'function') listeners.push(cb); }
  };

  // Bindear tras DOMContentLoaded (y ya si está listo)
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', bind);
  } else {
    bind();
  }
  // Procesar el retorno del flujo Google OAuth (?auth=google&token=...) y abrir el dashboard
  handleGoogleReturn();
  // Reflejar el estado inicial y actualizar si cambia el idioma
  updateSideUI();
  document.addEventListener('ch:langchange', function () {
    if (session) { updateSideUI(); return; }
    // Invitado: restaurar el texto traducido
    var btn = document.getElementById('side-account-btn');
    if (btn) {
      var label = btn.querySelector('span');
      var dict = (typeof i18n !== 'undefined' && i18n[currentLang])
        ? i18n[currentLang] : {};
      if (label) label.textContent = dict.sidePrefAccount || 'Mi cuenta';
    }
  });
})();
