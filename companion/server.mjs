// Personal Codex companion. The phone can request only a row selection for a receipt.
import http from 'node:http';
import https from 'node:https';
import { createHash, randomBytes, timingSafeEqual } from 'node:crypto';
import { existsSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { spawn } from 'node:child_process';
import { tmpdir } from 'node:os';
import { delimiter, isAbsolute, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const asset = name => fileURLToPath(new URL('../app/src/main/assets/ai/' + name, import.meta.url));
const schemaPath = asset('receipt-rows.json');
const instructionsPath = asset('receipt-rows.txt');
const maxBody = 32 * 1024;
const hash = text => createHash('sha256').update(text).digest();

function executable() {
  const configured = process.env.RECEIPTORY_CODEX_BIN;
  if (configured) {
    if (!isAbsolute(configured) || !existsSync(configured)) throw new Error('RECEIPTORY_CODEX_BIN must name an installed Codex executable.');
    return configured;
  }
  if (process.platform !== 'win32') return 'codex';
  const arch = process.arch === 'arm64' ? 'aarch64' : 'x86_64';
  const dirs = (process.env.PATH ?? '').split(delimiter).filter(Boolean);
  for (const dir of dirs) {
    const binary = join(dir, 'codex.exe');
    if (existsSync(binary)) return binary;
    const npm = join(dir, 'node_modules', '@openai', 'codex', 'node_modules', '@openai',
      'codex-win32-' + process.arch, 'vendor', arch + '-pc-windows-msvc', 'bin', 'codex.exe');
    if (existsSync(npm)) return npm;
  }
  throw new Error('Install Codex or set RECEIPTORY_CODEX_BIN to its native executable.');
}

export function selectWithCodex(rows, signal, binary = executable()) {
  const cwd = mkdtempSync(join(tmpdir(), 'receiptory-scan-'));
  const model = process.env.RECEIPTORY_CODEX_MODEL || 'gpt-6-luna';
  // Keep the installed client's login, with a fixed instruction, no project, no user configuration,
  // no shell, plugins, hooks, web search or subagents. Receipt contents only go to stdin.
  const args = ['exec', '--ignore-user-config', '--ephemeral', '--skip-git-repo-check',
    '--sandbox', 'read-only', '--disable', 'shell_tool', '--disable', 'unified_exec',
    '--disable', 'multi_agent', '--disable', 'plugins', '--disable', 'hooks',
    '-c', 'approval_policy="never"', '-c', 'web_search="disabled"', '-c', 'project_doc_max_bytes=0',
    '-c', 'model_reasoning_effort="low"', '-c', 'model_instructions_file=' + JSON.stringify(instructionsPath),
    '--model', model, '--color', 'never', '--output-schema', schemaPath, '-'];
  return new Promise((resolveResult, reject) => {
    const env = Object.fromEntries(Object.entries(process.env).filter(([name]) => !name.startsWith('RECEIPTORY_')));
    const child = spawn(binary, args, { cwd, env, windowsHide: true, detached: process.platform !== 'win32',
      shell: false, stdio: ['pipe', 'pipe', 'ignore'] });
    const chunks = [];
    let bytes = 0;
    function kill() {
      if (!child.pid || child.exitCode !== null) return;
      if (process.platform === 'win32') child.kill('SIGKILL');
      else { try { process.kill(-child.pid, 'SIGKILL'); } catch { /* already stopped */ } }
    }
    signal.addEventListener('abort', kill, { once: true });
    if (signal.aborted) kill();
    child.stdout.on('data', chunk => {
      bytes += chunk.length;
      if (bytes > maxBody) kill();
      else chunks.push(chunk);
    });
    child.stdin.on('error', () => {}); // The child can exit before it reads the receipt.
    child.on('error', reject);
    child.once('close', code => {
      signal.removeEventListener('abort', kill);
      rmSync(cwd, { force: true, recursive: true });
      if (signal.aborted || code !== 0 || bytes > maxBody) return reject(new Error('Codex did not complete.'));
      try { resolveResult(JSON.parse(Buffer.concat(chunks).toString('utf8'))); }
      catch { reject(new Error('Codex did not return JSON.')); }
    });
    child.stdin.end(rows.map((line, i) => (i + 1) + ' ' + line).join('\n'));
  });
}

function validRows(rows) {
  return Array.isArray(rows) && rows.length > 0 && rows.length <= 96
    && rows.every(s => typeof s === 'string' && s.length > 0 && s.length <= 220 && !/[\u0000-\u001f]/u.test(s))
    && rows.reduce((n, s) => n + Buffer.byteLength(s), 0) <= 10000;
}

function validReply(reply, n) {
  const id = v => Number.isInteger(v) && v >= 0 && v <= n;
  if (!reply || Object.keys(reply).length !== 4 || !Array.isArray(reply.items) || reply.items.length > n) return false;
  const fields = [reply.merchant, reply.date, reply.total];
  if (!fields.every(id) || !reply.items.every((v, i, a) => id(v) && v > 0 && (i === 0 || v > a[i - 1]))) return false;
  const used = fields.filter(v => v > 0).concat(reply.items);
  return new Set(used).size === used.length;
}

export function handler(token, select = selectWithCodex, timeout = 10000) {
  if (!token || token.length < 24) throw new Error('Use a pairing token of at least 24 characters.');
  const expected = hash('Bearer ' + token);
  let busy = false;
  return async (req, res) => {
    const send = (code, json) => {
      if (res.destroyed || res.writableEnded) return;
      res.writeHead(code, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' });
      res.end(JSON.stringify(json));
    };
    if (req.method !== 'POST' || req.url !== '/scan') return send(404, { error: 'Not found' });
    if (!timingSafeEqual(hash(req.headers.authorization || ''), expected)) return send(401, { error: 'Pairing token required' });
    if (busy) return send(429, { error: 'Another scan is running' });
    if (Number(req.headers['content-length']) > maxBody) return send(413, { error: 'Receipt too large' });
    if (!/^application\/json(?:\s*;|$)/i.test(req.headers['content-type'] || '')) return send(415, { error: 'Expected JSON' });
    const controller = new AbortController();
    const timer = setTimeout(() => { controller.abort(); send(504, { error: 'Scan timed out' }); }, timeout);
    res.once('finish', () => { if (!req.complete) req.destroy(); });
    res.on('close', () => controller.abort());
    busy = true;
    try {
      const chunks = [];
      let size = 0;
      for await (const chunk of req) {
        size += chunk.length;
        if (size > maxBody) return send(413, { error: 'Receipt too large' });
        chunks.push(chunk);
      }
      let data;
      try { data = JSON.parse(Buffer.concat(chunks).toString('utf8')); }
      catch { return send(400, { error: 'Invalid JSON' }); }
      if (!data || Object.keys(data).length !== 1 || !validRows(data.rows)) return send(400, { error: 'Invalid receipt rows' });
      if (controller.signal.aborted) return;
      const selection = await select(data.rows, controller.signal);
      if (!validReply(selection, data.rows.length)) throw new Error('Invalid receipt selection');
      send(200, selection);
    } catch { send(502, { error: 'Codex could not read this receipt' }); }
    finally { clearTimeout(timer); busy = false; }
  };
}

if (process.argv[1] && fileURLToPath(import.meta.url) === resolve(process.argv[1])) {
  const token = process.env.RECEIPTORY_PAIRING_TOKEN || randomBytes(24).toString('base64url');
  const port = Number(process.env.RECEIPTORY_PORT || 8788);
  const cert = process.env.RECEIPTORY_TLS_CERT, key = process.env.RECEIPTORY_TLS_KEY;
  if (Boolean(cert) !== Boolean(key)) throw new Error('Set both TLS certificate and private key paths.');
  const listen = cert ? process.env.RECEIPTORY_HOST || '127.0.0.1' : '127.0.0.1';
  const binary = executable();
  const route = handler(token, (rows, signal) => selectWithCodex(rows, signal, binary));
  const server = cert ? https.createServer({ cert: readFileSync(cert), key: readFileSync(key) }, route) : http.createServer(route);
  server.requestTimeout = 12000;
  server.headersTimeout = 10000;
  server.listen(port, listen, () => {
    console.log('Receiptory companion listening at ' + (cert ? 'https' : 'http') + '://' + listen + ':' + port + '/scan');
    if (!process.env.RECEIPTORY_PAIRING_TOKEN) console.log('Pairing token: ' + token);
  });
}
