// Dashboard check without a browser login (M12a): screenshot a Grafana page via the Chrome DevTools protocol,
// sending basic auth (GRAFANA_ADMIN_USER/_PASSWORD from the environment) on every request. Needs Chrome + Node ≥ 22.
//   set -a; . ./.env; set +a
//   node grafana/screenshot.mjs 'http://localhost:3000/d/linxlogger/glucose?var-user=<user>&from=now-24h&to=now&kiosk' /tmp/dash.png [width] [height]
import { spawn } from 'node:child_process';
import { mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
const [url, out, w = '1600', h = '1250'] = process.argv.slice(2);
const auth = 'Basic ' + Buffer.from(`${process.env.GRAFANA_ADMIN_USER}:${process.env.GRAFANA_ADMIN_PASSWORD}`).toString('base64');
const chrome = spawn('/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
  ['--headless=new', '--disable-gpu', '--remote-debugging-port=9333', `--window-size=${w},${h}`,
   `--user-data-dir=${mkdtempSync(join(tmpdir(), 'grafana-shot-'))}`, 'about:blank'], { stdio: 'ignore' });
const sleep = ms => new Promise(r => setTimeout(r, ms));
let tabs; for (let i = 0; i < 50; i++) { try { tabs = await (await fetch('http://127.0.0.1:9333/json')).json(); break; } catch { await sleep(200); } }
const page = tabs.find(t => t.type === 'page');
const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise(r => ws.onopen = r);
let id = 0; const pending = new Map();
ws.onmessage = m => { const d = JSON.parse(m.data); if (d.id && pending.has(d.id)) { pending.get(d.id)(d.result); pending.delete(d.id); } };
const send = (method, params = {}) => new Promise(r => { const i = ++id; pending.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
await send('Network.enable');
await send('Network.setExtraHTTPHeaders', { headers: { Authorization: auth } });
await send('Page.enable');
await send('Page.navigate', { url });
await sleep(9000);
const shot = await send('Page.captureScreenshot', { format: 'png' });
writeFileSync(out, Buffer.from(shot.data, 'base64'));
ws.close(); chrome.kill();
