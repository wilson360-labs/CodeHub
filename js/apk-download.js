/* apk-download.js — descarga del APK de CodeHub.
 *
 * El frontend pide la última release al backend (codehub-backend.tail3316ae.ts.net)
 * solo para mostrar versión/tag; si no responde, igual descarga.
 * El archivo se baja DIRECTO de GitHub Releases:
 *   https://github.com/wilson360-labs/CodeHub/releases/latest/download/<asset>
 * así la descarga funciona aunque el PC que sirve el backend esté apagado
 * (el backend /api/download/ sigue existiendo para la app y API, pero la web
 * no depende de él). La navegación (window.location.href) no está sujeta a CORS
 * y funciona también dentro del WebView de la app.
 *
 * La arquitectura se detecta con js/apk-arch.js y el usuario puede
 * corregirla a mano (select) si el dispositivo se reporta mal.
 */
(function () {
  'use strict';

  var CONFIG = {
    backend: 'https://codehub-backend.tail3316ae.ts.net',
    cacheKey: 'ch_apk_release_v3',
    cacheTtl: 15 * 60 * 1000,
    timeout: 12000,
    abiKey: 'ch_apk_abi'
  };

  var override = window.CodeHubApkConfig || {};
  var BACKEND = String(override.backend || CONFIG.backend).replace(/\/+$/, '');
  var META_URL = BACKEND + '/api/apk/latest';
  var DOWNLOAD_BASE = BACKEND + '/api/download/';
  var GITHUB_RELEASE_BASE = 'https://github.com/wilson360-labs/CodeHub/releases/latest/download/';

  var ASSETS = {
    'arm64-v8a': 'app-release-arm64-v8a.apk',
    'armeabi-v7a': 'app-release-armeabi-v7a.apk',
    'x86_64': 'app-release-x86_64.apk',
    'x86': 'app-release-x86.apk',
    'universal': 'app-release-signed.apk'
  };

  var TEXT = {
    es: {
      detecting: 'Detectando tu dispositivo…',
      android: 'Detectado: Android {v} ({abi})',
      androidNoVersion: 'Detectado: Android ({abi})',
      ios: 'iOS detectado: instalá la app con Safari (Compartir → Añadir a pantalla de inicio).',
      desktop: 'Detectado: escritorio → APK universal',
      searching: 'Buscando la última versión…',
      ready: 'APK {v} ({abi}) listo. Iniciando descarga…',
      readyNoVersion: 'APK ({abi}) listo. Iniciando descarga…',
      error: 'No pudimos preparar la descarga. Reintenta en unos segundos.',
      archLabel: 'Arquitectura',
      archHint: 'Si no coincide, elige la de tu teléfono.',
      sourceNative: 'detectado por la app',
      sourceBrowser: 'detectado por el navegador',
      sourceDevice: 'detectado por el dispositivo',
      sourceDefault: 'por defecto (Android 64-bit)',
      sourceDesktop: 'universal'
    },
    en: {
      detecting: 'Detecting your device…',
      android: 'Detected: Android {v} ({abi})',
      androidNoVersion: 'Detected: Android ({abi})',
      ios: 'iOS detected: install from Safari (Share → Add to Home Screen).',
      desktop: 'Detected: desktop → universal APK',
      searching: 'Finding the latest version…',
      ready: 'APK {v} ({abi}) ready. Starting download…',
      readyNoVersion: 'APK ({abi}) ready. Starting download…',
      error: 'We could not prepare the download. Retry in a few seconds.',
      archLabel: 'Architecture',
      archHint: 'If it does not match, pick your phone architecture.',
      sourceNative: 'detected by the app',
      sourceBrowser: 'detected by the browser',
      sourceDevice: 'detected by the device',
      sourceDefault: 'by default (Android 64-bit)',
      sourceDesktop: 'universal'
    }
  };

  var devicePromise = null;
  var statusState = { key: 'detecting', vars: {}, kind: '' };
  var started = false;
  var manualOverride = '';

  function lang() {
    var l = (document.documentElement.lang || '').toLowerCase();
    if (l.indexOf('en') === 0) return 'en';
    try {
      if (localStorage.getItem('ch_lang') === 'en') return 'en';
    } catch (e) {}
    return 'es';
  }

  function text(key, vars) {
    var dict = TEXT[lang()] || TEXT.es;
    var out = dict[key] || TEXT.es[key] || '';
    if (vars) {
      Object.keys(vars).forEach(function (name) {
        out = out.replace(new RegExp('\\{' + name + '\\}', 'g'), String(vars[name]));
      });
    }
    return out;
  }

  function statusNodes() {
    return document.querySelectorAll('[data-apk-status]');
  }

  function assetNameForAbi(abi) {
    if (window.CodeHubArch && typeof window.CodeHubArch.assetNameForAbi === 'function') {
      return window.CodeHubArch.assetNameForAbi(abi);
    }
    return ASSETS[abi] || ASSETS.universal;
  }

  function downloadUrlForAbi(abi) {
    return GITHUB_RELEASE_BASE + assetNameForAbi(abi);
  }

  function readOverride() {
    if (manualOverride) return manualOverride;
    try {
      var value = localStorage.getItem(CONFIG.abiKey) || '';
      if (ASSETS[value]) manualOverride = value;
    } catch (e) {}
    return manualOverride;
  }

  function writeOverride(abi) {
    manualOverride = ASSETS[abi] ? abi : '';
    try {
      if (manualOverride) localStorage.setItem(CONFIG.abiKey, manualOverride);
      else localStorage.removeItem(CONFIG.abiKey);
    } catch (e) {}
  }

  function sourceLabel(source) {
    var dict = TEXT[lang()] || TEXT.es;
    if (source === 'native') return dict.sourceNative;
    if (source === 'ua-data' || source === 'ua') return dict.sourceBrowser;
    if (source === 'renderer') return dict.sourceDevice;
    if (source === 'default') return dict.sourceDefault;
    return dict.sourceDesktop;
  }

  function setState(key, vars, kind) {
    statusState = { key: key, vars: vars || {}, kind: kind || '' };
    renderState();
  }

  function currentAbi() {
    var forced = readOverride();
    if (forced) return forced;
    if (statusState.vars && statusState.vars.abi) return statusState.vars.abi;
    return 'universal';
  }

  function renderState() {
    var value = text(statusState.key, statusState.vars);
    Array.prototype.forEach.call(statusNodes(), function (node) {
      node.textContent = value;
      node.classList.toggle('is-error', statusState.kind === 'error');
      node.classList.toggle('is-ready', statusState.kind === 'ready');
    });
    syncPicker();
  }

  /* ── Selector manual de arquitectura ─────────────────────────── */
  function ensurePicker() {
    Array.prototype.forEach.call(statusNodes(), function (status) {
      var box = status.parentNode;
      if (!box || box.querySelector('[data-apk-abi-select]')) return;
      var wrap = document.createElement('label');
      wrap.className = 'apk-abi-picker';
      var label = document.createElement('span');
      label.className = 'apk-abi-label';
      label.textContent = text('archLabel');
      var select = document.createElement('select');
      select.className = 'apk-abi-select';
      select.setAttribute('data-apk-abi-select', '');
      Object.keys(ASSETS).forEach(function (abi) {
        var option = document.createElement('option');
        option.value = abi;
        option.textContent = abi === 'universal' ? 'Universal' : abi;
        select.appendChild(option);
      });
      select.addEventListener('change', function () {
        writeOverride(select.value);
        applyDetectedState();
        renderState();
      });
      wrap.appendChild(label);
      wrap.appendChild(select);
      var hint = document.createElement('small');
      hint.className = 'apk-abi-hint';
      hint.textContent = text('archHint');
      wrap.appendChild(hint);
      box.insertBefore(wrap, status.nextSibling);
    });
  }

  function syncPicker() {
    var selects = document.querySelectorAll('[data-apk-abi-select]');
    var abi = currentAbi();
    for (var i = 0; i < selects.length; i++) {
      if (selects[i].value !== abi) selects[i].value = abi;
    }
    var labels = document.querySelectorAll('.apk-abi-label');
    for (var j = 0; j < labels.length; j++) labels[j].textContent = text('archLabel');
    var hints = document.querySelectorAll('.apk-abi-hint');
    for (var k = 0; k < hints.length; k++) hints[k].textContent = text('archHint');
  }

  function applyOverride(device) {
    var forced = readOverride();
    if (!forced) return device;
    if (device.abi === forced) return device;
    var copy = {};
    Object.keys(device).forEach(function (key) { copy[key] = device[key]; });
    copy.abi = forced;
    copy.source = 'manual';
    copy.confidence = 'high';
    return copy;
  }

  function detectDevice() {
    if (devicePromise) {
      return devicePromise.then(applyOverride);
    }
    if (window.CodeHubArch && typeof window.CodeHubArch.detectBrowser === 'function') {
      devicePromise = window.CodeHubArch.detectBrowser().catch(function () {
        return { abi: 'universal', source: 'fallback', isAndroid: false, isIOS: false, isMobile: false, androidVersion: '', platform: 'desktop', confidence: 'low' };
      });
      return devicePromise.then(applyOverride);
    }
    devicePromise = Promise.resolve({
      abi: 'universal',
      source: 'fallback',
      isAndroid: false,
      isIOS: false,
      isMobile: false,
      androidVersion: '',
      platform: 'desktop',
      confidence: 'low'
    });
    return devicePromise.then(applyOverride);
  }

  function readCache() {
    try {
      var raw = localStorage.getItem(CONFIG.cacheKey);
      if (!raw) return null;
      var parsed = JSON.parse(raw);
      if (!parsed || !parsed.meta) return null;
      return parsed;
    } catch (e) {
      return null;
    }
  }

  function writeCache(meta) {
    try {
      localStorage.setItem(CONFIG.cacheKey, JSON.stringify({ ts: Date.now(), meta: meta }));
    } catch (e) {}
  }

  /* Metadatos públicos del backend (solo para mostrar versión/tag).
     Si falla o el PC está apagado, la descarga igual arranca: GitHub
     resuelve la última release por /releases/latest/download/<asset>. */
  function loadMeta() {
    var cached = readCache();
    if (cached && (Date.now() - cached.ts) < CONFIG.cacheTtl) {
      return Promise.resolve({ meta: cached.meta, cached: true });
    }
    var controller = null;
    var timer = null;
    if (typeof AbortController !== 'undefined') {
      controller = new AbortController();
      timer = setTimeout(function () { controller.abort(); }, CONFIG.timeout);
    }
    return fetch(META_URL, {
      headers: { Accept: 'application/json' },
      cache: 'no-store',
      signal: controller ? controller.signal : undefined
    }).then(function (response) {
      if (!response.ok) throw new Error('meta status ' + response.status);
      return response.json();
    }).then(function (json) {
      var meta = {
        version: String(json.version || ''),
        tag: String(json.tag || ''),
        publishedAt: String(json.publishedAt || ''),
        assets: Array.isArray(json.assets) ? json.assets : []
      };
      writeCache(meta);
      return { meta: meta, cached: false };
    }).catch(function (err) {
      if (cached) return { meta: cached.meta, cached: true, stale: true };
      throw err;
    }).then(function (result) {
      if (timer) clearTimeout(timer);
      return result;
    }, function (err) {
      if (timer) clearTimeout(timer);
      throw err;
    });
  }

  function applyDetectedState() {
    detectDevice().then(function (device) {
      var abi = device.abi;
      if (device.isIOS) {
        setState('ios', { abi: abi });
      } else if (device.isAndroid) {
        if (device.androidVersion) setState('android', { v: device.androidVersion, abi: abi });
        else setState('androidNoVersion', { abi: abi });
      } else {
        setState('desktop', { abi: 'universal' });
      }
      if (statusState.kind !== 'error' && statusState.kind !== 'ready') {
        var hint = sourceLabel(device.source);
        if (hint) {
          var node = statusNodes()[0];
          if (node) node.setAttribute('title', hint);
        }
      }
    }).catch(function () {
      if (statusState.key === 'detecting') setState('detecting');
    });
  }

  function idleLabel(button) {
    var label = button.querySelector('[data-apk-label]');
    if (button.getAttribute('data-apk-idle')) return button.getAttribute('data-apk-idle');
    var value = label ? label.textContent : button.textContent;
    button.setAttribute('data-apk-idle', value || (lang() === 'en' ? 'Download APK' : 'Descargar APK'));
    return button.getAttribute('data-apk-idle');
  }

  function setBusy(button, busy) {
    if (!button) return;
    var label = button.querySelector('[data-apk-label]');
    if (busy) {
      button.setAttribute('aria-busy', 'true');
      button.classList.add('is-loading');
      if (button.tagName === 'BUTTON') button.disabled = true;
      else button.setAttribute('aria-disabled', 'true');
      var busyText = text('searching');
      if (label) label.textContent = busyText;
      else button.textContent = busyText;
    } else {
      button.removeAttribute('aria-busy');
      button.classList.remove('is-loading');
      if (button.tagName === 'BUTTON') button.disabled = false;
      else button.removeAttribute('aria-disabled', 'true');
      var idle = idleLabel(button);
      if (label) label.textContent = idle;
      else button.textContent = idle;
    }
  }

  function resolveApk() {
    return detectDevice().then(function (device) {
      var abi = device.abi || 'universal';
      var name = assetNameForAbi(abi);
      return loadMeta().then(function (loaded) {
        return {
          device: device,
          abi: abi,
          asset: { name: name, url: downloadUrlForAbi(abi) },
          version: loaded.meta.version || '',
          tag: loaded.meta.tag || '',
          cached: !!loaded.cached,
          stale: !!loaded.stale
        };
      }, function () {
        // El backend no respondió: la descarga por nombre sigue funcionando.
        return {
          device: device,
          abi: abi,
          asset: { name: name, url: downloadUrlForAbi(abi) },
          version: '',
          tag: '',
          cached: false,
          stale: false
        };
      });
    });
  }

  function download(options) {
    var opts = options || {};
    var button = opts.button || null;
    if (button && button.getAttribute('aria-busy') === 'true') return Promise.resolve({ ok: false, busy: true });

    setBusy(button, true);
    setState('searching');

    return resolveApk().then(function (resolved) {
      if (resolved.version) {
        setState('ready', { v: resolved.version, abi: resolved.abi }, 'ready');
      } else {
        setState('readyNoVersion', { abi: resolved.abi }, 'ready');
      }
      return new Promise(function (resolve) {
        setTimeout(resolve, 450);
      }).then(function () {
        window.location.href = resolved.asset.url;
        setBusy(button, false);
        return { ok: true, resolved: resolved };
      });
    }).catch(function (err) {
      setState('error', {}, 'error');
      setBusy(button, false);
      return { ok: false, error: err };
    });
  }

  function init() {
    if (started) return;
    started = true;
    ensurePicker();
    renderState();
    applyDetectedState();
    document.addEventListener('ch:langchange', function () {
      ensurePicker();
      renderState();
      applyDetectedState();
    });
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }

  window.CodeHubApk = {
    detect: detectDevice,
    resolve: resolveApk,
    download: download,
    init: init,
    config: { backend: BACKEND, downloadBase: DOWNLOAD_BASE, assets: ASSETS }
  };
})();
