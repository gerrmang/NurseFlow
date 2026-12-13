import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import test from 'node:test';
import { processScope } from './process-scope.mjs';

const options = { windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] };
const waiting = ['-e', 'console.log("READY"); setInterval(() => {}, 1000)'];
async function ready(child) {
  let output = '';
  for await (const chunk of child.stdout) { output += chunk; if (output.includes('READY')) return; }
  throw new Error('Fixture did not become ready');
}

test('stopping the scope terminates its child and preserves a different live process', { timeout: 15_000 }, async () => {
  const scope = processScope();
  const child = scope.spawn(process.execPath, waiting, options);
  const separate = spawn(process.execPath, waiting, options);
  try {
    await Promise.all([ready(child), ready(separate)]);
    const closed = once(child, 'close');
    const first = scope.stop();
    assert.equal(scope.stop(), first);
    await first; await closed;
    assert.ok(child.exitCode !== null || child.signalCode !== null);
    assert.equal(separate.exitCode, null);
    assert.equal(separate.signalCode, null);
    assert.throws(() => scope.spawn(process.execPath, waiting, options), /취소/);
  } finally {
    await scope.stop();
    const closed = once(separate, 'close'); separate.kill(); await closed;
  }
});

test('SIGINT handler waits for asynchronous cleanup before exit', { timeout: 15_000 }, async () => {
  const moduleUrl = new URL('./process-scope.mjs', import.meta.url).href;
  const source = `
    import { processScope, onTermination } from ${JSON.stringify(moduleUrl)};
    const scope = processScope();
    onTermination(async () => { await scope.stop(); console.log('CLEANED'); });
    const child = scope.spawn(process.execPath, ['-e', 'setInterval(() => {}, 1000)'], { stdio: 'ignore', windowsHide: true });
    process.on('message', () => process.emit('SIGINT'));
    console.log('READY ' + child.pid);
  `;
  const root = spawn(process.execPath, ['--input-type=module', '-e', source], { windowsHide: true, stdio: ['ignore', 'pipe', 'pipe', 'ipc'] });
  let output = '';
  let sent = false;
  root.stdout.on('data', chunk => { output += chunk; if (!sent && output.includes('READY') && root.connected) { sent = true; root.send('cancel'); } });
  const [code] = await once(root, 'close');
  assert.equal(code, 130);
  assert.match(output, /CLEANED/);
  const pid = Number(output.match(/READY (\d+)/)?.[1]);
  assert.ok(pid > 0);
  assert.throws(() => process.kill(pid, 0));
});
