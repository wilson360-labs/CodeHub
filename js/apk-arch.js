/* apk-arch.js — detección de arquitectura (ABI) del dispositivo.
 *
 * Núcleo de detección sin dependencias, compartido por:
 *   - js/apk-download.js (web, descarga del APK correcto)
 *   - scripts/test-apk-arch.mjs (matriz de pruebas sin navegador)
 *
 * Señales, en orden de confianza:
 *   1. Puente nativo (dentro del APK): Build.SUPPORTED_ABIS.
 *   2. UA-CH de alta entropía (Chrome): architecture + bitness.
 *   3. User-Agent (emuladores y routers que sí lo declaran).
 *   4. Renderer WebGL (emulador x86 vs SoC ARM en Android).
 *   5. Por defecto en Android: arm64-v8a (el >99% de los phones actuales).
 *
 * El usuario siempre puede corregir la arquitectura a mano desde la UI.
 */
(function (root, factory) {
  'use strict';
  var api = factory();
  if (typeof module === 'object' && module.exports) module.exports = api;
  if (root) root.CodeHubArch = api;
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  'use strict';

  var ABIS = ['arm64-v8a', 'armeabi-v7a', 'x86_64', 'x86'];

  /* Nombre del asset en el backend para cada ABI (unico lugar). */
  var ASSET_FILES = {
    'arm64-v8a': 'app-release-arm64-v8a.apk',
    'armeabi-v7a': 'app-release-armeabi-v7a.apk',
    'x86_64': 'app-release-x86_64.apk',
    'x86': 'app-release-x86.apk',
    'universal': 'app-release-signed.apk'
  };

  function assetNameForAbi(abi) {
    return ASSET_FILES[abi] || ASSET_FILES.universal;
  }

  var EMULATOR_RE = /android emulator|android sdk|built for x86|llvmpipe|swiftshader|genymotion|bluestacks|nox|ldplayer|memu|windroye|droid4x|virtualbox|vmware|qemu|intel.*(hd|graphics)|tiger|ouya/i;
  var ARM_SOC_RE = /adreno|mali|exynos|snapdragon|powervr|tegra|apple|arm|qualcomm|mediatek|hisilicon|spreadtrum|unisoc/i;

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

  /* Build.SUPPORTED_ABIS viene ordenado de mejor a peor: se toma el primero. */
  function abiFromNativeAbis(raw) {
    var list = String(raw || '').split(/[,\s]+/).filter(Boolean);
    for (var i = 0; i < list.length; i++) {
      var value = list[i].toLowerCase();
      if (value.indexOf('arm64-v8a') !== -1 || value === 'aarch64') return 'arm64-v8a';
      if (value.indexOf('armeabi-v7a') !== -1 || value === 'armeabi') return 'armeabi-v7a';
      if (value.indexOf('x86_64') !== -1 || value === 'amd64') return 'x86_64';
      if (value.indexOf('x86') !== -1) return 'x86';
    }
    return '';
  }

  function abiFromArch(architecture, bitness) {
    var arch = String(architecture || '').toLowerCase();
    var bits = String(bitness || '').toLowerCase();
    if (!arch) return '';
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
    if (/armv7|armeabi-v7a|armeabi/.test(value)) return 'armeabi-v7a';
    if (/x86_64|amd64|x64/.test(value)) return 'x86_64';
    if (/i686|i386|x86/.test(value)) return 'x86';
    return '';
  }

  function abiFromRenderer(renderer) {
    var value = String(renderer || '');
    if (!value) return '';
    if (/x86_64|amd64/i.test(value)) return 'x86_64';
    if (EMULATOR_RE.test(value)) return 'x86_64';
    if (ARM_SOC_RE.test(value)) return 'arm64-v8a';
    return '';
  }

  function detect(env) {
    env = env || {};
    var ua = String(env.ua || '');
    var uaData = env.uaData || {};
    var platform = String(uaData.platform || '');
    var isAndroid = /android/i.test(ua) || /android/i.test(platform);
    var isIOS = /iphone|ipad|ipod/i.test(ua);
    var abi = '';
    var source = '';

    if (env.nativeAbis) {
      abi = abiFromNativeAbis(env.nativeAbis);
      if (abi) source = 'native';
    }
    // Las señales de arquitectura solo aplican a Android: en escritorio el
    // UA dice "Win64; x64" o "Intel Mac OS X" y no dice nada del APK.
    if (!abi && isAndroid && uaData.architecture) {
      abi = abiFromArch(uaData.architecture, uaData.bitness);
      if (abi) source = 'ua-data';
    }
    if (!abi && isAndroid) {
      abi = abiFromUserAgent(ua);
      if (abi) source = 'ua';
    }
    if (!abi && isAndroid && env.renderer) {
      abi = abiFromRenderer(env.renderer);
      if (abi) source = 'renderer';
    }
    if (!abi && isAndroid) {
      abi = 'arm64-v8a';
      source = 'default';
    }
    if (!abi) {
      abi = 'universal';
      source = 'desktop';
    }

    var androidVersion = '';
    if (isAndroid) {
      androidVersion = normalizeAndroidVersion(
        uaData.platformVersion || (ua.match(/Android\s+([0-9]+(?:\.[0-9]+)*)/i) || [])[1] || ''
      );
    }

    return {
      abi: abi,
      source: source,
      isAndroid: isAndroid,
      isIOS: isIOS,
      isMobile: isAndroid || isIOS,
      androidVersion: androidVersion,
      platform: platform || (isAndroid ? 'Android' : (isIOS ? 'iOS' : 'desktop')),
      confidence: source === 'native' || source === 'ua-data' ? 'high'
        : source === 'default' ? 'low' : 'medium'
    };
  }

  /* Envuelve la detección real del navegador (solo web). */
  function detectBrowser() {
    var ua = (typeof navigator !== 'undefined' && navigator.userAgent) || '';
    var nativeAbis = '';
    try {
      if (typeof window !== 'undefined' && window.CodeHubNative &&
          typeof window.CodeHubNative.getSupportedAbis === 'function') {
        nativeAbis = window.CodeHubNative.getSupportedAbis() || '';
      }
    } catch (e) {}
    var renderer = '';
    try {
      var canvas = document.createElement('canvas');
      var gl = canvas.getContext('webgl') || canvas.getContext('experimental-webgl');
      if (gl) {
        var ext = gl.getExtension('WEBGL_debug_renderer_info');
        renderer = ext ? String(gl.getParameter(ext.UNMASKED_RENDERER_WEBGL) || '') : '';
      }
    } catch (e) {}

    var uaData = {};
    try {
      if (typeof navigator !== 'undefined' && navigator.userAgentData) {
        uaData.platform = navigator.userAgentData.platform || '';
      }
    } catch (e) {}

    function finish(data) {
      var merged = {
        ua: ua,
        uaData: {
          platform: uaData.platform,
          architecture: (data && data.architecture) || '',
          bitness: (data && data.bitness) || '',
          platformVersion: (data && data.platformVersion) || ''
        },
        nativeAbis: nativeAbis,
        renderer: renderer
      };
      return detect(merged);
    }

    try {
      if (typeof navigator !== 'undefined' && navigator.userAgentData &&
          typeof navigator.userAgentData.getHighEntropyValues === 'function') {
        return navigator.userAgentData.getHighEntropyValues([
          'architecture', 'bitness', 'platform', 'platformVersion'
        ]).then(finish).catch(function () { return finish(null); });
      }
    } catch (e) {}
    return Promise.resolve(finish(null));
  }

  return {
    ABIS: ABIS,
    ASSET_FILES: ASSET_FILES,
    assetNameForAbi: assetNameForAbi,
    detect: detect,
    detectBrowser: detectBrowser,
    abiFromNativeAbis: abiFromNativeAbis,
    abiFromArch: abiFromArch,
    abiFromUserAgent: abiFromUserAgent,
    abiFromRenderer: abiFromRenderer,
    normalizeAndroidVersion: normalizeAndroidVersion
  };
});
