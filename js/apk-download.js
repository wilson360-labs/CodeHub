/* apk-download.js — descarga del APK de CodeHub.
 *
 * Resuelve el asset correcto desde la API pública de GitHub Releases,
 * sin nombres de versión fijos (evita 404 al publicar una versión nueva).
 *
 * CONFIGURACIÓN: si cambias de repositorio, edita solo `owner` y `repo`
 * aquí abajo. El resto de rutas (API y página de releases) se construye
 * a partir de esos dos valores. También puedes definir
 * `window.CodeHubApkConfig = { owner: '...', repo: '...' }` antes de cargar
 * este archivo para sobreescribirlos sin tocar el código.
 */
(function () {
  'use strict';

  var CONFIG = {
    owner: 'wilson360-labs',
    repo: 'CodeHub',
    cacheKey: 'ch_apk_release_v2',
    cacheTtl: 15 * 60 * 1000,
    timeout: 12000
  };

  var override = window.CodeHubApkConfig || {};
  var OWNER = override.owner || CONFIG.owner;
  var REPO = override.repo || CONFIG.repo;
  var RELEASES_API = 'https://api.github.com/repos/' + OWNER + '/' + REPO + '/releases/latest';
  var RELEASES_PAGE = 'https://github.com/' + OWNER + '/' + REPO + '/releases/latest';

  var TEXT = {
    es: {
      detecting: 'Detectando tu dispositivo…',
      android: 'Detectado: Android {v} ({abi})',
      androidNoVersion: 'Detectado: Android ({abi})',
      desktop: 'Detectado: escritorio ({abi})',
      searching: 'Buscando la última versión en GitHub…',
      searchingShort: 'Buscando…',
      ready: 'APK {v} ({abi}) listo. Iniciando descarga…',
      error: 'No pudimos consultar GitHub Releases. Usa la descarga manual.',
      errorNotFound: 'Todavía no hay versiones publicadas. Usa la descarga manual.',
      errorRate: 'GitHub limitó las consultas por ahora. Usa la descarga manual.',
      noApk: 'La última versión no incluye un APK. Usa la descarga manual.',
      versionFallback: 'última'
    },
    en: {
      detecting: 'Detecting your device…',
      android: 'Detected: Android {v} ({abi})',
      androidNoVersion: 'Detected: Android ({abi})',
      desktop: 'Detected: desktop ({abi})',
      searching: 'Finding the latest version on GitHub…',
      searchingShort: 'Finding…',
      ready: 'APK {v} ({abi}) ready. Starting download…',
      error: 'We could not reach GitHub Releases. Use the manual download.',
      errorNotFound: 'No releases published yet. Use the manual download.',
      errorRate: 'GitHub is rate-limiting requests right now. Use the manual download.',
      noApk: 'The latest release has no APK attached. Use the manual download.',
      versionFallback: 'latest'
    }
  };

  var devicePromise = null;
  var statusState = { key: 'detecting', vars: {}, kind: '' };
  var started = false;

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

  function manualNodes() {
    return document.querySelectorAll('[data-apk-manual]');
  }

  function setState(key, vars, kind) {
    statusState = { key: key, vars: vars || {}, kind: kind || '' };
    renderState();
  }

  function renderState() {
    var value = text(statusState.key, statusState.vars);
    Array.prototype.forEach.call(statusNodes(), function (node) {
      node.textContent = value;
      node.classList.toggle('is-error', statusState.kind === 'error');
      node.classList.toggle('is-ready', statusState.kind === 'ready');
    });
    Array.prototype.forEach.call(manualNodes(), function (node) {
      node.href = RELEASES_PAGE;
      node.classList.toggle('is-highlight', statusState.kind === 'error');
    });
  }

  function normalizeAndroidVersion(raw) {
    if (!raw) return '';
    var value = String(raw).trim();
    var match = value.match(/^(\d+)(?:\.(\d+))?/);
    if (!match) return value;
    var major = parseInt(match[1], 10) || 0;
    var minor = match[2] ? parseInt(match[2], 10) : 0;
    if (major >= 10 || minor === 0) return String(major);
    return major + '.' + minor;
  }

  function abiFromArch(architecture, bitness) {
    var arch = String(architecture || '').toLowerCase();
    var bits = String(bitness || '').toLowerCase();
    if (arch === 'arm' || arch === 'aarch64' || arch === 'arm64') {
      return bits === '32' ? 'armeabi-v7a' : 'arm64-v8a';
    }
    if (arch === 'x86' || arch === 'x86_64' || arch === 'amd64' || arch === 'ia32') {
      return bits === '32' || arch === 'ia32' ? 'x86' : 'x86_64';
    }
    return '';
  }

  function abiFromUserAgent(ua) {
    var value = String(ua || '').toLowerCase();
    if (/arm64|aarch64|armv8|armv9/.test(value)) return 'arm64-v8a';
    if (/armv7|armv7l|armeabi-v7a|armeabi/.test(value)) return 'armeabi-v7a';
    if (/x86_64|amd64|x64/.test(value)) return 'x86_64';
    if (/i686|i386|x86/.test(value)) return 'x86';
    return '';
  }

  function abiFromNativeAbis(raw) {
    var value = String(raw || '').toLowerCase();
    if (value.indexOf('arm64-v8a') !== -1) return 'arm64-v8a';
    if (value.indexOf('armeabi-v7a') !== -1) return 'armeabi-v7a';
    if (value.indexOf('x86_64') !== -1) return 'x86_64';
    if (value.indexOf('x86') !== -1) return 'x86';
    return '';
  }

  function detectDevice() {
    if (devicePromise) return devicePromise;

    devicePromise = (function () {
      var ua = navigator.userAgent || '';
      var uaAndroidVersion = (ua.match(/Android\s+([0-9]+(?:\.[0-9]+)*)/i) || [])[1] || '';
      var isAndroid = /android/i.test(ua);
      var nativeAbi = '';
      var highEntropy = null;

      try {
        if (window.CodeHubNative && typeof CodeHubNative.getSupportedAbis === 'function') {
          nativeAbi = abiFromNativeAbis(CodeHubNative.getSupportedAbis() || '');
        }
      } catch (e) {}

      var highEntropyPromise = Promise.resolve(null);
      if (navigator.userAgentData && typeof navigator.userAgentData.getHighEntropyValues === 'function') {
        highEntropyPromise = navigator.userAgentData.getHighEntropyValues([
          'architecture', 'bitness', 'platform', 'platformVersion'
        ]).catch(function () { return null; });
      }

      return highEntropyPromise.then(function (data) {
        highEntropy = data;
        var platform = String((data && data.platform) || (navigator.userAgentData && navigator.userAgentData.platform) || '');
        if (/android/i.test(platform)) isAndroid = true;
        if (/android/i.test(platform) || nativeAbi) isAndroid = true;

        var version = '';
        if (isAndroid) {
          version = normalizeAndroidVersion((data && data.platformVersion) || uaAndroidVersion);
        }

        var abi = '';
        if (isAndroid) {
          abi = nativeAbi || abiFromArch(data && data.architecture, data && data.bitness) || abiFromUserAgent(ua);
        }
        if (!abi) abi = 'universal';

        return {
          isAndroid: isAndroid,
          androidVersion: version,
          abi: abi,
          platform: platform || (isAndroid ? 'Android' : 'desktop')
        };
      });
    })();

    return devicePromise;
  }

  function versionFromTag(tag) {
    var value = String(tag || '');
    var match = value.match(/(\d+\.\d+(?:\.\d+)?)/);
    return match ? match[1] : value.replace(/^apk-codehub-/, '');
  }

  function normalizeRelease(json) {
    return {
      tag: json.tag_name || '',
      name: json.name || '',
      version: versionFromTag(json.tag_name || json.name || ''),
      htmlUrl: json.html_url || RELEASES_PAGE,
      publishedAt: json.published_at || '',
      assets: (json.assets || []).map(function (asset) {
        return {
          name: String(asset.name || ''),
          url: String(asset.browser_download_url || ''),
          size: Number(asset.size) || 0
        };
      }).filter(function (asset) { return /\.apk$/i.test(asset.name) && asset.url; })
    };
  }

  function readCache() {
    try {
      var raw = localStorage.getItem(CONFIG.cacheKey);
      if (!raw) return null;
      var parsed = JSON.parse(raw);
      if (!parsed || !parsed.release || !Array.isArray(parsed.release.assets)) return null;
      return parsed;
    } catch (e) {
      return null;
    }
  }

  function writeCache(release) {
    try {
      localStorage.setItem(CONFIG.cacheKey, JSON.stringify({ ts: Date.now(), release: release }));
    } catch (e) {}
  }

  function githubError(status) {
    var err = new Error('GitHub request failed: ' + status);
    err.status = status;
    if (status === 404) err.code = 'no-release';
    else if (status === 403 || status === 429) err.code = 'rate-limit';
    else err.code = 'network';
    return err;
  }

  function loadRelease() {
    var cached = readCache();
    if (cached && (Date.now() - cached.ts) < CONFIG.cacheTtl) {
      return Promise.resolve({ release: cached.release, cached: true });
    }

    var controller = null;
    var timer = null;
    if (typeof AbortController !== 'undefined') {
      controller = new AbortController();
      timer = setTimeout(function () { controller.abort(); }, CONFIG.timeout);
    }

    return fetch(RELEASES_API, {
      headers: { Accept: 'application/vnd.github+json' },
      cache: 'no-store',
      signal: controller ? controller.signal : undefined
    }).then(function (response) {
      if (!response.ok) throw githubError(response.status);
      return response.json();
    }).then(function (json) {
      var release = normalizeRelease(json);
      if (!release.assets.length) {
        var empty = new Error('Release without APK');
        empty.code = 'no-apk';
        throw empty;
      }
      writeCache(release);
      return { release: release, cached: false };
    }).catch(function (err) {
      if (cached) return { release: cached.release, cached: true, stale: true };
      throw err;
    }).then(function (result) {
      if (timer) clearTimeout(timer);
      return result;
    }, function (err) {
      if (timer) clearTimeout(timer);
      throw err;
    });
  }

  function assetNameMatchesAbi(name, abi) {
    var value = String(name || '').toLowerCase();
    if (abi === 'x86') {
      return /(^|[-_.])x86([-_.]|$)/.test(value) && value.indexOf('x86_64') === -1;
    }
    return value.indexOf(abi) !== -1;
  }

  function isUniversalAsset(name) {
    var value = String(name || '').toLowerCase();
    return value.indexOf('universal') !== -1 || value.indexOf('signed') !== -1;
  }

  function abiFromAssetName(name) {
    var value = String(name || '').toLowerCase();
    if (value.indexOf('arm64-v8a') !== -1) return 'arm64-v8a';
    if (value.indexOf('armeabi-v7a') !== -1) return 'armeabi-v7a';
    if (value.indexOf('x86_64') !== -1) return 'x86_64';
    if (/(^|[-_.])x86([-_.]|$)/.test(value)) return 'x86';
    if (isUniversalAsset(value)) return 'universal';
    return '';
  }

  function pickAsset(assets, abi) {
    var list = assets || [];
    var match = null;

    if (abi && abi !== 'universal') {
      match = list.filter(function (asset) {
        return assetNameMatchesAbi(asset.name, abi);
      })[0] || null;
    }

    if (!match) {
      match = list.filter(function (asset) {
        return isUniversalAsset(asset.name);
      })[0] || null;
    }

    return match || list[0] || null;
  }

  function resolveApk() {
    return Promise.all([detectDevice(), loadRelease()]).then(function (values) {
      var device = values[0];
      var loaded = values[1];
      var asset = pickAsset(loaded.release.assets, device.abi);
      if (!asset) {
        var err = new Error('No APK asset in release');
        err.code = 'no-apk';
        throw err;
      }
      return {
        device: device,
        release: loaded.release,
        asset: asset,
        abi: abiFromAssetName(asset.name) || device.abi,
        cached: !!loaded.cached,
        stale: !!loaded.stale
      };
    });
  }

  function refreshStatus() {
    detectDevice().then(function (device) {
      if (statusState.key !== 'detecting') return;
      if (device.isAndroid) {
        if (device.androidVersion) {
          setState('android', { v: device.androidVersion, abi: device.abi });
        } else {
          setState('androidNoVersion', { abi: device.abi });
        }
      } else {
        setState('desktop', { abi: 'universal' });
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
      var busyText = text('searchingShort');
      if (label) label.textContent = busyText;
      else button.textContent = busyText;
    } else {
      button.removeAttribute('aria-busy');
      button.classList.remove('is-loading');
      if (button.tagName === 'BUTTON') button.disabled = false;
      else button.removeAttribute('aria-disabled');
      var idle = idleLabel(button);
      if (label) label.textContent = idle;
      else button.textContent = idle;
    }
  }

  function errorStateKey(err) {
    if (!err) return 'error';
    if (err.code === 'no-apk') return 'noApk';
    if (err.code === 'no-release') return 'errorNotFound';
    if (err.code === 'rate-limit') return 'errorRate';
    return 'error';
  }

  function download(options) {
    var opts = options || {};
    var button = opts.button || null;
    if (button && button.getAttribute('aria-busy') === 'true') return Promise.resolve({ ok: false, busy: true });

    setBusy(button, true);
    setState('searching');

    return resolveApk().then(function (resolved) {
      setState('ready', {
        v: resolved.release.version || text('versionFallback'),
        abi: resolved.abi
      }, 'ready');

      return new Promise(function (resolve) {
        setTimeout(resolve, 650);
      }).then(function () {
        window.location.href = resolved.asset.url;
        setBusy(button, false);
        return { ok: true, resolved: resolved };
      });
    }).catch(function (err) {
      setState(errorStateKey(err), {}, 'error');
      setBusy(button, false);
      return { ok: false, error: err };
    });
  }

  function init() {
    if (started) return;
    started = true;
    renderState();
    refreshStatus();
    document.addEventListener('ch:langchange', renderState);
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
    config: { owner: OWNER, repo: REPO, releasesUrl: RELEASES_PAGE }
  };
})();
