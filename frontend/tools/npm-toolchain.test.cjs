const assert = require('node:assert/strict');
const { execFile } = require('node:child_process');
const { mkdir, mkdtemp, readFile, rm, writeFile } = require('node:fs/promises');
const { createRequire } = require('node:module');
const { tmpdir } = require('node:os');
const { join } = require('node:path');
const { test } = require('node:test');
const { promisify } = require('node:util');

const fromCli = createRequire(require.resolve('@angular/cli/package.json'));
const fromPacote = createRequire(fromCli.resolve('pacote'));
const pacote = fromCli('pacote');
const tar = fromPacote('tar');
const run = promisify(execFile);

async function workspace(context) {
  const directory = await mkdtemp(join(tmpdir(), 'licitahub-toolchain-'));
  context.after(() => rm(directory, { recursive: true, force: true }));
  return directory;
}

test('discovers package binaries and extracts a local package through pacote', async (context) => {
  const directory = await workspace(context);
  const source = join(directory, 'package');
  const archive = join(directory, 'package.tgz');
  const extracted = join(directory, 'extracted');
  const cache = join(directory, 'cache');
  await mkdir(join(source, 'bin'), { recursive: true });
  await writeFile(join(source, 'package.json'), JSON.stringify({
    name: 'licitahub-toolchain-fixture',
    version: '1.0.0',
    directories: { bin: 'bin' },
  }));
  await writeFile(join(source, 'bin', 'fixture.js'), '/* fixture */\n');
  await writeFile(join(source, '.npmignore'), '*.tmp\n');
  await writeFile(join(source, 'excluded.tmp'), 'excluded');
  const fromPacklist = createRequire(fromPacote.resolve('npm-packlist'));
  const selected = await fromPacklist('ignore-walk')({
    path: source,
    ignoreFiles: ['.npmignore'],
  });
  assert.ok(selected.includes('bin/fixture.js'));
  assert.ok(!selected.includes('excluded.tmp'));

  const manifest = await pacote.manifest(source);
  assert.equal(manifest.bin['fixture.js'], 'bin/fixture.js');

  await tar.create({ cwd: directory, file: archive, gzip: true }, ['package']);
  await pacote.extract(archive, extracted, { cache });
  assert.equal(await readFile(join(extracted, 'bin', 'fixture.js'), 'utf8'), '/* fixture */\n');

  const cacache = fromPacote('cacache');
  await cacache.put(cache, 'fixture', 'cached payload');
  const verified = await cacache.verify(cache);
  assert.ok(verified.verifiedContent >= 1);
});

test('applies TUF delegation patterns through the CLI dependency tree', () => {
  const fromSigstore = createRequire(fromPacote.resolve('sigstore'));
  const fromSigstoreTuf = createRequire(fromSigstore.resolve('@sigstore/tuf'));
  const fromTuf = createRequire(fromSigstoreTuf.resolve('tuf-js'));
  const { Targets } = fromTuf('@tufjs/models');
  const metadata = Targets.fromJSON({
    _type: 'targets',
    spec_version: '1.0.0',
    version: 1,
    expires: '2099-01-01T00:00:00Z',
    targets: {},
    delegations: {
      keys: {},
      roles: [{
        name: 'package-metadata',
        keyids: [],
        threshold: 1,
        terminating: true,
        paths: ['packages/*.json'],
      }],
    },
  });

  assert.deepEqual([...metadata.delegations.rolesForTarget('packages/example.json')], [
    { role: 'package-metadata', terminating: true },
  ]);
  assert.deepEqual([...metadata.delegations.rolesForTarget('other/example.json')], []);
});

test('installs Node headers from a local archive through node-gyp', {
  skip: process.platform === 'win32' && 'node-gyp downloads node.lib on Windows',
}, async (context) => {
  const directory = await workspace(context);
  const version = process.version;
  const headers = join(directory, 'node-headers.tar.gz');
  const target = join(directory, 'installed');
  const source = join('node-' + version, 'include', 'node');
  await mkdir(join(directory, source), { recursive: true });
  await writeFile(join(directory, source, 'fixture.h'), '/* fixture */\n');
  await tar.create({ cwd: directory, file: headers, gzip: true }, ['node-' + version]);

  const fromRunScript = createRequire(fromPacote.resolve('@npmcli/run-script'));
  await run(process.execPath, [
    fromRunScript.resolve('node-gyp/bin/node-gyp.js'),
    'install', '--target', version.slice(1), '--tarball', headers, '--devdir', target,
  ], { cwd: directory, timeout: 30_000 });

  const installedHeader = join(target, version.slice(1), 'include', 'node', 'fixture.h');
  assert.equal(await readFile(installedHeader, 'utf8'), '/* fixture */\n');
});
