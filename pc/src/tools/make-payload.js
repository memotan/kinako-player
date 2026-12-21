// 更新ペイロード生成: app/ 配下を .b64 化し、pc/latest.json を書く
// 使い方: node tools/make-payload.js <version> <repo-dir> [notes] [app-dir]
//   例: node tools/make-payload.js 0.1.3 ~/workspace/kinako-player-repo "修正内容"
// app-dir 省略時はこのプロジェクトの app/。テスト用に別ディレクトリも指定できる。
'use strict';
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const version = process.argv[2];
const repoDir = process.argv[3];
const notes = process.argv[4] || '';
const appDir = process.argv[5]
  ? path.resolve(process.argv[5])
  : path.join(__dirname, '..', 'app');

if (!/^\d+\.\d+\.\d+$/.test(version || '') || !repoDir) {
  console.error('usage: node tools/make-payload.js <version> <repo-dir> [notes] [app-dir]');
  process.exit(1);
}

function walk(dir, base, out) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    const rel = base ? base + '/' + entry.name : entry.name;
    if (entry.isDirectory()) walk(full, rel, out);
    else if (entry.isFile()) out.push({ full, rel });
  }
  return out;
}

const files = walk(appDir, '', []).sort((a, b) => a.rel.localeCompare(b.rel));
const payloadDir = path.join(repoDir, 'pc', 'payload', version);
fs.rmSync(payloadDir, { recursive: true, force: true });

const manifestFiles = files.map(({ full, rel }) => {
  const data = fs.readFileSync(full);
  const sha256 = crypto.createHash('sha256').update(data).digest('hex');
  const b64Rel = 'pc/payload/' + version + '/app/' + rel + '.b64';
  const dest = path.join(repoDir, ...b64Rel.split('/'));
  fs.mkdirSync(path.dirname(dest), { recursive: true });
  const b64 = data.toString('base64').replace(/.{76}/g, '$&\n');
  fs.writeFileSync(dest, b64.endsWith('\n') ? b64 : b64 + '\n', 'utf8');
  return { path: 'app/' + rel, sha256, b64: b64Rel };
});

const manifest = { version, notes, files: manifestFiles };
const manifestPath = path.join(repoDir, 'pc', 'latest.json');
fs.mkdirSync(path.dirname(manifestPath), { recursive: true });
fs.writeFileSync(manifestPath, JSON.stringify(manifest, null, 2) + '\n', 'utf8');
console.log('payload v' + version + ': ' + manifestFiles.length + ' files -> ' + payloadDir);
console.log('manifest -> ' + manifestPath);
