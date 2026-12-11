const assert = require('node:assert/strict');
const { execFileSync } = require('node:child_process');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const { test } = require('node:test');

const root = join(__dirname, '..');
const packageJson = JSON.parse(readFileSync(join(root, 'package.json'), 'utf8'));
const cliPackage = JSON.parse(readFileSync(require.resolve('@angular/cli/package.json'), 'utf8'));
const runNg = (...args) => execFileSync(process.execPath, [join(root, 'node_modules/@angular/cli/bin/ng.js'), ...args], {
  cwd: root,
  encoding: 'utf8',
  timeout: 30_000,
});

test('Angular CLI executable matches the pinned package version', () => {
  const report = JSON.parse(runNg('version', '--json'));
  assert.equal(report.cli.version, packageJson.devDependencies['@angular/cli']);
  assert.equal(cliPackage.version, packageJson.devDependencies['@angular/cli']);
  assert.equal(report.system.node.unsupported, false);
});

test('Angular CLI discovers the application workspace and production builder', () => {
  assert.equal(runNg('config', 'projects.frontend.projectType').trim(), 'application');
  assert.equal(runNg('config', 'projects.frontend.architect.build.builder').trim(), '@angular/build:application');
});

test('Angular CLI no longer resolves the vulnerable pacote archive dependency', () => {
  assert.equal(Object.hasOwn(cliPackage.dependencies, 'pacote'), false);
  assert.throws(() => require.resolve('pacote', { paths: [join(root, 'node_modules/@angular/cli')] }), {
    code: 'MODULE_NOT_FOUND',
  });
});
