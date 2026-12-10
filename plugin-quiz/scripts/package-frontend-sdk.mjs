// Rebuild the real SDK from an immutable commit. Never read a sibling working tree.
import { execFileSync } from 'node:child_process';
import { mkdirSync, readFileSync, writeFileSync, existsSync, realpathSync } from 'node:fs';
import { resolve, dirname, delimiter } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const commit = 'bc56d30759459cf86d1ba6854939bb951ad22c4c';
const work = resolve(root, '.work/sdk');
const source = resolve(work, 'source');
mkdirSync(work, { recursive: true });
// Optional local object repository for offline reproduction; archive still reads only the pinned commit.
let repository = process.argv[2] ?? 'https://github.com/dwspurpleteam/frontend-sdk.git';
if (!existsSync(repository)) {
  const objects = resolve(work, 'objects');
  if (!existsSync(resolve(objects, 'HEAD'))) {
    execFileSync('git', ['clone', '--bare', repository, objects], { stdio: 'inherit' });
  }
  repository = objects;
}
mkdirSync(source, { recursive: true });
const archive = resolve(work, 'sdk.tar');
execFileSync('git', ['-C', repository, 'archive', '--format=tar', `--output=${archive}`, commit], { stdio: 'inherit' });
execFileSync('tar', ['-xf', archive, '-C', source], { stdio: 'inherit' });
function npm(args) {
  const candidates = (process.env.PATH ?? '').split(delimiter).flatMap(dir => [
    resolve(dir, 'node_modules/npm/bin/npm-cli.js'), resolve(dir, 'npm'),
  ]);
  const npmCli = process.env.npm_execpath ?? candidates.find(path => existsSync(path)
    && realpathSync(path).endsWith('npm-cli.js'));
  if (!npmCli) throw new Error('Cannot locate npm-cli.js; run via npm or install Node with npm');
  execFileSync(process.execPath, [npmCli, ...args], { cwd: source, stdio: 'inherit',
    env: { ...process.env, GITHUB_REPOSITORY: 'dwspurpleteam/frontend-sdk' } });
}
npm(['ci', '--ignore-scripts']);
// Upstream spawns bare `tsc`, which Windows cannot execute. Change only the build launcher
// in this disposable checkout; TypeScript sources and compiler options stay byte-for-byte upstream.
const buildFile = resolve(source, 'scripts/build.mjs');
writeFileSync(buildFile, readFileSync(buildFile, 'utf8').replace(
  "spawn('tsc', ['-p', 'tsconfig.json']",
  "spawn(process.execPath, [resolve(projectDir, 'node_modules/typescript/bin/tsc'), '-p', 'tsconfig.json']"));
npm(['test']);
npm(['run', 'build', '--', '--sdk-version=0.1.0', '--package-name=@dwspurpleteam/plugin-frontend-sdk']);
const vendor = resolve(root, 'frontend/vendor');
mkdirSync(vendor, { recursive: true });
npm(['pack', './dist', '--pack-destination', vendor]);
