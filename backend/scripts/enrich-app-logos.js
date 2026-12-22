/**
 * enrich-app-logos.js — Busca y aplica el logo REAL a las apps Open Source
 * Módulo: Catálogo Open Source · CodeHub v3
 * ─────────────────────────────────────────────────────────────────
 * DISPARO UNIVERSAL: no es solo una corrección puntual. Recorre TODAS las
 * apps con `source_repo` que NO tienen un logo oficial (imagen vacía o la
 * portada social del repo opengraph.githubassets.com) — sean las que ya
 * existen o las que se agreguen a futuro. Las que ya tienen un logo local
 * (/img/...) o una URL externa elegida a mano se dejan intactas.
 *
 * Para cada candidata intenta en orden:
 *   1) fastlane/metadata/android/.../images/icon.png o .webp
 *   2) mipmap-{densidad}/ic_launcher(_round).png o .webp del Android module
 *   3) drawable-nodpi/ic_launcher.png o .webp
 *
 * No utiliza avatares de GitHub: si no hay un icono de la app en su repo,
 * conserva la portada de respaldo para evitar mostrar una imagen ajena.
 *
 * El logo encontrado se sube a img/opensource/{appId}.png en GitHub y se
 * actualiza `imagen` en MongoDB a la ruta local. Es idempotente: si ya se
 * aplicó, la app ya tiene /img/ y se saltea.
 *
 * Uso:
 *   MONGODB_URI=... GITHUB_TOKEN=... node backend/scripts/enrich-app-logos.js
 *
 * GITHUB_TOKEN: Personal Access Token con permiso de contenido en el repo
 * (para subir los PNG). El token automático de GitHub Actions (secrets.GITHUB_TOKEN)
 * funciona si el workflow declara `permissions: contents: write`.
 *
 * DRY_RUN=1: solo descubre y reporta, no sube ni modifica la DB.
 */

'use strict';

const mongoose = require('mongoose');

const MONGODB_URI  = process.env.MONGODB_URI;
const GITHUB_TOKEN = process.env.GITHUB_TOKEN || null;
const DRY_RUN      = process.env.DRY_RUN === '1';

if (!MONGODB_URI) {
  console.error('❌ Falta MONGODB_URI en el entorno.');
  process.exit(1);
}

const GITHUB_OWNER  = process.env.GITHUB_OWNER  || 'wilson360-labs';
const GITHUB_REPO   = process.env.GITHUB_REPO   || 'CodeHub';
const GITHUB_BRANCH = process.env.GITHUB_BRANCH || 'main';

const App = mongoose.models.App || mongoose.model('App', new mongoose.Schema({
  appId: String, nombre: String, descripcion: String, version: String,
  tag: String, changelog: String, imagen: String, categoria: String,
  verified: Boolean, enlace: String, plugin_enlace: String,
  tutorial_url: String, source_repo: String,
  updatedAt: Date, createdAt: Date,
}, { strict: false }));

// Logo oficial local o URL externa elegida a mano → no se toca.
function hasOfficialImage(img) {
  if (!img) return false;
  const v = String(img).trim();
  return /^\/img\//.test(v) || /^https?:\/\//i.test(v);
}

function ghHeaders(extra = {}) {
  return { Accept: 'application/vnd.github+json', ...(GITHUB_TOKEN ? { Authorization: `Bearer ${GITHUB_TOKEN}` } : {}), ...extra };
}

// Info del repo: rama default y tipo de dueño (org vs usuario).
async function fetchRepoInfo(owner, repo) {
  try {
    const r = await fetch(`https://api.github.com/repos/${owner}/${repo}`, { headers: ghHeaders() });
    if (!r.ok) return null;
    return await r.json();
  } catch { return null; }
}

// Iconos reales Fastlane / launcher, priorizando la rama default.
async function findRepoIcon(owner, repo, defaultBranch) {
  const branches = [defaultBranch, 'main', 'master'].filter(Boolean);
  const directPaths = [
    'fastlane/metadata/android/en-US/images/icon.png',
    'fastlane/metadata/android/en-US/images/icon.webp',
    'metadata/android/en-US/images/icon.png',
    'metadata/android/en-US/images/icon.webp',
    'app/src/main/res/mipmap-xxxhdpi/ic_launcher.png',
    'app/src/main/res/mipmap-xxxhdpi/ic_launcher.webp',
    'app/src/main/res/mipmap-xxhdpi/ic_launcher.png',
    'app/src/main/res/mipmap-xxhdpi/ic_launcher.webp',
    'app/src/main/res/mipmap-xhdpi/ic_launcher.png',
    'app/src/main/res/mipmap-xhdpi/ic_launcher.webp',
  ];

  for (const branch of branches) {
    for (const repoPath of directPaths) {
      try {
        const response = await fetch(`https://raw.githubusercontent.com/${owner}/${repo}/${branch}/${repoPath}`, {
          headers: { 'User-Agent': 'CodeHub-IconBot' },
          signal: AbortSignal.timeout(12000),
        });
        if (!response.ok) continue;
        const buffer = Buffer.from(await response.arrayBuffer());
        const ext = imageExtension(buffer);
        if (ext) return { buffer, ext, source: repoPath };
      } catch { /* intenta otra ruta */ }
    }

    try {
      const treeResponse = await fetch(`https://api.github.com/repos/${owner}/${repo}/git/trees/${branch}?recursive=1`, {
        headers: ghHeaders(),
        signal: AbortSignal.timeout(15000),
      });
      if (!treeResponse.ok) continue;
      const tree = await treeResponse.json();
      if (!Array.isArray(tree.tree)) continue;
      const candidates = tree.tree
        .filter(item => item.type === 'blob' && /\.(?:png|webp)$/i.test(item.path))
        .map(item => item.path)
        .filter(repoPath => /(?:^|\/)fastlane\/metadata\/android\/[^/]+\/images\/icon\.(?:png|webp)$/i.test(repoPath)
          || /(?:^|\/)metadata\/android\/[^/]+\/images\/icon\.(?:png|webp)$/i.test(repoPath)
          || /(?:^|\/)res\/mipmap-(?:xxxhdpi|xxhdpi|xhdpi|hdpi|mdpi)\/ic_launcher(?:_round)?\.(?:png|webp)$/i.test(repoPath)
          || /(?:^|\/)res\/drawable-nodpi\/ic_launcher(?:_round)?\.(?:png|webp)$/i.test(repoPath))
        .sort((a, b) => {
          const rank = value => /fastlane\/metadata\/android\/en-US\/images\/icon/i.test(value) ? 0
            : /(?:fastlane\/)?metadata\/android\/[^/]+\/images\/icon/i.test(value) ? 1
              : /mipmap-xxxhdpi/i.test(value) ? 2 : /mipmap-xxhdpi/i.test(value) ? 3
                : /mipmap-xhdpi/i.test(value) ? 4 : /mipmap-hdpi/i.test(value) ? 5 : 6;
          return rank(a) - rank(b);
        });
      for (const repoPath of candidates) {
        try {
          const response = await fetch(`https://raw.githubusercontent.com/${owner}/${repo}/${branch}/${repoPath}`, {
            headers: { 'User-Agent': 'CodeHub-IconBot' },
            signal: AbortSignal.timeout(12000),
          });
          if (!response.ok) continue;
          const buffer = Buffer.from(await response.arrayBuffer());
          const ext = imageExtension(buffer);
          if (ext) return { buffer, ext, source: repoPath };
        } catch { /* intenta el siguiente icono */ }
      }
    } catch { /* prueba otra rama */ }
  }
  return null;
}

async function ghUploadFile(filePath, content) {
  let sha;
  try {
    const g = await fetch(`https://api.github.com/repos/${GITHUB_OWNER}/${GITHUB_REPO}/contents/${filePath}?ref=${GITHUB_BRANCH}`, { headers: ghHeaders() });
    if (g.ok) sha = (await g.json()).sha;
  } catch { /* archivo nuevo */ }

  const body = JSON.stringify({
    message: `img: logo ${filePath}`,
    content: Buffer.from(content).toString('base64'),
    branch: GITHUB_BRANCH,
    ...(sha ? { sha } : {}),
  });
  const r = await fetch(`https://api.github.com/repos/${GITHUB_OWNER}/${GITHUB_REPO}/contents/${filePath}`, {
    method: 'PUT',
    headers: ghHeaders({ 'Content-Type': 'application/json' }),
    body,
  });
  if (!r.ok) {
    const d = await r.json().catch(() => ({}));
    throw new Error(`GitHub PUT ${filePath} → ${r.status} ${d.message || ''}`);
  }
  return true;
}

// Candidatas: apps open source cuyo logo NO es oficial — vacío, '#' o la
// portada del repo (opengraph). Cualquier app nueva sembrada con source_repo
// e imagen opengraph/ vacía entra sola la próxima vez que se dispare.
const NO_LOGO_RE = /opengraph\.githubassets\.com|placehold\.co|via\.placeholder\.com|dummyimage\.com/i;
const MAX_ICON_BYTES = 4 * 1024 * 1024;

function imageExtension(buffer) {
  if (!buffer || buffer.length < 12 || buffer.length > MAX_ICON_BYTES) return null;
  if (buffer.subarray(0, 8).equals(Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]))) return '.png';
  if (buffer.toString('ascii', 0, 4) === 'RIFF' && buffer.toString('ascii', 8, 12) === 'WEBP') return '.webp';
  return null;
}

(async () => {
  await mongoose.connect(MONGODB_URI, { serverSelectionTimeoutMS: 8000 });
  console.log('✅ Conectado a MongoDB');

  const all = await App.find({ source_repo: { $ne: null } }).lean();
  const candidates = all.filter(a => !hasOfficialImage(a.imagen) || NO_LOGO_RE.test(a.imagen || ''));
  console.log(`🔎 ${candidates.length} app(s) sin logo oficial de ${all.length} open source — buscando logo real...`);

  let encontradas = 0, aplicadas = 0, fallidas = 0, saltadas = 0;

  for (const app of candidates) {
    const [owner, repo] = (app.source_repo || '').split('/');
    const appId = app.appId;
    try {
      if (!owner || !repo) throw new Error('source_repo inválido');

      const info = await fetchRepoInfo(owner, repo);
      const defaultBranch = info?.default_branch;

      const icon = await findRepoIcon(owner, repo, defaultBranch);
      if (!icon) {
        const motivo = !info ? 'repo no accesible' : 'sin un icono de app disponible en Fastlane o recursos launcher';
        console.log(`⏭️  ${app.nombre}: ${motivo}`);
        saltadas++;
        continue;
      }
      encontradas++;

      const targetPath = `img/opensource/${appId}${icon.ext}`;
      const localImagen = `/${targetPath}`;

      if (DRY_RUN) {
        console.log(`⏭️  [dry-run] ${app.nombre}: logo en ${icon.source} → ${localImagen}`);
        continue;
      }

      await ghUploadFile(targetPath, icon.buffer);
      await App.updateOne({ appId }, { $set: { imagen: localImagen, updatedAt: new Date() } });
      aplicadas++;
      console.log(`✅ ${app.nombre}: ${icon.source} → ${localImagen}`);
    } catch (err) {
      fallidas++;
      console.error(`❌ ${app.nombre} (${app.source_repo}):`, err.message);
    }
    await new Promise(r => setTimeout(r, 600));
  }

  const summary = `✅ Listo — ${encontradas} logo(s) encontrado(s), ${DRY_RUN ? 0 : aplicadas} aplicado(s), ${saltadas} sin recurso oficial disponible, ${fallidas} error(es) de ${candidates.length}.`;
  console.log(`\n${summary}`);
  if (process.env.GITHUB_STEP_SUMMARY) {
    require('fs').appendFileSync(process.env.GITHUB_STEP_SUMMARY,
      `## Búsqueda de logos de CodeHub\n\n- Candidatas: ${candidates.length}\n- Logos encontrados: ${encontradas}\n- Logos aplicados: ${DRY_RUN ? 0 : aplicadas}\n- Sin icono oficial en el repo: ${saltadas}\n- Errores: ${fallidas}\n`);
  }
  await mongoose.disconnect();
  if (fallidas > 0) process.exitCode = 1;
})().catch(err => { console.error('❌ Error fatal:', err); process.exit(1); });
