/* test-apk-arch.js — matriz de pruebas de detección de arquitectura.
 *
 * Corre sin navegador: js/apk-arch.js es un módulo puro (CommonJS),
 * así que se puede ejercitar en CI en segundos.
 *
 * Uso: npm run test:arch
 */
const path = require('path');
const arch = require(path.join(__dirname, '..', 'js', 'apk-arch.js'));

const ANDROID_UA = 'Mozilla/5.0 (Linux; Android 11; Pixel 5) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36';
const ANDROID_UA_ARMV7 = 'Mozilla/5.0 (Linux; Android 7.0; SM-G930F Build/NRD90M) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36 armeabi-v7a';
const IOS_UA = 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1';
const DESKTOP_UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36';

const cases = [
  {
    name: 'Pixel 5 sin UA-CH de arquitectura → arm64-v8a por defecto',
    env: { ua: ANDROID_UA, uaData: { platform: 'Android' } },
    expect: { abi: 'arm64-v8a', source: 'default', isAndroid: true }
  },
  {
    name: 'Chrome Android arm 64-bit → arm64-v8a',
    env: { ua: ANDROID_UA, uaData: { platform: 'Android', architecture: 'arm', bitness: '64' } },
    expect: { abi: 'arm64-v8a', source: 'ua-data', isAndroid: true }
  },
  {
    name: 'Chrome Android arm 32-bit → armeabi-v7a',
    env: { ua: ANDROID_UA, uaData: { platform: 'Android', architecture: 'arm', bitness: '32' } },
    expect: { abi: 'armeabi-v7a', source: 'ua-data', isAndroid: true }
  },
  {
    name: 'UA-CH x86 64-bit → x86_64',
    env: { ua: ANDROID_UA, uaData: { platform: 'Android', architecture: 'x86', bitness: '64' } },
    expect: { abi: 'x86_64', source: 'ua-data', isAndroid: true }
  },
  {
    name: 'UA-CH x86 32-bit → x86',
    env: { ua: ANDROID_UA, uaData: { platform: 'Android', architecture: 'x86', bitness: '32' } },
    expect: { abi: 'x86', source: 'ua-data', isAndroid: true }
  },
  {
    name: 'Puente nativo (Build.SUPPORTED_ABIS) tiene prioridad',
    env: { ua: ANDROID_UA, nativeAbis: 'arm64-v8a,armeabi-v7a,armeabi' },
    expect: { abi: 'arm64-v8a', source: 'native', isAndroid: true }
  },
  {
    name: 'Puente nativo x86_64 (emulador)',
    env: { ua: ANDROID_UA, nativeAbis: 'x86_64,x86_64' },
    expect: { abi: 'x86_64', source: 'native', isAndroid: true }
  },
  {
    name: 'User-Agent con armv7 explícito',
    env: { ua: ANDROID_UA_ARMV7 },
    expect: { abi: 'armeabi-v7a', source: 'ua', isAndroid: true }
  },
  {
    name: 'Renderer de emulador (x86_64)',
    env: { ua: ANDROID_UA, renderer: 'Android Emulator (amd64)' },
    expect: { abi: 'x86_64', source: 'renderer', isAndroid: true }
  },
  {
    name: 'Renderer de SoC ARM (Adreno)',
    env: { ua: ANDROID_UA, renderer: 'Adreno (TM) 730' },
    expect: { abi: 'arm64-v8a', source: 'renderer', isAndroid: true }
  },
  {
    name: 'iPhone → universal (guía PWA, no APK)',
    env: { ua: IOS_UA, uaData: { platform: 'iOS' } },
    expect: { abi: 'universal', isIOS: true, isAndroid: false }
  },
  {
    name: 'Escritorio → universal',
    env: { ua: DESKTOP_UA, uaData: { platform: 'Windows' } },
    expect: { abi: 'universal', isAndroid: false }
  }
];

const assets = {
  'arm64-v8a': 'app-release-arm64-v8a.apk',
  'armeabi-v7a': 'app-release-armeabi-v7a.apk',
  'x86_64': 'app-release-x86_64.apk',
  'x86': 'app-release-x86.apk',
  'universal': 'app-release-signed.apk'
};

let failed = 0;
for (const testCase of cases) {
  const got = arch.detect(testCase.env);
  const problems = [];
  for (const [key, expected] of Object.entries(testCase.expect)) {
    if (got[key] !== expected) problems.push(`${key}: esperado ${expected}, obtenido ${got[key]}`);
  }
  const expectedAsset = assets[got.abi];
  if (arch.assetNameForAbi(got.abi) !== expectedAsset) {
    problems.push(`asset: esperado ${expectedAsset}, obtenido ${arch.assetNameForAbi(got.abi)}`);
  }
  if (problems.length) {
    failed++;
    console.error(`✗ ${testCase.name}`);
    for (const problem of problems) console.error(`    - ${problem}`);
  } else {
    console.log(`✓ ${testCase.name} → ${got.abi} (${got.source})`);
  }
}

console.log(`\napk-arch: ${cases.length - failed}/${cases.length} casos OK`);
if (failed) process.exit(1);
