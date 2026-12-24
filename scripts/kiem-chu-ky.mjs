// Kiểm chữ ký cập nhật (minisign) của bộ cài bằng khoá công khai trong tauri.conf.json, trước khi đưa vào bản phát hành.
// Dùng: node scripts/kiem-chu-ky.mjs <X.Y.Z> <tệp> [tệp...]   (chữ ký ở <tệp>.sig)
// Kiểm đúng những gì app kiểm lúc cập nhật: đúng khoá, đúng nội dung tệp, và phiên bản GHI TRONG chữ ký khớp bản phát
// hành (app bật `requireSignedVersion`). Sai một điều là mọi máy đã cài từ chối bản này, nên dừng ngay ở đây.
import { createHash, createPublicKey, verify } from 'node:crypto';
import { readFileSync } from 'node:fs';

const [ver, ...tep] = process.argv.slice(2);
if (!/^\d+\.\d+\.\d+$/.test(ver ?? '') || tep.length === 0) {
  console.error('Dùng: node scripts/kiem-chu-ky.mjs <X.Y.Z> <tệp> [tệp...]');
  process.exit(2);
}
const giai = (s) => Buffer.from(s.trim(), 'base64');
const dong = (s) => giai(s).toString('utf8').split('\n').map((d) => d.replace(/\r$/, ''));

const conf = JSON.parse(readFileSync(process.env.TAURI_CONF ?? new URL('../src-tauri/tauri.conf.json', import.meta.url), 'utf8'));
const pk = giai(dong(conf.plugins.updater.pubkey)[1]); // 'Ed' + 8 byte số khoá + 32 byte Ed25519
if (pk.length !== 42) throw new Error('khoá công khai trong tauri.conf.json không đúng dạng minisign');
const khoa = createPublicKey({ key: { kty: 'OKP', crv: 'Ed25519', x: pk.subarray(10).toString('base64url') }, format: 'jwk' });

function loiCua(duong) {
  const [, ky, ghiChu = '', toanCuc = ''] = dong(readFileSync(`${duong}.sig`, 'utf8'));
  const s = giai(ky ?? '');
  if (s.length !== 74 || s.subarray(0, 2).toString() !== 'ED') return 'chữ ký không đúng dạng minisign băm trước';
  if (!s.subarray(2, 10).equals(pk.subarray(2, 10))) return 'ký bằng khoá KHÁC khoá công khai trong tauri.conf.json';
  const bam = createHash('blake2b512').update(readFileSync(duong)).digest();
  if (!verify(null, bam, khoa, s.subarray(10))) return 'chữ ký không khớp nội dung tệp';
  const dau = 'trusted comment: ';
  if (!ghiChu.startsWith(dau)) return 'thiếu phần ghi chú được ký';
  const noiDung = ghiChu.slice(dau.length);
  if (!verify(null, Buffer.concat([s.subarray(10), Buffer.from(noiDung)]), khoa, giai(toanCuc))) return 'phần ghi chú bị sửa';
  const daKy = noiDung.split('\t').find((x) => x.startsWith('version:'))?.slice(8);
  return daKy === ver ? null : `chữ ký ghi phiên bản "${daKy ?? '(không có)'}", cần "${ver}"`;
}

let hong = false;
for (const duong of tep) {
  const loi = loiCua(duong);
  console.log(loi ? `::error::${duong}: ${loi}` : `ĐẠT ${duong} (phiên bản ${ver})`);
  hong ||= loi !== null;
}
process.exit(hong ? 1 : 0);
