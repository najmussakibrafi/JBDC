/**
 * VOICEBRIDGE REST API Server — MySQL 8.0 (Workbench) Edition
 * Connects the Android app (offline-first SQLite) directly to your PC's MySQL 8.0 server
 * so every profile, custom phrase, favorite, and spoken sentence appears live in MySQL Workbench.
 *
 * Config is loaded from backend/.env (or environment variables):
 *   MYSQL_HOST=127.0.0.1
 *   MYSQL_PORT=3306
 *   MYSQL_USER=root
 *   MYSQL_PASSWORD=<your-mysql-password>
 *   MYSQL_DATABASE=voicebridge_db
 *   PORT=8080
 */
'use strict';

const fs = require('node:fs');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');
const { URL } = require('node:url');
const mysql = require('mysql2/promise');

// Lightweight .env loader (no extra packages needed)
function loadDotEnv(envPath) {
  if (!fs.existsSync(envPath)) return;
  const lines = fs.readFileSync(envPath, 'utf8').split(/\r?\n/);
  for (const raw of lines) {
    const line = raw.trim();
    if (!line || line.startsWith('#')) continue;
    const eq = line.indexOf('=');
    if (eq <= 0) continue;
    const key = line.slice(0, eq).trim();
    let val = line.slice(eq + 1).trim();
    if ((val.startsWith('"') && val.endsWith('"')) || (val.startsWith("'") && val.endsWith("'"))) {
      val = val.slice(1, -1);
    }
    if (process.env[key] === undefined) process.env[key] = val;
  }
}
loadDotEnv(path.join(__dirname, '.env'));

const PORT = parseInt(process.env.PORT || '8080', 10);
const API_TOKEN = (process.env.API_TOKEN || '').trim();
const MYSQL_HOST = process.env.MYSQL_HOST || '127.0.0.1';
const MYSQL_PORT = parseInt(process.env.MYSQL_PORT || '3306', 10);
const MYSQL_USER = process.env.MYSQL_USER || 'root';
const MYSQL_PASSWORD = process.env.MYSQL_PASSWORD ?? '';
const MYSQL_DATABASE = process.env.MYSQL_DATABASE || 'voicebridge';
const MAX_BODY_BYTES = 2 * 1024 * 1024; // 2 MB

let pool = null;

async function initMySql() {
  // 1. Ensure database exists first
  const bootstrap = await mysql.createConnection({
    host: MYSQL_HOST,
    port: MYSQL_PORT,
    user: MYSQL_USER,
    password: MYSQL_PASSWORD,
    charset: 'utf8mb4',
    allowPublicKeyRetrieval: true,
  });
  await bootstrap.query(
    `CREATE DATABASE IF NOT EXISTS \`${MYSQL_DATABASE.replace(/`/g, '')}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci`
  );
  await bootstrap.end();

  // 2. Open pooled connection to voicebridge_db
  pool = mysql.createPool({
    host: MYSQL_HOST,
    port: MYSQL_PORT,
    user: MYSQL_USER,
    password: MYSQL_PASSWORD,
    database: MYSQL_DATABASE,
    charset: 'utf8mb4',
    allowPublicKeyRetrieval: true,
    waitForConnections: true,
    connectionLimit: 10,
    queueLimit: 0,
  });

  // 3. Ensure all relational InnoDB tables exist
  await pool.query(`
    CREATE TABLE IF NOT EXISTS user_profiles (
      device_id VARCHAR(128) NOT NULL PRIMARY KEY,
      name VARCHAR(120) NOT NULL DEFAULT '',
      blood_group VARCHAR(16) NOT NULL DEFAULT '',
      health_notes VARCHAR(255) NOT NULL DEFAULT '',
      emergency_phone VARCHAR(40) NOT NULL DEFAULT '',
      speech_rate FLOAT NOT NULL DEFAULT 0.92,
      updated_at BIGINT NOT NULL DEFAULT 0,
      created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
      last_synced_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  `);

  await pool.query(`
    CREATE TABLE IF NOT EXISTS custom_phrases (
      device_id VARCHAR(128) NOT NULL,
      client_id VARCHAR(128) NOT NULL,
      label VARCHAR(200) NOT NULL,
      sentence TEXT NOT NULL,
      category VARCHAR(64) NOT NULL DEFAULT 'personal',
      created_at BIGINT NOT NULL,
      updated_at BIGINT NOT NULL,
      is_deleted TINYINT(1) NOT NULL DEFAULT 0,
      PRIMARY KEY (device_id, client_id),
      INDEX idx_phrases_device_time (device_id, is_deleted, created_at DESC),
      CONSTRAINT fk_phrases_device FOREIGN KEY (device_id)
        REFERENCES user_profiles(device_id) ON DELETE CASCADE
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  `);

  await pool.query(`
    CREATE TABLE IF NOT EXISTS favorites (
      device_id VARCHAR(128) NOT NULL,
      tile_label VARCHAR(160) NOT NULL,
      sentence TEXT NOT NULL,
      photo_path VARCHAR(255) NOT NULL DEFAULT '',
      created_at BIGINT NOT NULL,
      updated_at BIGINT NOT NULL,
      is_deleted TINYINT(1) NOT NULL DEFAULT 0,
      PRIMARY KEY (device_id, tile_label),
      INDEX idx_favorites_device_time (device_id, is_deleted, updated_at DESC),
      CONSTRAINT fk_favorites_device FOREIGN KEY (device_id)
        REFERENCES user_profiles(device_id) ON DELETE CASCADE
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  `);

  await pool.query(`
    CREATE TABLE IF NOT EXISTS speech_history (
      device_id VARCHAR(128) NOT NULL,
      client_id VARCHAR(128) NOT NULL,
      label VARCHAR(160) NOT NULL DEFAULT '',
      sentence TEXT NOT NULL,
      photo_path VARCHAR(255) NOT NULL DEFAULT '',
      source VARCHAR(48) NOT NULL DEFAULT 'tile',
      spoken_at BIGINT NOT NULL,
      PRIMARY KEY (device_id, client_id),
      INDEX idx_history_device_time (device_id, spoken_at DESC),
      CONSTRAINT fk_history_device FOREIGN KEY (device_id)
        REFERENCES user_profiles(device_id) ON DELETE CASCADE
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  `);
}

function sendJson(res, status, obj) {
  const body = JSON.stringify(obj);
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(body, 'utf8'),
    'Access-Control-Allow-Origin': '*',
    'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE, OPTIONS',
    'Access-Control-Allow-Headers': 'Content-Type, Authorization, X-Device-Id',
  });
  res.end(body);
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on('data', (chunk) => {
      size += chunk.length;
      if (size > MAX_BODY_BYTES) {
        reject(new Error('Payload too large'));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      const raw = Buffer.concat(chunks).toString('utf8').trim();
      if (!raw) return resolve({});
      try {
        resolve(JSON.parse(raw));
      } catch {
        reject(new Error('Invalid JSON payload'));
      }
    });
    req.on('error', reject);
  });
}

function isAuthorized(req) {
  if (!API_TOKEN) return true;
  return (req.headers.authorization || '') === `Bearer ${API_TOKEN}`;
}

async function ensureDeviceRow(conn, deviceId) {
  await conn.execute(
    `INSERT IGNORE INTO user_profiles (device_id) VALUES (?)`,
    [deviceId]
  );
}

async function upsertProfile(conn, deviceId, p) {
  await ensureDeviceRow(conn, deviceId);
  if (!p || typeof p !== 'object') return;
  const incomingUpdated = Number(p.updatedAt || Date.now());
  const [rows] = await conn.execute(
    'SELECT updated_at FROM user_profiles WHERE device_id = ?',
    [deviceId]
  );
  const existingUpdated = rows.length ? Number(rows[0].updated_at || 0) : -1;
  if (incomingUpdated >= existingUpdated) {
    await conn.execute(
      `INSERT INTO user_profiles (device_id, name, blood_group, health_notes, emergency_phone, speech_rate, updated_at)
       VALUES (?, ?, ?, ?, ?, ?, ?)
       ON DUPLICATE KEY UPDATE
         name = VALUES(name),
         blood_group = VALUES(blood_group),
         health_notes = VALUES(health_notes),
         emergency_phone = VALUES(emergency_phone),
         speech_rate = VALUES(speech_rate),
         updated_at = VALUES(updated_at)`,
      [
        deviceId,
        String(p.name || ''),
        String(p.bloodGroup ?? p.blood ?? ''),
        String(p.healthNotes ?? p.health ?? ''),
        String(p.emergencyPhone ?? p.phone ?? ''),
        Number(p.speechRate || 0.92),
        incomingUpdated,
      ]
    );
  }
}

async function upsertPhrases(conn, deviceId, list) {
  if (!Array.isArray(list) || !list.length) return;
  await ensureDeviceRow(conn, deviceId);
  for (const item of list) {
    if (!item || !item.clientId) continue;
    const now = Date.now();
    const updatedAt = Number(item.updatedAt || item.createdAt || now);
    const createdAt = Number(item.createdAt || updatedAt);
    const [rows] = await conn.execute(
      'SELECT updated_at FROM custom_phrases WHERE device_id = ? AND client_id = ?',
      [deviceId, String(item.clientId)]
    );
    const existingUpdated = rows.length ? Number(rows[0].updated_at || 0) : -1;
    if (updatedAt >= existingUpdated) {
      await conn.execute(
        `INSERT INTO custom_phrases (device_id, client_id, label, sentence, category, created_at, updated_at, is_deleted)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?)
         ON DUPLICATE KEY UPDATE
           label = VALUES(label),
           sentence = VALUES(sentence),
           category = VALUES(category),
           updated_at = VALUES(updated_at),
           is_deleted = VALUES(is_deleted)`,
        [
          deviceId,
          String(item.clientId),
          String(item.label || item.sentence || ''),
          String(item.sentence || ''),
          String(item.category || 'personal'),
          createdAt,
          updatedAt,
          item.deleted ? 1 : 0,
        ]
      );
    }
  }
}

async function upsertFavorites(conn, deviceId, list) {
  if (!Array.isArray(list) || !list.length) return;
  await ensureDeviceRow(conn, deviceId);
  for (const item of list) {
    if (!item || !item.tileLabel) continue;
    const now = Date.now();
    const updatedAt = Number(item.updatedAt || item.createdAt || now);
    const createdAt = Number(item.createdAt || updatedAt);
    const [rows] = await conn.execute(
      'SELECT updated_at FROM favorites WHERE device_id = ? AND tile_label = ?',
      [deviceId, String(item.tileLabel)]
    );
    const existingUpdated = rows.length ? Number(rows[0].updated_at || 0) : -1;
    if (updatedAt >= existingUpdated) {
      await conn.execute(
        `INSERT INTO favorites (device_id, tile_label, sentence, photo_path, created_at, updated_at, is_deleted)
         VALUES (?, ?, ?, ?, ?, ?, ?)
         ON DUPLICATE KEY UPDATE
           sentence = VALUES(sentence),
           photo_path = VALUES(photo_path),
           updated_at = VALUES(updated_at),
           is_deleted = VALUES(is_deleted)`,
        [
          deviceId,
          String(item.tileLabel),
          String(item.sentence || ''),
          String(item.photoPath || ''),
          createdAt,
          updatedAt,
          item.deleted ? 1 : 0,
        ]
      );
    }
  }
}

async function upsertHistory(conn, deviceId, list) {
  if (!Array.isArray(list) || !list.length) return;
  await ensureDeviceRow(conn, deviceId);
  for (const item of list) {
    if (!item || !item.clientId || !item.sentence) continue;
    await conn.execute(
      `INSERT IGNORE INTO speech_history (device_id, client_id, label, sentence, photo_path, source, spoken_at)
       VALUES (?, ?, ?, ?, ?, ?, ?)`,
      [
        deviceId,
        String(item.clientId),
        String(item.label || ''),
        String(item.sentence),
        String(item.photoPath || ''),
        String(item.source || 'tile'),
        Number(item.spokenAt || Date.now()),
      ]
    );
  }
}

async function getUserState(deviceId) {
  const [pRows] = await pool.execute('SELECT * FROM user_profiles WHERE device_id = ?', [deviceId]);
  const [phraseRows] = await pool.execute(
    'SELECT * FROM custom_phrases WHERE device_id = ? ORDER BY created_at DESC',
    [deviceId]
  );
  const [favRows] = await pool.execute(
    'SELECT * FROM favorites WHERE device_id = ? ORDER BY updated_at DESC',
    [deviceId]
  );
  const [histRows] = await pool.execute(
    'SELECT * FROM speech_history WHERE device_id = ? ORDER BY spoken_at DESC LIMIT 200',
    [deviceId]
  );

  const p = pRows[0];
  return {
    deviceId,
    serverTime: Date.now(),
    profile: p ? {
      deviceId: p.device_id,
      name: p.name,
      bloodGroup: p.blood_group,
      healthNotes: p.health_notes,
      emergencyPhone: p.emergency_phone,
      speechRate: Number(p.speech_rate),
      updatedAt: Number(p.updated_at),
    } : null,
    phrases: phraseRows.map((r) => ({
      clientId: r.client_id,
      label: r.label,
      sentence: r.sentence,
      category: r.category,
      createdAt: Number(r.created_at),
      updatedAt: Number(r.updated_at),
      deleted: Number(r.is_deleted) === 1,
    })),
    favorites: favRows.map((r) => ({
      tileLabel: r.tile_label,
      sentence: r.sentence,
      photoPath: r.photo_path,
      createdAt: Number(r.created_at),
      updatedAt: Number(r.updated_at),
      deleted: Number(r.is_deleted) === 1,
    })),
    history: histRows.map((r) => ({
      clientId: r.client_id,
      label: r.label,
      sentence: r.sentence,
      photoPath: r.photo_path,
      source: r.source,
      spokenAt: Number(r.spoken_at),
    })),
  };
}

function escapeHtml(s) {
  return String(s ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

async function renderDashboardHtml() {
  const [profiles] = await pool.execute('SELECT * FROM user_profiles ORDER BY updated_at DESC');
  const [phrases] = await pool.execute('SELECT * FROM custom_phrases WHERE is_deleted = 0 ORDER BY created_at DESC LIMIT 100');
  const [favorites] = await pool.execute('SELECT * FROM favorites WHERE is_deleted = 0 ORDER BY updated_at DESC LIMIT 100');
  const [history] = await pool.execute('SELECT * FROM speech_history ORDER BY spoken_at DESC LIMIT 100');
  const fmtTime = (ms) => Number(ms) ? new Date(Number(ms)).toLocaleString() : '—';

  const makeTable = (cols, rows) => {
    if (!rows.length) return '<p class="empty">No records yet — tap tiles or save profile in the Android app.</p>';
    return `<table><thead><tr>${cols.map((c) => `<th>${escapeHtml(c)}</th>`).join('')}</tr></thead><tbody>`
      + rows.map((r) => `<tr>${r.map((v) => `<td>${escapeHtml(v)}</td>`).join('')}</tr>`).join('')
      + '</tbody></table>';
  };

  return `<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>VOICEBRIDGE — Live MySQL 8.0 & REST API Dashboard</title>
<style>
  :root{--bg:#060A13;--card:#0D1526;--line:#1E2E4A;--teal:#14B8A6;--sky:#38BDF8;--gold:#F59E0B;--ok:#10B981;--ink:#F8FAFC;--muted:#94A3B8}
  *{box-sizing:border-box}
  body{font-family:system-ui,-apple-system,"Segoe UI",sans-serif;background:radial-gradient(640px 360px at 10% -5%,rgba(14,165,233,.16),transparent 65%),radial-gradient(560px 320px at 95% 5%,rgba(20,184,166,.14),transparent 65%),var(--bg);color:var(--ink);margin:0;padding:28px 20px}
  .wrap{max-width:1120px;margin:0 auto}
  .top{display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:14px;margin-bottom:24px;padding:18px 22px;background:var(--card);border:1px solid var(--line);border-radius:20px}
  .brand{display:flex;align-items:center;gap:14px}
  .mark{width:46px;height:46px;border-radius:14px;background:linear-gradient(135deg,var(--teal),var(--sky),#2563EB);display:flex;align-items:center;justify-content:center;font-weight:900;font-size:1.1rem;box-shadow:0 8px 24px rgba(14,165,233,.32)}
  .badge{display:inline-flex;align-items:center;gap:8px;background:rgba(16,185,129,.14);color:#6EE7B7;border:1px solid rgba(16,185,129,.45);padding:8px 14px;border-radius:999px;font-weight:700;font-size:.9rem}
  .dot{width:8px;height:8px;border-radius:50%;background:#10B981;box-shadow:0 0 10px #10B981}
  .cards{display:grid;grid-template-columns:repeat(auto-fit,minmax(200px,1fr));gap:14px;margin-bottom:24px}
  .card{background:var(--card);border:1px solid var(--line);border-radius:18px;padding:18px;position:relative;overflow:hidden}
  .card::before{content:"";position:absolute;left:0;right:0;top:0;height:3px;background:linear-gradient(90deg,var(--teal),var(--sky))}
  .card small{color:var(--muted);display:block;font-weight:600;letter-spacing:.03em;text-transform:uppercase;font-size:.76rem}
  .card strong{font-size:2rem;display:block;margin-top:6px;color:#fff}
  .endpoints{display:flex;flex-wrap:wrap;gap:8px;margin-bottom:24px}
  .ep{background:#0A1220;border:1px solid var(--line);border-radius:10px;padding:7px 11px;font-size:.82rem;color:#CBD5E1}
  .ep b{color:var(--teal);margin-right:4px}
  h2{margin:26px 0 10px;color:#E2E8F0;font-size:1.05rem;display:flex;align-items:center;gap:8px}
  table{width:100%;border-collapse:collapse;background:var(--card);border-radius:16px;overflow:hidden;border:1px solid var(--line)}
  th,td{padding:11px 14px;text-align:left;border-bottom:1px solid rgba(30,46,74,.65);font-size:.92rem}
  th{background:#111D33;color:#7DD3FC;font-weight:700;font-size:.82rem;text-transform:uppercase;letter-spacing:.04em}
  tr:last-child td{border-bottom:none}
  .empty{color:var(--muted);background:var(--card);padding:16px;border-radius:14px;border:1px dashed var(--line)}
  .btn{background:linear-gradient(135deg,#0D9488,#0284C7);color:#fff;border:none;padding:9px 16px;border-radius:11px;font-weight:700;cursor:pointer}
  code{background:#111E36;padding:3px 7px;border-radius:7px;color:#7DD3FC;border:1px solid var(--line)}
</style>
</head>
<body><div class="wrap">
  <div class="top">
    <div class="brand">
      <div class="mark">VB</div>
      <div>
        <h1 style="margin:0;font-size:1.35rem;letter-spacing:.02em">VOICEBRIDGE — Live MySQL 8.0 &amp; REST API</h1>
        <p style="margin:5px 0 0;color:#94A3B8;font-size:.9rem">MySQL Workbench: <code>${escapeHtml(MYSQL_HOST)}:${MYSQL_PORT} / ${escapeHtml(MYSQL_DATABASE)}</code> · User: <code>${escapeHtml(MYSQL_USER)}</code> · <a style="color:#38BDF8;text-decoration:none" href="/api/health">/api/health</a> · <a style="color:#38BDF8;text-decoration:none" href="/api/stats">/api/stats</a></p>
      </div>
    </div>
    <div style="display:flex;gap:10px;align-items:center;flex-wrap:wrap">
      <span class="badge"><span class="dot"></span>MySQL 8.0 Live · Port ${PORT}</span>
      <button class="btn" onclick="location.reload()">Refresh Now</button>
    </div>
  </div>
  <div class="cards">
    <div class="card"><small>user_profiles</small><strong>${profiles.length}</strong></div>
    <div class="card"><small>custom_phrases</small><strong>${phrases.length}</strong></div>
    <div class="card"><small>favorites</small><strong>${favorites.length}</strong></div>
    <div class="card"><small>speech_history</small><strong>${history.length}</strong></div>
  </div>
  <div class="endpoints">
    <span class="ep"><b>GET</b>/api/health</span>
    <span class="ep"><b>GET</b>/api/stats</span>
    <span class="ep"><b>POST</b>/api/users/:id/sync</span>
    <span class="ep"><b>GET/PUT</b>/api/users/:id/profile</span>
    <span class="ep"><b>GET/POST/DEL</b>/api/users/:id/phrases</span>
    <span class="ep"><b>GET/POST</b>/api/users/:id/favorites</span>
    <span class="ep"><b>GET/POST</b>/api/users/:id/history</span>
  </div>
  <h2>1. user_profiles</h2>
  ${makeTable(['device_id', 'name', 'blood_group', 'health_notes', 'emergency_phone', 'updated_at'],
    profiles.map((p) => [p.device_id, p.name || '—', p.blood_group || '—', p.health_notes || '—', p.emergency_phone || '—', fmtTime(p.updated_at)]))}
  <h2>2. custom_phrases</h2>
  ${makeTable(['device_id', 'label', 'sentence', 'category', 'created_at'],
    phrases.map((p) => [p.device_id, p.label, p.sentence, p.category, fmtTime(p.created_at)]))}
  <h2>3. favorites</h2>
  ${makeTable(['device_id', 'tile_label', 'sentence', 'photo_path', 'updated_at'],
    favorites.map((f) => [f.device_id, f.tile_label, f.sentence, f.photo_path, fmtTime(f.updated_at)]))}
  <h2>4. speech_history (Latest 100)</h2>
  ${makeTable(['device_id', 'label', 'sentence', 'source', 'spoken_at'],
    history.map((h) => [h.device_id, h.label || '—', h.sentence, h.source, fmtTime(h.spoken_at)]))}
</div>
<script>setTimeout(() => location.reload(), 6000);</script>
</body></html>`;
}

const server = http.createServer(async (req, res) => {
  try {
    if (req.method === 'OPTIONS') {
      res.writeHead(204, {
        'Access-Control-Allow-Origin': '*',
        'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE, OPTIONS',
        'Access-Control-Allow-Headers': 'Content-Type, Authorization, X-Device-Id',
      });
      return res.end();
    }

    const url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
    const pathname = url.pathname;

    if (req.method === 'GET' && (pathname === '/' || pathname === '/dashboard')) {
      const html = await renderDashboardHtml();
      res.writeHead(200, {
        'Content-Type': 'text/html; charset=utf-8',
        'Content-Length': Buffer.byteLength(html, 'utf8'),
      });
      return res.end(html);
    }

    if (req.method === 'GET' && pathname === '/api/health') {
      const [verRows] = await pool.query('SELECT VERSION() AS version, @@port AS port, DATABASE() AS db');
      return sendJson(res, 200, {
        ok: true,
        service: 'VOICEBRIDGE MySQL REST API',
        database: `MySQL ${verRows[0].version} (${verRows[0].db})`,
        mysqlHost: MYSQL_HOST,
        mysqlPort: Number(verRows[0].port),
        authRequired: Boolean(API_TOKEN),
        timestamp: Date.now(),
      });
    }

    if (req.method === 'GET' && pathname === '/api/stats') {
      const [[p]] = await pool.query('SELECT COUNT(*) AS c FROM user_profiles');
      const [[ph]] = await pool.query('SELECT COUNT(*) AS c FROM custom_phrases WHERE is_deleted = 0');
      const [[f]] = await pool.query('SELECT COUNT(*) AS c FROM favorites WHERE is_deleted = 0');
      const [[h]] = await pool.query('SELECT COUNT(*) AS c FROM speech_history');
      const [latest] = await pool.query(
        'SELECT label, sentence, source, spoken_at FROM speech_history ORDER BY spoken_at DESC LIMIT 10'
      );
      return sendJson(res, 200, {
        ok: true,
        mysql: { host: MYSQL_HOST, port: MYSQL_PORT, database: MYSQL_DATABASE },
        counts: {
          user_profiles: Number(p.c),
          custom_phrases: Number(ph.c),
          favorites: Number(f.c),
          speech_history: Number(h.c),
        },
        latestSpeech: latest,
        timestamp: Date.now(),
      });
    }

    if (!isAuthorized(req)) {
      return sendJson(res, 401, { ok: false, error: 'Unauthorized: invalid Bearer token' });
    }

    const match = pathname.match(/^\/api\/users\/([^/]+)\/(sync|profile|phrases|favorites|history)(?:\/([^/]+))?$/);
    if (!match) {
      return sendJson(res, 404, { ok: false, error: 'Endpoint not found' });
    }

    const deviceId = decodeURIComponent(match[1]);
    const resource = match[2];
    const itemId = match[3] ? decodeURIComponent(match[3]) : null;

    if (resource === 'sync') {
      if (req.method === 'GET') {
        return sendJson(res, 200, { ok: true, ...(await getUserState(deviceId)) });
      }
      if (req.method === 'POST') {
        const body = await readJsonBody(req);
        const conn = await pool.getConnection();
        try {
          await conn.beginTransaction();
          await ensureDeviceRow(conn, deviceId);
          if (body.profile) await upsertProfile(conn, deviceId, body.profile);
          if (body.phrases) await upsertPhrases(conn, deviceId, body.phrases);
          if (body.favorites) await upsertFavorites(conn, deviceId, body.favorites);
          if (body.history) await upsertHistory(conn, deviceId, body.history);
          await conn.commit();
        } catch (err) {
          await conn.rollback();
          throw err;
        } finally {
          conn.release();
        }
        return sendJson(res, 200, { ok: true, ...(await getUserState(deviceId)) });
      }
    }

    if (resource === 'profile') {
      if (req.method === 'GET') {
        return sendJson(res, 200, { ok: true, profile: (await getUserState(deviceId)).profile });
      }
      if (req.method === 'PUT' || req.method === 'POST') {
        const body = await readJsonBody(req);
        const conn = await pool.getConnection();
        try { await upsertProfile(conn, deviceId, body); } finally { conn.release(); }
        return sendJson(res, 200, { ok: true, profile: (await getUserState(deviceId)).profile });
      }
    }

    if (resource === 'phrases') {
      if (req.method === 'GET') {
        return sendJson(res, 200, { ok: true, phrases: (await getUserState(deviceId)).phrases });
      }
      if (req.method === 'POST') {
        const body = await readJsonBody(req);
        const conn = await pool.getConnection();
        try { await upsertPhrases(conn, deviceId, Array.isArray(body) ? body : [body]); } finally { conn.release(); }
        return sendJson(res, 201, { ok: true, phrases: (await getUserState(deviceId)).phrases });
      }
      if (req.method === 'DELETE' && itemId) {
        await pool.execute(
          'UPDATE custom_phrases SET is_deleted = 1, updated_at = ? WHERE device_id = ? AND client_id = ?',
          [Date.now(), deviceId, itemId]
        );
        return sendJson(res, 200, { ok: true, deleted: itemId });
      }
    }

    if (resource === 'favorites') {
      if (req.method === 'GET') {
        return sendJson(res, 200, { ok: true, favorites: (await getUserState(deviceId)).favorites });
      }
      if (req.method === 'POST') {
        const body = await readJsonBody(req);
        const conn = await pool.getConnection();
        try { await upsertFavorites(conn, deviceId, Array.isArray(body) ? body : [body]); } finally { conn.release(); }
        return sendJson(res, 200, { ok: true, favorites: (await getUserState(deviceId)).favorites });
      }
    }

    if (resource === 'history') {
      if (req.method === 'GET') {
        return sendJson(res, 200, { ok: true, history: (await getUserState(deviceId)).history });
      }
      if (req.method === 'POST') {
        const body = await readJsonBody(req);
        const conn = await pool.getConnection();
        try { await upsertHistory(conn, deviceId, Array.isArray(body) ? body : [body]); } finally { conn.release(); }
        return sendJson(res, 201, { ok: true, history: (await getUserState(deviceId)).history });
      }
    }

    return sendJson(res, 405, { ok: false, error: 'Method not allowed' });
  } catch (err) {
    console.error('[VOICEBRIDGE MYSQL API ERROR]', err);
    return sendJson(res, 500, { ok: false, error: err.message || 'Internal server error' });
  }
});

function getLanIps() {
  const ips = [];
  const nets = os.networkInterfaces();
  for (const list of Object.values(nets)) {
    for (const net of list || []) {
      if (net.family === 'IPv4' && !net.internal) ips.push(net.address);
    }
  }
  return ips;
}

async function start() {
  await initMySql();
  server.listen(PORT, '0.0.0.0', () => {
    console.log(`VOICEBRIDGE MySQL REST API listening on port ${PORT}`);
    console.log(`MySQL Database:  mysql://${MYSQL_USER}@${MYSQL_HOST}:${MYSQL_PORT}/${MYSQL_DATABASE}`);
    console.log(`Web Dashboard:   http://localhost:${PORT}`);
    console.log(`Android Emulator:http://10.0.2.2:${PORT}`);
    for (const ip of getLanIps()) {
      console.log(`Phone (Wi-Fi):   http://${ip}:${PORT}`);
    }
  });
}

if (require.main === module) {
  start().catch((err) => {
    console.error('Failed to connect to MySQL:', err.message);
    process.exit(1);
  });
}

module.exports = { server, initMySql, start };
